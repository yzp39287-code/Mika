package com.wangzan101.mika.core.cap.calendar

import com.wangzan101.mika.core.model.takeWhole
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 只读日历的纯函数:窗口、裁剪、去重、排序、limit、输出格式化(工具 JSON、今天卡片)。
 * 对话工具、干事「今天」卡片、提醒文本(见 [CalendarComposer])共用这一份规则,窗口/时区/脱敏不会各写各的。
 * 事件文字是外部内容,这里只做清洗与截断,不当指令执行。
 */
object CalendarAgenda {
    /** 一次查询最多跨多少个本地日。 */
    const val MAX_RANGE_DAYS = 31
    const val DEFAULT_LIMIT = 20
    const val MAX_LIMIT = 100
    const val TITLE_MAX = 120
    const val DESCRIPTION_MAX = 500
    const val LOCATION_MAX = 200
    /** query 参数最长多少字符。 */
    const val QUERY_MAX = 80
    /** 交给提供方的查询窗口前后各扩几天(避开各家对边界事件的包含规则差异,拿到后在这里严格裁剪)。 */
    const val PROVIDER_MARGIN_DAYS = 1L
    /** 「今天」卡片最多列几条。 */
    const val TODAY_CARD_MAX = 5

    /** 窗口参数不合法(解析不了、to<=from、超过 [MAX_RANGE_DAYS])。 */
    class RangeError(message: String) : IllegalArgumentException(message)

    /**
     * 一次裁剪后的结果:[events] 已裁剪、去重、排序并按 limit 截断;[total] 是截断前窗口内匹配的事件数。
     */
    data class View(val window: CalendarWindow, val events: List<CalendarInstance>, val truncated: Boolean, val total: Int)

