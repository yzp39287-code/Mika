package com.wangzan101.mika.core.cap.calendar

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 提醒里的日历文本:最多 [MAX_LINES] 行、整段不超过 [MAX_CHARS] 个字符;按时间排序,全天在前。
 * 只列今天还没结束的事(全天事件始终保留);不含描述、参与人、账户、原始 id。
 * 没有权限、读不到日历、今天没有日程时原样回退基础文本,绝不编造日程。
 */
object CalendarComposer {
    const val MAX_LINES = 6
    const val MAX_CHARS = 800
    /** 一行里的标题、地点各最多多少字,免得一条日程把整段撑满。 */
    const val TITLE_MAX = 40
    const val LOCATION_MAX = 40

    /**
     * 提醒要列的那几行(已按时间排序、已截断)。[view] 是今天的窗口裁剪结果。
     * 计时事件只留尚未结束的;全天事件不管什么时候开始都留着。
     */
    fun lines(view: CalendarAgenda.View, nowMs: Long): List<String> {
        val zone = view.window.zone
        val date = Instant.ofEpochMilli(view.window.fromMs).atZone(zone).toLocalDate()
        return view.events
            .filter { it.allDay || notEnded(it, nowMs) }
            .sortedWith(compareBy({ !it.allDay }, { it.beginMs }, { it.endMs }, { it.eventId }, { it.title }))
            .take(MAX_LINES)
            .map { line(it, zone, date) }
    }

    /**
     * 提醒正文:[base] 是提醒自己的话,后面接今天的日程。
     * [result] 不是 Ok(没权限、读不到)或今天没有可列的日程时,原样返回 [base]。
     */
    fun compose(base: String, result: CalendarReadResult, window: CalendarWindow, nowMs: Long): String {
        val lines = when (result) {
            is CalendarReadResult.Ok ->
                lines(CalendarAgenda.select(result.events, window, null, CalendarAgenda.MAX_LIMIT, includeDetails = true), nowMs)
            CalendarReadResult.PermissionMissing -> emptyList()
            is CalendarReadResult.Unavailable -> emptyList()
        }
        return fit(base, lines)
    }

    /** 一行:全天写「全天」,计时的写「起–止」;后面是标题,地点有就带括号。 */
    private fun line(e: CalendarInstance, zone: ZoneId, date: LocalDate): String {
        val whenText = if (e.allDay) ALL_DAY else "${clock(e.beginMs, zone, date)}–${clock(e.endMs, zone, date)}"
        val title = CalendarAgenda.clean(e.title, TITLE_MAX).orEmpty()
        val where = CalendarAgenda.clean(e.location, LOCATION_MAX)?.let { "（$it）" }.orEmpty()
        return "$whenText $title$where".trim()
    }

    /** 还没结束:有时长的看结束时间,零时长的看开始时间。 */
    private fun notEnded(e: CalendarInstance, nowMs: Long): Boolean =
        if (e.endMs > e.beginMs) e.endMs > nowMs else e.beginMs >= nowMs

    /** 接在 [base] 后面,行数不超过 [MAX_LINES]、整段不超过 [MAX_CHARS];装不下的行不要。 */
    private fun fit(base: String, lines: List<String>): String {
        val out = mutableListOf<String>()
        var total = base.length
        for (l in lines) {
            if (out.size >= MAX_LINES || total + l.length + 1 > MAX_CHARS) break
            out += l
            total += l.length + 1
        }
        return if (out.isEmpty()) base else (listOf(base) + out).joinToString("\n")
    }

    private fun clock(ms: Long, zone: ZoneId, date: LocalDate): String {
        val at = Instant.ofEpochMilli(ms).atZone(zone)
        return if (at.toLocalDate() == date) at.format(CLOCK) else at.format(MONTH_DAY_CLOCK)
    }

    private const val ALL_DAY = "全天"
    private val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val MONTH_DAY_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")
}
