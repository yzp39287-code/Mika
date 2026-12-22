package com.wangzan101.mika.cap.calendar

import com.wangzan101.mika.core.cap.calendar.CalendarAgenda
import com.wangzan101.mika.core.cap.calendar.CalendarInstance
import com.wangzan101.mika.core.cap.calendar.CalendarReadPort
import com.wangzan101.mika.core.cap.calendar.CalendarReadResult
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * `phone_data_read kind=calendar` 的只读兼容层:老工具还在,读的那一半照旧能用,写的一半(calendar_save / calendar_delete)已删。
 * 这里不自己查 provider,一律委托 [CalendarReadPort] 与 [CalendarAgenda],和 `calendar_read` 工具、「今天」卡片同源。
 *
 * 相比老实现的变化(都是往更少暴露走):不返回事件 id、不返回账号/参与人;地点和描述只在 `include_details=true` 时给;
 * 计时事件给带偏移的 ISO-8601 时间,全天事件给 UTC 日期(end 排他),不再混用无时区的 `yyyy-MM-dd HH:mm:ss`。
 */
internal object CalendarCompat {
    suspend fun search(port: CalendarReadPort, args: JsonObject, nowMs: Long = System.currentTimeMillis()): JsonObject {
        val zone = ZoneId.systemDefault()
        val window = try {
            CalendarAgenda.window(zone, args.text("from"), args.text("to"), nowMs)
        } catch (_: IllegalArgumentException) {
            return failure("bad_range", "from/to must be a date, a date-time or epoch milliseconds, at most 31 days apart.")
        }
        val text = args.text("query")?.let { CalendarAgenda.clean(it, CalendarAgenda.QUERY_MAX) }
        val limit = (args.int("limit") ?: CalendarAgenda.DEFAULT_LIMIT).coerceIn(1, CalendarAgenda.MAX_LIMIT)
        val details = args.flag("include_details")
        return when (val result = port.query(window, text, limit, details)) {
            CalendarReadResult.PermissionMissing ->
                failure("permission_missing", "Android has not granted Mika calendar access; ask the user to allow it in Settings › Permissions.")
            is CalendarReadResult.Unavailable ->
                failure("calendar_unavailable", "The phone's calendar could not be read right now.")
            is CalendarReadResult.Ok -> {
                val view = CalendarAgenda.select(result.events, window, text, limit, details)
                buildJsonObject {
                    put("ok", true)
                    put("timezone", zone.id)
                    put("from", offset(window.fromMs, zone))
                    put("to", offset(window.toMs, zone))
                    put("count", view.events.size)
                    put("truncated", result.truncated || view.truncated)
                    put("events", JsonArray(view.events.map { event(it, zone, details) }))
                }
            }
        }
    }

    private fun event(e: CalendarInstance, zone: ZoneId, details: Boolean): JsonObject = buildJsonObject {
        put("title", e.title)
        put("all_day", e.allDay)
        if (e.allDay) {
            // 全天事件按 UTC 日期存,end 排他
            put("start", utcDate(e.beginMs))
            put("end", utcDate(e.endMs))
        } else {
            put("start", offset(e.beginMs, zone))
            put("end", offset(e.endMs, zone))
        }
        put("start_ms", e.beginMs)
        put("end_ms", e.endMs)
        e.calendarDisplayName?.takeIf { it.isNotBlank() }?.let { put("calendar", it) }
        if (details) {
            e.location?.takeIf { it.isNotBlank() }?.let { put("location", it) }
            e.description?.takeIf { it.isNotBlank() }?.let { put("description", it) }
        }
    }

    private fun failure(code: String, message: String) = buildJsonObject {
        put("ok", false)
        put("error", code)
        put("message", message)
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.flag(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull ?: false

    private fun offset(ms: Long, zone: ZoneId): String = ISO_OFFSET.format(Instant.ofEpochMilli(ms).atZone(zone))

    private fun utcDate(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString()

    private val ISO_OFFSET: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX")
}
