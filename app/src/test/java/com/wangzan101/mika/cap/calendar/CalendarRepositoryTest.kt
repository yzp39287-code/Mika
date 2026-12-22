package com.wangzan101.mika.cap.calendar

import com.wangzan101.mika.core.cap.calendar.CalendarInstance
import com.wangzan101.mika.core.cap.calendar.CalendarItemState
import com.wangzan101.mika.core.cap.calendar.CalendarReadPort
import com.wangzan101.mika.core.cap.calendar.CalendarReadResult
import com.wangzan101.mika.core.cap.calendar.CalendarWindow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

/**
 * Repository 的行为:没权限、读不到、读到各走各的状态;缓存只在内存里活一分钟,刷新和 invalidate 都会重读。
 * 端口是假的,不碰安卓的日历提供方。
 */
class CalendarRepositoryTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = LocalDateTime.of(2026, 12, 22, 10, 0).atZone(zone).toInstant().toEpochMilli()
    private lateinit var original: TimeZone

    @Before fun fixedZone() {
        original = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
    }

    @After fun restoreZone() {
        TimeZone.setDefault(original)
    }

    private class FakePort(var result: CalendarReadResult) : CalendarReadPort {
        var calls = 0
        var lastLimit = 0
        var lastDetails = false
        var lastText: String? = null
        override suspend fun query(window: CalendarWindow, text: String?, limit: Int, includeDetails: Boolean): CalendarReadResult {
            calls++
            lastText = text
            lastLimit = limit
            lastDetails = includeDetails
            return result
        }
    }

    private fun at(hour: Int, minute: Int = 0) =
        LocalDateTime.of(2026, 12, 22, hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun event(id: Long, from: Long, to: Long, title: String) =
        CalendarInstance(id, 1L, from, to, false, title, null, null, "工作")

    private fun repository(port: CalendarReadPort) = CalendarRepository(port) { true }

    @Test fun permissionMissingIsItsOwnState() = runTest {
        val port = FakePort(CalendarReadResult.PermissionMissing)
        assertEquals(CalendarRepository.Today.PermissionMissing, repository(port).today(now))
    }

    /** 读不到不是「今天没有日程」:卡片要能说出区别。 */
    @Test fun unavailableIsNotAnEmptyDay() = runTest {
        val port = FakePort(CalendarReadResult.Unavailable("calendar_provider_missing"))
        val state = repository(port).today(now)
        assertTrue(state is CalendarRepository.Today.Unavailable)
        assertEquals("calendar_provider_missing", (state as CalendarRepository.Today.Unavailable).reason)
    }

    @Test fun eventsBecomeATodayCardWithPastNowAndNext() = runTest {
        val port = FakePort(CalendarReadResult.Ok(
            listOf(
                event(1, at(9), at(10), "周会"),
                event(2, at(10), at(11), "评审"),
                event(3, at(14), at(15), "体检"),
            ),
            truncated = false,
        ))
        val state = repository(port).today(now) as CalendarRepository.Today.Ready
        assertFalse(state.noCalendars)
        assertEquals(3, state.card.total)
        assertEquals(
            listOf(CalendarItemState.PAST, CalendarItemState.NOW, CalendarItemState.NEXT),
            state.card.items.map { it.state },
        )
        // 卡片展开详情要看地点,用户点「查看备注」才看描述:这一次读带详情
        assertTrue(port.lastDetails)
        assertEquals(null, port.lastText)
    }

    @Test fun todayIsCachedInMemoryForAMinuteAndRefreshReadsAgain() = runTest {
        val port = FakePort(CalendarReadResult.Ok(emptyList(), truncated = false))
        val repo = repository(port)
        repo.today(now)
        repo.today(now + 30_000)
        assertEquals("同一分钟内的第二次读不该再查", 1, port.calls)
        repo.today(now + 30_000, refresh = true)
        assertEquals(2, port.calls)
        // 刷新那次把缓存时间也往前推了:再过 61 秒(离上次读 60 秒以上)才重读
        repo.today(now + 91_000)
        assertEquals("过了一分钟要重读", 3, port.calls)
    }

    @Test fun invalidateDropsTheCache() = runTest {
        val port = FakePort(CalendarReadResult.Ok(emptyList(), truncated = false))
        val repo = repository(port)
        repo.today(now)
        repo.invalidate()
        repo.today(now)
        assertEquals(2, port.calls)
    }

    /** 端口给的是扩过窗口的行:今天窗口外的不该进卡片。 */
    @Test fun eventsOutsideTodayAreClipped() = runTest {
        val yesterday = LocalDateTime.of(2026, 12, 21, 9, 0).atZone(zone).toInstant().toEpochMilli()
        val port = FakePort(CalendarReadResult.Ok(
            listOf(event(1, yesterday, yesterday + 3_600_000, "昨天"), event(2, at(14), at(15), "今天")),
            truncated = false,
        ))
        val state = repository(port).today(now) as CalendarRepository.Today.Ready
        assertEquals(1, state.card.total)
        assertEquals("今天", state.card.items.single().title)
    }
}
