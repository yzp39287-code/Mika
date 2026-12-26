package com.wangzan101.mika.core.cap.calendar

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** 窗口、裁剪、去重、排序、limit、输出格式化:UTC+8 / UTC-8 / DST、全天、跨日、边界。 */
class CalendarAgendaTest {
    private val shanghai = ZoneId.of("Asia/Shanghai")
    private val la = ZoneId.of("America/Los_Angeles")

    private fun at(zone: ZoneId, y: Int, m: Int, d: Int, h: Int, min: Int = 0): Long =
        LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()

    private fun utcDay(y: Int, m: Int, d: Int): Long =
        LocalDate.of(y, m, d).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    private fun timed(
        id: Long, begin: Long, end: Long, title: String = "e$id",
        location: String? = null, description: String? = null,
    ) = CalendarInstance(id, 1L, begin, end, false, title, location, description, "工作")

    /** [endDay] 为 null 表示 END<=BEGIN(单日全天,按 1 天算)。 */
    private fun allDay(id: Long, startDay: LocalDate, endDay: LocalDate?, title: String = "a$id") =
        CalendarInstance(
            id, 1L, startDay.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            (endDay ?: startDay).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            true, title, null, null, "工作",
        )

    private fun shanghaiToday() = CalendarAgenda.window(shanghai, "2026-12-22", "2026-12-22")

    private fun assertRangeError(block: () -> Unit) {
        try { block() } catch (e: CalendarAgenda.RangeError) { return }
        fail("expected a RangeError")
    }

    // ---- 窗口 ----

    @Test fun todayIsLocalMidnightToMidnight() {
        val w = CalendarAgenda.today(shanghai, at(shanghai, 2026, 12, 22, 15, 30))
        assertEquals(at(shanghai, 2026, 12, 22, 0), w.fromMs)
        assertEquals(at(shanghai, 2026, 12, 23, 0), w.toMs)
        assertEquals(24 * 3_600_000L, w.toMs - w.fromMs)
    }

    /** 本地日长度按 atStartOfDay 算:DST 那天不是 24 小时。 */
    @Test fun todayFollowsDaylightSaving() {
        val spring = CalendarAgenda.today(la, at(la, 2026, 3, 8, 12))
        assertEquals(23 * 3_600_000L, spring.toMs - spring.fromMs)
        val fall = CalendarAgenda.today(la, at(la, 2026, 11, 1, 12))
        assertEquals(25 * 3_600_000L, fall.toMs - fall.fromMs)
    }

    @Test fun windowParsesDatesDateTimesOffsetsAndMillis() {
        val twoDays = CalendarAgenda.window(shanghai, "2026-12-22", "2026-12-23")
        assertEquals(at(shanghai, 2026, 12, 22, 0), twoDays.fromMs)
        // 日期型的 to 含当天整天
        assertEquals(at(shanghai, 2026, 12, 24, 0), twoDays.toMs)

        val hours = CalendarAgenda.window(shanghai, "2026-12-22T09:00", "2026-12-22T18:00")
        assertEquals(at(shanghai, 2026, 12, 22, 9), hours.fromMs)
        assertEquals(at(shanghai, 2026, 12, 22, 18), hours.toMs)

        val offset = CalendarAgenda.window(shanghai, "2026-12-22T09:00+08:00", "2026-12-22T18:00+08:00")
        assertEquals(hours.fromMs, offset.fromMs)
        assertEquals(hours.toMs, offset.toMs)

        val spaced = CalendarAgenda.window(shanghai, "2026-12-22 09:00", null)
        assertEquals(at(shanghai, 2026, 12, 22, 9), spaced.fromMs)
        // 只给 from:到那一天的次日 0 点
        assertEquals(at(shanghai, 2026, 12, 23, 0), spaced.toMs)

        val onlyTo = CalendarAgenda.window(shanghai, null, "2026-12-22")
        assertEquals(at(shanghai, 2026, 12, 22, 0), onlyTo.fromMs)
        assertEquals(at(shanghai, 2026, 12, 23, 0), onlyTo.toMs)

        val millis = CalendarAgenda.window(shanghai, "${hours.fromMs}", "${hours.toMs}")
        assertEquals(hours.fromMs, millis.fromMs)
        assertEquals(hours.toMs, millis.toMs)
    }

    @Test fun windowWithoutArgumentsIsToday() {
        val now = at(shanghai, 2026, 12, 22, 15, 30)
        assertEquals(CalendarAgenda.today(shanghai, now), CalendarAgenda.window(shanghai, null, null, now))
    }

