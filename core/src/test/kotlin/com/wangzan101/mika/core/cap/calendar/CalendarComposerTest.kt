package com.wangzan101.mika.core.cap.calendar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** 提醒文本:只列今天还没结束的事(全天始终保留)、按时间排序、行数与字数有上限、不含描述与原始 id、无权限回退基础文本。 */
class CalendarComposerTest {
    private val zone = ZoneId.of("Asia/Shanghai")

    private fun at(h: Int, min: Int = 0): Long =
        LocalDateTime.of(2026, 12, 22, h, min).atZone(zone).toInstant().toEpochMilli()

    private fun window() = CalendarAgenda.window(zone, "2026-12-22", "2026-12-22")

    private fun timed(
        id: Long, startHour: Int, endHour: Int, title: String,
        location: String? = null, description: String? = null,
    ) = CalendarInstance(id, 1L, at(startHour), at(endHour), false, title, location, description, "工作")

    private fun allDay(id: Long, title: String) = CalendarInstance(
        id, 1L, LocalDate.of(2026, 12, 22).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        LocalDate.of(2026, 12, 22).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        true, title, null, null, "工作",
    )

    private fun view(events: List<CalendarInstance>) =
        CalendarAgenda.select(events, window(), null, CalendarAgenda.MAX_LIMIT, includeDetails = true)

    @Test fun keepsUnfinishedTimedEventsAndAllDayOnes() {
        val now = at(10, 30)
        val lines = CalendarComposer.lines(view(listOf(
            allDay(1, "出差"),
            timed(2, 9, 10, "已过"),
            timed(3, 10, 11, "进行中"),
            timed(4, 14, 15, "下一件"),
        )), now)
        assertEquals(listOf("全天 出差", "10:00–11:00 进行中", "14:00–15:00 下一件"), lines)
    }

    @Test fun linesCarryNoDescriptionOrRawIds() {
        val now = at(8, 0)
        val lines = CalendarComposer.lines(view(listOf(
            timed(7, 9, 10, "周会", "三楼", "绝密备注 12345"),
        )), now)
        val text = lines.joinToString("\n")
        assertTrue(text, text.contains("三楼"))
        assertFalse(text, text.contains("绝密"))
        assertFalse(text, text.contains("12345"))
        assertFalse(text, text.contains("7"))
    }

    @Test fun capsLinesAndCharacters() {
        val now = at(0, 1)
        val many = (1..20).map { timed(it.toLong(), it, it + 1, "日程$it") }
        val lines = CalendarComposer.lines(view(many), now)
        assertEquals(CalendarComposer.MAX_LINES, lines.size)
        val text = CalendarComposer.compose("记得喝水", CalendarReadResult.Ok(many, false), window(), now)
        assertTrue(text, text.startsWith("记得喝水"))
        assertTrue("长度 ${text.length}", text.length <= CalendarComposer.MAX_CHARS)
        assertTrue("行数 ${text.lines().size}", text.lines().size <= CalendarComposer.MAX_LINES + 1)
    }

    @Test fun longTitlesAreCutShort() {
        val now = at(8, 0)
        val line = CalendarComposer.lines(view(listOf(timed(1, 9, 10, "标".repeat(200)))), now).single()
        assertTrue(line, line.length <= CalendarComposer.TITLE_MAX + 20)
    }

    @Test fun composeAppendsTodayLinesToTheBaseText() {
        val text = CalendarComposer.compose(
            "记得喝水",
            CalendarReadResult.Ok(listOf(allDay(1, "出差"), timed(2, 14, 15, "周会")), false),
            window(), at(10, 30),
        )
        assertEquals("记得喝水\n全天 出差\n14:00–15:00 周会", text)
    }

    @Test fun fallsBackToTheBaseTextWithoutCalendarAccessOrEvents() {
        val base = "记得喝水"
        val now = at(10, 30)
        assertEquals(base, CalendarComposer.compose(base, CalendarReadResult.PermissionMissing, window(), now))
        assertEquals(base, CalendarComposer.compose(base, CalendarReadResult.Unavailable("no provider"), window(), now))
        assertEquals(base, CalendarComposer.compose(base, CalendarReadResult.Ok(emptyList(), false), window(), now))
        // 只剩已经结束的事:也回退基础文本,不编造
        val ended = CalendarReadResult.Ok(listOf(timed(1, 9, 10, "已过")), false)
        assertEquals(base, CalendarComposer.compose(base, ended, window(), now))
    }
}
