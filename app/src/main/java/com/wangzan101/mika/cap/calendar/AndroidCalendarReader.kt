package com.wangzan101.mika.cap.calendar

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteException
import android.provider.CalendarContract
import com.wangzan101.mika.core.cap.calendar.CalendarAgenda
import com.wangzan101.mika.core.cap.calendar.CalendarInstance
import com.wangzan101.mika.core.cap.calendar.CalendarReadPort
import com.wangzan101.mika.core.cap.calendar.CalendarReadResult
import com.wangzan101.mika.core.cap.calendar.CalendarWindow
import com.wangzan101.mika.diag.MikaLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 只读日历端口的安卓实现:查 [CalendarContract.Instances](系统已经展开重复、例外、取消、改期和全天),
 * 只读用户可见的日历,拿到行后按 [CalendarAgenda] 的规则裁剪、去重。
 *
 * 这里没有任何写入路径:不申请 WRITE_CALENDAR,不 insert/update/delete,不读账号、组织者、参与人。
 * 事件正文只在这一次的返回值里用,不写日志、不落盘、不进记忆;查询出错一律映射成结果,不把异常抛给界面。
 *
 * 端口只负责「把窗口里的行如实取回」:[text]、[limit]、是否保留详情都由调用方在 [CalendarAgenda.select] 里统一处理
 * (工具、Repository、兼容层都是 调端口 → 再 select),端口里先截断会让「共几件事」和 truncated 失真。
 * 查询前窗口按 [CalendarAgenda.providerWindow] 前后各扩一天,拿到行后严格裁剪;调用方若已经扩过,只是多读两天,不影响裁剪结果。
 * 地点总是读出来:`query` 要匹配地点;描述只在 [includeDetails] 为真时读(搜描述本来就只在带详情时)。
 * 两者最终会不会出现在结果里,由 [CalendarAgenda.select] 按 includeDetails 统一脱敏。
 */
class AndroidCalendarReader(context: Context) : CalendarReadPort {
    private val app = context.applicationContext

    /**
     * 最近一次查询的诊断,只记状态、不含任何事件内容:
     * [visibleFilterApplied] 为假表示 provider 不给「可见」这一列或查询失败,已安全退回不筛选。
     */
    data class Diagnostics(
        val visibleFilterApplied: Boolean = false,
        val visibleCalendars: Int = 0,
        val rowsRead: Int = 0,
        val rowsCapped: Boolean = false,
    )

    @Volatile
    var lastDiagnostics: Diagnostics = Diagnostics()
        private set

    override suspend fun query(
        window: CalendarWindow,
        text: String?,
        limit: Int,
        includeDetails: Boolean,
    ): CalendarReadResult = withContext(Dispatchers.IO) {
        // 每次查询都重新检查:用户可能刚在系统设置里撤销
        if (app.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return@withContext CalendarReadResult.PermissionMissing
        }
        if (app.packageManager.resolveContentProvider(CalendarContract.AUTHORITY, 0) == null) {
            return@withContext CalendarReadResult.Unavailable(NO_PROVIDER)
        }
        try {
            val visible = visibleCalendars()
            // 一个可见日历都没有:不是出错,是这台手机上没有可读的日历
            if (visible.ids != null && visible.ids.isEmpty()) {
                lastDiagnostics = Diagnostics(visibleFilterApplied = true, visibleCalendars = 0)
                return@withContext CalendarReadResult.Ok(emptyList(), truncated = false)
            }
            // 前后各扩一天再查:provider 对全天和边界事件的包含规则各家不同,拿到行后严格裁剪回窗口
            val asked = CalendarAgenda.providerWindow(window)
            val rows = readInstances(asked, includeDetails, visible.ids)
                ?: return@withContext CalendarReadResult.Unavailable(NO_CURSOR)
            val kept = clip(rows.events, asked)
            lastDiagnostics = Diagnostics(
                visibleFilterApplied = visible.ids != null,
                visibleCalendars = visible.count,
                rowsRead = rows.events.size,
                rowsCapped = rows.capped,
            )
            CalendarReadResult.Ok(kept, truncated = rows.capped)
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            CalendarReadResult.PermissionMissing
        } catch (_: IllegalArgumentException) {
            failed(BAD_QUERY)
        } catch (_: SQLiteException) {
            failed(PROVIDER_ERROR)
        } catch (_: RuntimeException) {
            failed(UNAVAILABLE)
        }
    }

    /** 只记原因码,不带异常对象和它的消息:provider 的报错里可能夹着查询内容。 */
    private fun failed(code: String): CalendarReadResult.Unavailable {
        MikaLog.w(TAG, "calendar query failed: $code")
        return CalendarReadResult.Unavailable(code)
    }

    /**
     * 严格裁剪回窗口,并按 (eventId, beginMs, endMs) 去重:重复实例的 eventId 相同,不能只按 eventId 去重。
     * 排序、limit、文字清洗留给调用方的 [CalendarAgenda.select]。
     */
    private fun clip(rows: List<CalendarInstance>, window: CalendarWindow): List<CalendarInstance> {
        val seen = HashSet<Triple<Long, Long, Long>>()
        val kept = ArrayList<CalendarInstance>(rows.size)
        for (row in rows) {
            if (!CalendarAgenda.overlaps(row, window)) continue
            if (!seen.add(Triple(row.eventId, row.beginMs, row.endMs))) continue
            kept += row
        }
        return kept
    }