    @Test fun windowRejectsBadRanges() {
        assertRangeError { CalendarAgenda.window(shanghai, "2026-12-22T10:00", "2026-12-22T09:00") }
        // 只给日期时 to 含当天整天:同一天是合法的一整天,反过来的日期才不成区间
        assertRangeError { CalendarAgenda.window(shanghai, "2026-12-23", "2026-12-22") }
        assertRangeError { CalendarAgenda.window(shanghai, "2026-12-01", "2027-01-05") }
        assertRangeError { CalendarAgenda.window(shanghai, "tomorrow", null) }
        assertRangeError { CalendarAgenda.window(shanghai, "  ", null) }
        // 正好 31 天可以
        val ok = CalendarAgenda.window(shanghai, "2026-12-01", "2026-12-31")
        assertEquals(at(shanghai, 2026, 12, 1, 0), ok.fromMs)
        assertEquals(at(shanghai, 2027, 1, 1, 0), ok.toMs)
    }

    @Test fun providerWindowExpandsOneDayEachSide() {
        val p = CalendarAgenda.providerWindow(shanghaiToday())
        assertEquals(at(shanghai, 2026, 12, 21, 0), p.fromMs)
        assertEquals(at(shanghai, 2026, 12, 24, 0), p.toMs)
    }

    // ---- 裁剪 ----

    @Test fun timedEventsClipToTheWindow() {
        val w = shanghaiToday()
        val z = shanghai
        val events = listOf(
            timed(1, at(z, 2026, 12, 22, 9), at(z, 2026, 12, 22, 10), "内"),
            timed(2, at(z, 2026, 12, 21, 23), at(z, 2026, 12, 22, 1), "跨起点"),
            timed(3, at(z, 2026, 12, 21, 23), at(z, 2026, 12, 22, 0), "恰在起点结束"),
            timed(4, at(z, 2026, 12, 23, 0), at(z, 2026, 12, 23, 1), "恰在终点开始"),
            timed(5, at(z, 2026, 12, 22, 0), at(z, 2026, 12, 22, 1), "恰在起点开始"),
            timed(6, at(z, 2026, 12, 22, 12), at(z, 2026, 12, 22, 12), "零时长在窗内"),
            timed(7, at(z, 2026, 12, 23, 0), at(z, 2026, 12, 23, 0), "零时长在终点"),
            timed(8, at(z, 2026, 12, 22, 0), at(z, 2026, 12, 22, 0), "零时长在起点"),
            timed(9, at(z, 2026, 12, 23, 9), at(z, 2026, 12, 23, 10), "之后"),
        )
        val view = CalendarAgenda.select(events, w)
        // BEGIN ASC, END ASC:跨起点的那件最早,两件同时开始的按结束时间
        assertEquals(listOf("跨起点", "零时长在起点", "恰在起点开始", "内", "零时长在窗内"), view.events.map { it.title })
        assertEquals(5, view.total)
        assertFalse(view.truncated)
    }