    /** 设备时区的「今天」:本地日 0 点到次日 0 点(用 atStartOfDay,DST 那天不是 24 小时)。 */
    fun today(zone: ZoneId, nowMs: Long = System.currentTimeMillis()): CalendarWindow {
        val day = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return CalendarWindow(day.atStartOfDay(zone).toInstant().toEpochMilli(), day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), zone)
    }

    /**
     * 由 from/to 拼出窗口;两个都不给就是「今天」。
     * 写法:ISO 日期(2026-12-22)、本地日期时间(2026-12-22T09:00 或 2026-12-22 09:00)、带偏移/区域的日期时间、毫秒时间戳。
     * 只给 from:到 from 所在本地日的次日 0 点;只给 to:从 to 所在本地日的 0 点起。
     * 日期型的 to 含当天整天。to 必须晚于 from,跨度最多 [MAX_RANGE_DAYS] 个本地日,否则抛 [RangeError](不悄悄截断)。
     */
    fun window(zone: ZoneId, from: String?, to: String?, nowMs: Long = System.currentTimeMillis()): CalendarWindow {
        if (from == null && to == null) return today(zone, nowMs)
        val toMs = to?.let { parse(it, zone, endOfDay = true) }
        val fromMs = when {
            from != null -> parse(from, zone, endOfDay = false)
            else -> Instant.ofEpochMilli(toMs!! - 1).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        }
        val endMs = toMs ?: Instant.ofEpochMilli(fromMs).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        if (endMs <= fromMs) throw RangeError("to must be after from")
        val maxTo = Instant.ofEpochMilli(fromMs).atZone(zone).plusDays(MAX_RANGE_DAYS.toLong()).toInstant().toEpochMilli()
        if (endMs > maxTo) throw RangeError("range must be at most $MAX_RANGE_DAYS days")
        return CalendarWindow(fromMs, endMs, zone)
    }

    /** 交给日历提供方的查询窗口:前后各扩 [PROVIDER_MARGIN_DAYS] 天(按本地日算,DST 安全)。 */
    fun providerWindow(window: CalendarWindow): CalendarWindow = CalendarWindow(
        Instant.ofEpochMilli(window.fromMs).atZone(window.zone).minusDays(PROVIDER_MARGIN_DAYS).toInstant().toEpochMilli(),
        Instant.ofEpochMilli(window.toMs).atZone(window.zone).plusDays(PROVIDER_MARGIN_DAYS).toInstant().toEpochMilli(),
        window.zone,
    )

    /** 外部文字清洗:去掉控制字符(含换行)、首尾空白、截到 [max] 个字符;空白的返回 null。 */
    fun clean(text: String?, max: Int): String? {
        if (text == null) return null
        val stripped = buildString(text.length) {
            for (c in text) append(if (c.isISOControl() || c == '\u2028' || c == '\u2029') ' ' else c)
        }.trim()
        if (stripped.isEmpty()) return null
        if (stripped.length <= max) return stripped
        return stripped.takeWhole(max).trimEnd().takeIf { it.isNotEmpty() }
    }

    /** 事件与窗口有没有交集:计时事件看重叠(含零时长且起点在窗口内),全天事件看 UTC 日期区间。 */
    fun overlaps(event: CalendarInstance, window: CalendarWindow): Boolean =
        if (event.allDay) allDayOverlaps(event, window) else timedOverlaps(event, window)

    /** [text] 匹配标题与地点;[includeDetails] 为 true 时才搜描述。空或没给为 true。 */
    fun matches(event: CalendarInstance, text: String?, includeDetails: Boolean): Boolean {
        val q = text?.trim()?.lowercase(Locale.ROOT) ?: return true
        if (q.isEmpty()) return true
        if (event.title.lowercase(Locale.ROOT).contains(q)) return true
        if (event.location?.lowercase(Locale.ROOT)?.contains(q) == true) return true
        return includeDetails && event.description?.lowercase(Locale.ROOT)?.contains(q) == true
    }

    /**
     * 裁剪 → 去重(键是 (eventId, beginMs, endMs),重复实例的 eventId 相同)→ 排序(BEGIN ASC, END ASC)→ limit。
     * 文字统一清洗截断;[includeDetails] 为 false 时不保留地点与描述。
     */
    fun select(
        events: List<CalendarInstance>, window: CalendarWindow, text: String? = null,
        limit: Int = DEFAULT_LIMIT, includeDetails: Boolean = false,
    ): View {
        val cap = limit.coerceIn(1, MAX_LIMIT)
        val seen = HashSet<Triple<Long, Long, Long>>()
        val kept = mutableListOf<CalendarInstance>()
        for (raw in events) {
            if (!overlaps(raw, window) || !matches(raw, text, includeDetails)) continue
            if (!seen.add(Triple(raw.eventId, raw.beginMs, raw.endMs))) continue
            kept += raw.normalized(includeDetails)
        }
        val sorted = kept.sortedWith(compareBy({ it.beginMs }, { it.endMs }, { it.eventId }, { it.title }))
        return View(window, sorted.take(cap), sorted.size > cap, sorted.size)
    }

    /**
     * 工具结果:ok/timezone/from/to/count/truncated/events。
     * 计时事件是带偏移的 ISO-8601;全天事件是 UTC 日期(YYYY-MM-DD,end 排他);不暴露 eventId/calendarId。
     */
    fun toolJson(view: View, includeDetails: Boolean): JsonObject {
        val zone = view.window.zone
        return buildJsonObject {
            put("ok", true)
            put("timezone", zone.id)
            put("from", isoOffset(view.window.fromMs, zone))
            put("to", isoOffset(view.window.toMs, zone))
            put("count", view.events.size)
            put("truncated", view.truncated)
            put("events", JsonArray(view.events.map { e ->
                buildJsonObject {
                    put("title", e.title)
                    if (e.allDay) {
                        put("start", utcDate(e.beginMs).toString())
                        put("end", allDayEnd(e).toString())
                    } else {
                        put("start", isoOffset(e.beginMs, zone))
                        put("end", isoOffset(e.endMs, zone))
                    }
                    put("all_day", e.allDay)
                    if (includeDetails) {
                        e.location?.let { put("location", it) }
                        e.description?.let { put("description", it) }
                    }
                }
            }))
        }
    }

    /**
     * 干事「今天」卡片:全天在前、计时按开始时间;最多 [TODAY_CARD_MAX] 条,标出已过/进行中/下一件。
     * 超过上限时保留一件已过的和后面还没开始的,免得卡片上全是已经过去的事。
     */
    fun todayCard(view: View, nowMs: Long): CalendarTodayCard {
        val zone = view.window.zone
        val date = Instant.ofEpochMilli(view.window.fromMs).atZone(zone).toLocalDate()
        val ordered = view.events.sortedWith(compareBy({ !it.allDay }, { it.beginMs }, { it.endMs }, { it.eventId }, { it.title }))
        val nextBegin = ordered.filter { !it.allDay && it.beginMs > nowMs }.minOfOrNull { it.beginMs }
        val items = ordered.map { item(it, zone, date, nowMs, nextBegin) }
        val from = if (items.size <= TODAY_CARD_MAX) 0 else {
            val anchor = items.indexOfFirst { it.state != CalendarItemState.PAST }.let { if (it < 0) items.size else it }
            (anchor - 1).coerceIn(0, items.size - TODAY_CARD_MAX)
        }
        val shown = items.drop(from).take(TODAY_CARD_MAX)
        return CalendarTodayCard(date, zone, view.total, shown, items.size > shown.size)
    }

    private fun item(e: CalendarInstance, zone: ZoneId, date: LocalDate, nowMs: Long, nextBegin: Long?): CalendarTodayItem =
        CalendarTodayItem(
            title = e.title,
            allDay = e.allDay,
            state = stateOf(e, nowMs, nextBegin),
            startLabel = if (e.allDay) ALL_DAY_LABEL else timeLabel(e.beginMs, zone, date),
            endLabel = if (e.allDay) null else timeLabel(e.endMs, zone, date),
            location = e.location,
            instance = e,
        )

    /** 已结束的是「已过」;开始了还没结束的是「进行中」;接下来最早开始的那件是「下一件」。全天事件不参与。 */
    private fun stateOf(e: CalendarInstance, nowMs: Long, nextBegin: Long?): CalendarItemState {
        if (e.allDay) return CalendarItemState.ALL_DAY
        val ended = if (e.endMs > e.beginMs) e.endMs <= nowMs else e.beginMs < nowMs
        if (ended) return CalendarItemState.PAST
        if (e.beginMs <= nowMs) return CalendarItemState.NOW
        return if (nextBegin != null && e.beginMs == nextBegin) CalendarItemState.NEXT else CalendarItemState.UPCOMING
    }

    private fun timedOverlaps(e: CalendarInstance, w: CalendarWindow): Boolean =
        if (e.endMs <= e.beginMs) e.beginMs >= w.fromMs && e.beginMs < w.toMs
        else e.beginMs < w.toMs && e.endMs > w.fromMs

    /** 全天事件按 UTC 日期区间 [起, 止) 与窗口覆盖的本地日期比;END<=BEGIN 或同一天按 1 天算。 */
    private fun allDayOverlaps(e: CalendarInstance, w: CalendarWindow): Boolean {
        val first = Instant.ofEpochMilli(w.fromMs).atZone(w.zone).toLocalDate()
        val last = Instant.ofEpochMilli(w.toMs - 1).atZone(w.zone).toLocalDate()
        return !utcDate(e.beginMs).isAfter(last) && allDayEnd(e).isAfter(first)
    }

    private fun allDayEnd(e: CalendarInstance): LocalDate {
        val start = utcDate(e.beginMs)
        val raw = if (e.endMs <= e.beginMs) start.plusDays(1) else utcDate(e.endMs)
        return if (raw.isAfter(start)) raw else start.plusDays(1)
    }

    private fun CalendarInstance.normalized(includeDetails: Boolean) = copy(
        title = clean(title, TITLE_MAX) ?: "",
        location = if (includeDetails) clean(location, LOCATION_MAX) else null,
        description = if (includeDetails) clean(description, DESCRIPTION_MAX) else null,
        calendarDisplayName = clean(calendarDisplayName, TITLE_MAX),
    )

    private fun utcDate(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()

    /** 带偏移的 ISO-8601(秒固定写出,零偏移写成 +00:00)。 */
    private fun isoOffset(ms: Long, zone: ZoneId): String =
        Instant.ofEpochMilli(ms).atZone(zone).format(OFFSET_SECONDS)

    private fun timeLabel(ms: Long, zone: ZoneId, date: LocalDate): String {
        val at = Instant.ofEpochMilli(ms).atZone(zone)
        return if (at.toLocalDate() == date) at.format(CLOCK) else at.format(MONTH_DAY_CLOCK)
    }

    private const val ALL_DAY_LABEL = "全天"
    private val OFFSET_SECONDS: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx")
    private val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val MONTH_DAY_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

    /** 解析一个窗口端点;日期型的 [endOfDay] 为 true 时取次日 0 点(含当天整天)。 */
    private fun parse(raw: String, zone: ZoneId, endOfDay: Boolean): Long {
        val t = raw.trim()
        if (t.isEmpty()) throw RangeError("must not be blank")
        if (MILLIS.matches(t)) return t.toLongOrNull() ?: throw RangeError("must be epoch milliseconds")
        val iso = t.replace(' ', 'T')
        runCatching { return OffsetDateTime.parse(iso).toInstant().toEpochMilli() }
        runCatching { return ZonedDateTime.parse(iso).toInstant().toEpochMilli() }
        runCatching { return LocalDateTime.parse(iso).atZone(zone).toInstant().toEpochMilli() }
        runCatching {
            val day = LocalDate.parse(iso)
            return (if (endOfDay) day.plusDays(1) else day).atStartOfDay(zone).toInstant().toEpochMilli()
        }
        throw RangeError("must be an ISO date (2026-12-22), a date-time (2026-12-22T09:00 or 2026-12-22T09:00+08:00) or epoch milliseconds")
    }

    private val MILLIS = Regex("-?\\d{1,19}")
}

/** 今天卡片上一条的状态:全天、已过、进行中、下一件、之后。 */
enum class CalendarItemState { ALL_DAY, PAST, NOW, NEXT, UPCOMING }

/** 今天卡片上的一条;时间文字已经按设备时区写好,[instance] 留给界面展开详情(不进模型)。 */
data class CalendarTodayItem(
    val title: String, val allDay: Boolean, val state: CalendarItemState,
    val startLabel: String, val endLabel: String?, val location: String?,
    val instance: CalendarInstance,
)

/** 今天卡片:[total] 是今天窗口内的全部事件数,[items] 最多 [CalendarAgenda.TODAY_CARD_MAX] 条,[hasMore] 表示还有没列出来的。 */
data class CalendarTodayCard(
    val date: LocalDate, val zone: ZoneId, val total: Int,
    val items: List<CalendarTodayItem>, val hasMore: Boolean,
)