    /** 可见日历的 id;[ids] 为 null 表示 provider 不支持,退回不筛选(不崩)。 */
    private class Visible(val ids: List<Long>?, val count: Int)

    private fun visibleCalendars(): Visible = try {
        app.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.VISIBLE),
            null, null, null,
        )?.use { c ->
            val id = c.getColumnIndex(CalendarContract.Calendars._ID)
            val visible = c.getColumnIndex(CalendarContract.Calendars.VISIBLE)
            if (id < 0 || visible < 0) Visible(null, 0)
            else {
                val ids = ArrayList<Long>()
                while (c.moveToNext()) if (c.getInt(visible) != 0) ids += c.getLong(id)
                Visible(ids.take(MAX_CALENDARS), ids.size)
            }
        } ?: Visible(null, 0)
    } catch (e: SecurityException) {
        throw e
    } catch (_: RuntimeException) {
        // 有的系统不给查日历列表:退回不筛选,读到的仍按窗口裁剪
        Visible(null, 0)
    }

    private class Rows(val events: List<CalendarInstance>, val capped: Boolean)

    /** 查展开后的实例;[visibleIds] 非空时只读这些日历。provider 没给游标时返回 null。 */
    private fun readInstances(window: CalendarWindow, includeDetails: Boolean, visibleIds: List<Long>?): Rows? {
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, window.fromMs)
            ContentUris.appendId(it, window.toMs)
        }.build()
        val projection = buildList {
            add(CalendarContract.Instances.EVENT_ID)
            add(CalendarContract.Instances.CALENDAR_ID)
            add(CalendarContract.Instances.TITLE)
            add(CalendarContract.Instances.BEGIN)
            add(CalendarContract.Instances.END)
            add(CalendarContract.Instances.ALL_DAY)
            add(CalendarContract.Instances.EVENT_LOCATION)
            add(CalendarContract.Instances.CALENDAR_DISPLAY_NAME)
            if (includeDetails) add(CalendarContract.Instances.DESCRIPTION)
        }.toTypedArray()
        val selection = visibleIds?.joinToString(prefix = "${CalendarContract.Instances.CALENDAR_ID} IN (", postfix = ")")
        return app.contentResolver.query(
            uri, projection, selection, null,
            "${CalendarContract.Instances.BEGIN} ASC, ${CalendarContract.Instances.END} ASC",
        )?.use { c ->
            val eventId = c.getColumnIndex(CalendarContract.Instances.EVENT_ID)
            val calendarId = c.getColumnIndex(CalendarContract.Instances.CALENDAR_ID)
            val title = c.getColumnIndex(CalendarContract.Instances.TITLE)
            val begin = c.getColumnIndex(CalendarContract.Instances.BEGIN)
            val end = c.getColumnIndex(CalendarContract.Instances.END)
            val allDay = c.getColumnIndex(CalendarContract.Instances.ALL_DAY)
            val location = c.getColumnIndex(CalendarContract.Instances.EVENT_LOCATION)
            val displayName = c.getColumnIndex(CalendarContract.Instances.CALENDAR_DISPLAY_NAME)
            val description = if (includeDetails) c.getColumnIndex(CalendarContract.Instances.DESCRIPTION) else -1
            // 缺了读不出事件的列:按「读不到」处理,不硬凑
            if (eventId < 0 || begin < 0 || end < 0) return@use null
            val events = ArrayList<CalendarInstance>()
            var capped = false
            while (c.moveToNext()) {
                if (events.size >= MAX_ROWS) {
                    capped = true
                    break
                }
                events += CalendarInstance(
                    eventId = c.getLong(eventId),
                    calendarId = if (calendarId >= 0 && !c.isNull(calendarId)) c.getLong(calendarId) else null,
                    beginMs = c.getLong(begin),
                    endMs = c.getLong(end),
                    allDay = allDay >= 0 && c.getInt(allDay) != 0,
                    title = if (title >= 0) c.getString(title).orEmpty() else "",
                    location = if (location >= 0) c.getString(location) else null,
                    description = if (description >= 0) c.getString(description) else null,
                    calendarDisplayName = if (displayName >= 0) c.getString(displayName) else null,
                )
            }
            Rows(events, capped)
        }
    }

    private companion object {
        const val TAG = "MikaCalendar"
        /** 一次查询从 provider 最多读多少行;读到上限时如实标 truncated。 */
        const val MAX_ROWS = 2000
        /** 可见日历 id 最多拼多少个进 IN(...)。 */
        const val MAX_CALENDARS = 200

        const val NO_PROVIDER = "calendar_provider_missing"
        const val NO_CURSOR = "calendar_provider_unavailable"
        const val BAD_QUERY = "calendar_query_rejected"
        const val PROVIDER_ERROR = "calendar_provider_error"
        const val UNAVAILABLE = "calendar_unavailable"
    }
}