    @Test fun allDayEventsUseUtcDatesInBothZones() {
        val day = LocalDate.of(2026, 12, 22)
        for (zone in listOf(shanghai, la)) {
            val w = CalendarAgenda.window(zone, "2026-12-22", "2026-12-22")
            val events = listOf(
                allDay(1, day, null, "当天"),
                allDay(2, LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 24), "跨多天"),
                allDay(3, LocalDate.of(2026, 12, 23), null, "后一天"),
                allDay(4, LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 22), "前一天"),
            )
            val view = CalendarAgenda.select(events, w)
            assertEquals(zone.id, listOf("跨多天", "当天"), view.events.map { it.title })
        }
    }

    /** 同一个时刻在不同时区落在不同的本地日:计时事件按窗口裁剪,全天事件按日期。 */
    @Test fun theSameInstantLandsInDifferentLocalDays() {
        val instant = at(shanghai, 2026, 12, 23, 15, 30) // 洛杉矶还是 12-22 23:30
        val event = timed(1, instant, instant + 3_600_000, "会")
        val sh = CalendarAgenda.select(listOf(event), CalendarAgenda.window(shanghai, "2026-12-22", "2026-12-22"))
        assertEquals(emptyList<String>(), sh.events.map { it.title })
        val west = CalendarAgenda.select(listOf(event), CalendarAgenda.window(la, "2026-12-22", "2026-12-22"))
        assertEquals(listOf("会"), west.events.map { it.title })
    }

    @Test fun allDayWithEndNotAfterBeginCountsAsOneDay() {
        val w = shanghaiToday()
        val zero = CalendarInstance(1, 1L, utcDay(2026, 12, 22), utcDay(2026, 12, 22), true, "零长全天", null, null, null)
        val view = CalendarAgenda.select(listOf(zero), w)
        assertEquals(listOf("零长全天"), view.events.map { it.title })
        val json = CalendarAgenda.toolJson(view, includeDetails = false)
        val e = json["events"]!!.jsonArray.single().jsonObject
        assertEquals("2026-12-22", e["start"]!!.jsonPrimitive.content)
        assertEquals("2026-12-23", e["end"]!!.jsonPrimitive.content)
    }

    // ---- 去重、排序、limit ----

    @Test fun dedupeKeyIsEventIdBeginEnd() {
        val w = shanghaiToday()
        val z = shanghai
        val a = timed(7, at(z, 2026, 12, 22, 9), at(z, 2026, 12, 22, 10), "上午")
        val dup = timed(7, at(z, 2026, 12, 22, 9), at(z, 2026, 12, 22, 10), "上午")
        val other = timed(7, at(z, 2026, 12, 22, 14), at(z, 2026, 12, 22, 15), "下午")
        val view = CalendarAgenda.select(listOf(a, dup, other), w)
        assertEquals(listOf("上午", "下午"), view.events.map { it.title })
        assertEquals(2, view.total)
    }

    @Test fun sortsByBeginThenEndAndAppliesLimit() {
        val w = shanghaiToday()
        val z = shanghai
        val events = listOf(
            timed(1, at(z, 2026, 12, 22, 10), at(z, 2026, 12, 22, 11), "b"),
            timed(2, at(z, 2026, 12, 22, 9), at(z, 2026, 12, 22, 11), "a"),
            timed(3, at(z, 2026, 12, 22, 9), at(z, 2026, 12, 22, 10), "c"),
        )
        val view = CalendarAgenda.select(events, w, limit = 2)
        assertEquals(listOf("c", "a"), view.events.map { it.title })
        assertEquals(3, view.total)
        assertTrue(view.truncated)
        val all = CalendarAgenda.select(events, w, limit = 100)
        assertEquals(listOf("c", "a", "b"), all.events.map { it.title })
        assertFalse(all.truncated)
    }

    @Test fun limitIsCappedToTheMaximum() {
        val w = shanghaiToday()
        val events = (1..120).map { timed(it.toLong(), at(shanghai, 2026, 12, 22, 1), at(shanghai, 2026, 12, 22, 2), "e$it") }
        assertEquals(CalendarAgenda.MAX_LIMIT, CalendarAgenda.select(events, w, limit = 5000).events.size)
        assertEquals(120, CalendarAgenda.select(events, w, limit = 5000).total)
    }

    // ---- 文字 ----

    @Test fun textMatchesTitleLocationAndDescriptionOnlyWithDetails() {
        val e = timed(1, 0, 1, "周会", "三楼", "带上季度报表")
        assertTrue(CalendarAgenda.matches(e, "周", false))
        assertTrue(CalendarAgenda.matches(e, "三楼", false))
        assertFalse(CalendarAgenda.matches(e, "报表", false))
        assertTrue(CalendarAgenda.matches(e, "报表", true))
        assertTrue(CalendarAgenda.matches(e, null, false))
        assertTrue(CalendarAgenda.matches(e, "   ", false))
        assertFalse(CalendarAgenda.matches(e, "体检", false))
    }

    @Test fun selectFiltersByText() {
        val w = shanghaiToday()
        val z = shanghai
        val events = listOf(
            timed(1, at(z, 2026, 12, 22, 9), at(z, 2026, 12, 22, 10), "周会", "三楼", "带上报表"),
            timed(2, at(z, 2026, 12, 22, 11), at(z, 2026, 12, 22, 12), "体检", "医院", null),
        )
        assertEquals(listOf("周会"), CalendarAgenda.select(events, w, "三楼").events.map { it.title })
        assertEquals(emptyList<String>(), CalendarAgenda.select(events, w, "报表").events.map { it.title })
        assertEquals(listOf("周会"), CalendarAgenda.select(events, w, "报表", includeDetails = true).events.map { it.title })
    }

    @Test fun cleanStripsControlCharactersAndTruncates() {
        assertEquals("a b", CalendarAgenda.clean("a\u0000b", 10))
        assertEquals("a b", CalendarAgenda.clean("a\nb", 10))
        assertEquals("x", CalendarAgenda.clean("x\u2028", 10))
        assertEquals("abc", CalendarAgenda.clean("abc", 3))
        assertEquals("ab", CalendarAgenda.clean("abcdef", 2))
        assertNull(CalendarAgenda.clean("   ", 10))
        assertNull(CalendarAgenda.clean(null, 10))
    }

    @Test fun selectTruncatesAndHidesDetailsByDefault() {
        val w = shanghaiToday()
        val e = timed(1, at(shanghai, 2026, 12, 22, 9), at(shanghai, 2026, 12, 22, 10), "标".repeat(200), "地".repeat(300), "述".repeat(900))
        val plain = CalendarAgenda.select(listOf(e), w).events.single()
        assertEquals(CalendarAgenda.TITLE_MAX, plain.title.length)
        assertNull(plain.location)
        assertNull(plain.description)
        val detailed = CalendarAgenda.select(listOf(e), w, includeDetails = true).events.single()
        assertEquals(CalendarAgenda.LOCATION_MAX, detailed.location!!.length)
        assertEquals(CalendarAgenda.DESCRIPTION_MAX, detailed.description!!.length)
    }

    // ---- 输出 ----

    @Test fun toolJsonFollowsTheAgreedShape() {
        val w = shanghaiToday()
        val z = shanghai
        val events = listOf(
            timed(1, at(z, 2026, 12, 22, 9), at(z, 2026, 12, 22, 10), "周会", "三楼", "带上报表"),
            allDay(2, LocalDate.of(2026, 12, 22), null, "出差"),
        )
        val view = CalendarAgenda.select(events, w)
        val json = CalendarAgenda.toolJson(view, includeDetails = false)
        assertEquals("true", json["ok"]!!.jsonPrimitive.content)
        assertEquals("Asia/Shanghai", json["timezone"]!!.jsonPrimitive.content)
        assertEquals("2026-12-22T00:00:00+08:00", json["from"]!!.jsonPrimitive.content)
        assertEquals("2026-12-23T00:00:00+08:00", json["to"]!!.jsonPrimitive.content)
        assertEquals("2", json["count"]!!.jsonPrimitive.content)
        assertEquals("false", json["truncated"]!!.jsonPrimitive.content)
        val out = json["events"]!!.jsonArray.map { it.jsonObject }
        // 全天事件按 UTC 日期,end 排他;计时事件带偏移
        assertEquals(listOf("出差", "周会"), out.map { it["title"]!!.jsonPrimitive.content })
        assertEquals("2026-12-22", out[0]["start"]!!.jsonPrimitive.content)
        assertEquals("2026-12-23", out[0]["end"]!!.jsonPrimitive.content)
        assertEquals("true", out[0]["all_day"]!!.jsonPrimitive.content)
        assertEquals("2026-12-22T09:00:00+08:00", out[1]["start"]!!.jsonPrimitive.content)
        assertEquals("2026-12-22T10:00:00+08:00", out[1]["end"]!!.jsonPrimitive.content)
        assertEquals("false", out[1]["all_day"]!!.jsonPrimitive.content)
        for (e in out) {
            assertNull(e["location"])
            assertNull(e["description"])
            assertNull(e["eventId"])
            assertNull(e["calendarId"])
        }
        val detailed = CalendarAgenda.toolJson(CalendarAgenda.select(events, w, includeDetails = true), includeDetails = true)
        val d = detailed["events"]!!.jsonArray.map { it.jsonObject }.single { it["title"]!!.jsonPrimitive.content == "周会" }
        assertEquals("三楼", d["location"]!!.jsonPrimitive.content)
        assertEquals("带上报表", d["description"]!!.jsonPrimitive.content)
    }

    @Test fun todayCardMarksPastNowNextAndCapsAtFive() {
        val w = shanghaiToday()
        val z = shanghai
        val now = at(z, 2026, 12, 22, 10, 30)
        val events = listOf(
            allDay(1, LocalDate.of(2026, 12, 22), null, "全天会"),
            timed(2, at(z, 2026, 12, 22, 9), at(z, 2026, 12, 22, 10), "已过"),
            timed(3, at(z, 2026, 12, 22, 10), at(z, 2026, 12, 22, 11), "进行中"),
            timed(4, at(z, 2026, 12, 22, 14), at(z, 2026, 12, 22, 15), "下一件"),
            timed(5, at(z, 2026, 12, 22, 16), at(z, 2026, 12, 22, 17), "之后"),
        )
        val card = CalendarAgenda.todayCard(CalendarAgenda.select(events, w, limit = 100), now)
        assertEquals(LocalDate.of(2026, 12, 22), card.date)
        assertEquals(5, card.total)
        assertEquals(listOf("全天会", "已过", "进行中", "下一件", "之后"), card.items.map { it.title })
        assertEquals(
            listOf(CalendarItemState.ALL_DAY, CalendarItemState.PAST, CalendarItemState.NOW, CalendarItemState.NEXT, CalendarItemState.UPCOMING),
            card.items.map { it.state },
        )
        assertEquals("全天", card.items[0].startLabel)
        assertEquals("09:00", card.items[1].startLabel)
        assertEquals("10:00", card.items[1].endLabel)
        assertFalse(card.hasMore)

        val many = (1..8).map { timed(it.toLong(), at(z, 2026, 12, 22, it + 8), at(z, 2026, 12, 22, it + 9), "e$it") }
        val capped = CalendarAgenda.todayCard(CalendarAgenda.select(many, w, limit = 100), now)
        assertEquals(CalendarAgenda.TODAY_CARD_MAX, capped.items.size)
        assertEquals(8, capped.total)
        assertTrue(capped.hasMore)
        assertEquals(listOf("e1", "e2", "e3", "e4", "e5"), capped.items.map { it.title })
    }
}
