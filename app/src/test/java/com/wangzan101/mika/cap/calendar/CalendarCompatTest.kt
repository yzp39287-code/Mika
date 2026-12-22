package com.wangzan101.mika.cap.calendar

import com.wangzan101.mika.core.cap.calendar.CalendarInstance
import com.wangzan101.mika.core.cap.calendar.CalendarReadPort
import com.wangzan101.mika.core.cap.calendar.CalendarReadResult
import com.wangzan101.mika.core.cap.calendar.CalendarWindow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

/**
 * `phone_data_read kind=calendar` 的只读兼容层:错误映射、默认不带地点和描述、不暴露事件 id。
 * 端口是假的,不碰安卓的日历提供方。
 */
class CalendarCompatTest {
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

    private class FakePort(val result: CalendarReadResult) : CalendarReadPort {
        override suspend fun query(window: CalendarWindow, text: String?, limit: Int, includeDetails: Boolean) = result
    }

    private fun at(hour: Int) = LocalDateTime.of(2026, 12, 22, hour, 0).atZone(zone).toInstant().toEpochMilli()

    private val sample = CalendarInstance(
        eventId = 42, calendarId = 7, beginMs = at(9), endMs = at(10), allDay = false,
        title = "周会", location = "三楼会议室", description = "带上周报", calendarDisplayName = "工作",
    )

    private fun args(vararg pairs: Pair<String, Any?>) = buildJsonObject {
        pairs.forEach { (k, v) -> when (v) {
            is String -> put(k, v)
            is Int -> put(k, v)
            is Boolean -> put(k, v)
            else -> put(k, JsonPrimitive(v?.toString()))
        } }
    }

    @Test fun okResultCarriesNoIdsAndNoDetailsByDefault() = runTest {
        val json = CalendarCompat.search(FakePort(CalendarReadResult.Ok(listOf(sample), false)), args(), now)
        assertEquals(true, json["ok"]?.jsonPrimitive?.content?.toBoolean())
        assertEquals("Asia/Shanghai", json["timezone"]?.jsonPrimitive?.content)
        val event = json["events"]!!.jsonArray.single().jsonObject
        assertEquals("周会", event["title"]?.jsonPrimitive?.content)
        assertEquals(false, event["all_day"]?.jsonPrimitive?.content?.toBoolean())
        assertNull("不暴露事件 id", event["id"])
        assertNull("默认不带地点", event["location"])
        assertNull("默认不带描述", event["description"])
        assertEquals("工作", event["calendar"]?.jsonPrimitive?.content)
        // 计时事件给带偏移的时间,不写无时区的 yyyy-MM-dd HH:mm:ss
        assertTrue(event["start"]!!.jsonPrimitive.content.contains("+08:00"))
    }

    @Test fun detailsComeBackOnlyWhenAsked() = runTest {
        val json = CalendarCompat.search(
            FakePort(CalendarReadResult.Ok(listOf(sample), false)),
            args("include_details" to true), now,
        )
        val event = json["events"]!!.jsonArray.single().jsonObject
        assertEquals("三楼会议室", event["location"]?.jsonPrimitive?.content)
        assertEquals("带上周报", event["description"]?.jsonPrimitive?.content)
    }

    @Test fun allDayEventsUseUtcDates() = runTest {
        val allDay = sample.copy(
            beginMs = java.time.LocalDate.of(2026, 12, 22).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli(),
            endMs = java.time.LocalDate.of(2026, 12, 23).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli(),
            allDay = true,
        )
        val json = CalendarCompat.search(FakePort(CalendarReadResult.Ok(listOf(allDay), false)), args(), now)
        val event = json["events"]!!.jsonArray.single().jsonObject
        assertEquals("2026-12-22", event["start"]?.jsonPrimitive?.content)
        assertEquals("2026-12-23", event["end"]?.jsonPrimitive?.content)
    }

    @Test fun permissionMissingIsReportedAsSuch() = runTest {
        val json = CalendarCompat.search(FakePort(CalendarReadResult.PermissionMissing), args(), now)
        assertEquals(false, json["ok"]?.jsonPrimitive?.content?.toBoolean())
        assertEquals("permission_missing", json["error"]?.jsonPrimitive?.content)
    }

    @Test fun unavailableIsReportedAsSuch() = runTest {
        val json = CalendarCompat.search(FakePort(CalendarReadResult.Unavailable("calendar_provider_error")), args(), now)
        assertEquals("calendar_unavailable", json["error"]?.jsonPrimitive?.content)
    }

    @Test fun anImpossibleRangeIsRefusedInsteadOfGuessed() = runTest {
        val json = CalendarCompat.search(
            FakePort(CalendarReadResult.Ok(emptyList(), false)),
            args("from" to "2026-12-25", "to" to "2026-12-20"), now,
        )
        assertEquals("bad_range", json["error"]?.jsonPrimitive?.content)
    }

    @Test fun emptyDayIsAnOkResultWithNoEvents() = runTest {
        val json: JsonObject = CalendarCompat.search(FakePort(CalendarReadResult.Ok(emptyList(), false)), args(), now)
        assertEquals(true, json["ok"]?.jsonPrimitive?.content?.toBoolean())
        assertEquals(0, json["count"]?.jsonPrimitive?.content?.toInt())
        assertTrue(json["events"]!!.jsonArray.isEmpty())
        assertFalse(json["truncated"]!!.jsonPrimitive.content.toBoolean())
    }
}
