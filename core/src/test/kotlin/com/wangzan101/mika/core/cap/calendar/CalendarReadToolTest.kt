package com.wangzan101.mika.core.cap.calendar

import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.tool.FakeScreen
import com.wangzan101.mika.core.tool.execute
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** calendar_read:参数默认值与上限、结果字段、权限缺失、端口缺失时如实报不可用,绝不编造。 */
class CalendarReadToolTest {
    private val zone: ZoneId = ZoneId.systemDefault()

    private class FakePort(private val answer: () -> CalendarReadResult) : CalendarReadPort {
        var asked: CalendarWindow? = null
        var text: String? = null
        var limit: Int = -1
        var details: Boolean? = null
        override suspend fun query(window: CalendarWindow, text: String?, limit: Int, includeDetails: Boolean): CalendarReadResult {
            asked = window
            this.text = text
            this.limit = limit
            details = includeDetails
            return answer()
        }
    }

    private fun call(args: String = "{}") = Part.ToolCall("c", "calendar_read", args)
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

    private fun todayEvent(): CalendarInstance {
        val day = LocalDate.now(zone)
        val begin = day.atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val end = day.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        return CalendarInstance(1L, 2L, begin, end, false, "周会", "三楼", "带上季度报表", "工作")
    }

    @Test fun defaultsToTodayWithTheDefaultLimit() = runTest {
        val port = FakePort { CalendarReadResult.Ok(emptyList(), false) }
        val r = toolDispatcher(FakeScreen(), calendar = port).execute(call()).content
        assertEquals("true", r.s("ok"))
        val today = CalendarAgenda.today(zone)
        // 给提供方的窗口前后各扩一天,拿到后由 CalendarAgenda 严格裁剪
        assertTrue(port.asked!!.fromMs < today.fromMs)
        assertTrue(port.asked!!.toMs > today.toMs)
        assertEquals(CalendarAgenda.DEFAULT_LIMIT, port.limit)
        assertNull(port.text)
        assertFalse(port.details!!)
        assertEquals("0", r.s("count"))
    }

    @Test fun argumentsReachThePort() = runTest {
        val port = FakePort { CalendarReadResult.Ok(emptyList(), false) }
        toolDispatcher(FakeScreen(), calendar = port)
            .execute(call("""{"query":"周会","limit":5,"include_details":true}"""))
        assertEquals("周会", port.text)
        assertEquals(5, port.limit)
        assertTrue(port.details!!)
    }

    @Test fun argumentBoundsAreEnforcedBeforeThePortIsCalled() = runTest {
        val port = FakePort { error("port must not be called") }
        val d = toolDispatcher(FakeScreen(), calendar = port)
        val longQuery = "x".repeat(CalendarAgenda.QUERY_MAX + 1)
        for (args in listOf(
            """{"limit":0}""", """{"limit":${CalendarAgenda.MAX_LIMIT + 1}}""", """{"limit":1.5}""",
            """{"query":"$longQuery"}""",
            """{"from":"tomorrow"}""",
            """{"from":"2026-12-01","to":"2027-02-01"}""",
            """{"from":"2026-12-22T10:00","to":"2026-12-22T09:00"}""",
        )) {
            val r = d.execute(call(args)).content
            assertEquals(args, "false", r.s("ok"))
            assertEquals(args, "invalid_arguments", r.s("error"))
        }
        assertNull(port.asked)
    }

    @Test fun resultJsonHasTheAgreedFields() = runTest {
        val port = FakePort { CalendarReadResult.Ok(listOf(todayEvent()), false) }
        val plain = toolDispatcher(FakeScreen(), calendar = port).execute(call()).content
        assertEquals("true", plain.s("ok"))
        assertEquals(zone.id, plain.s("timezone"))
        assertEquals("1", plain.s("count"))
        assertEquals("false", plain.s("truncated"))
        val e = plain["events"]!!.jsonArray.single().jsonObject
        assertEquals("周会", e["title"]!!.jsonPrimitive.content)
        assertEquals("false", e["all_day"]!!.jsonPrimitive.content)
        // 计时事件:带偏移的 ISO-8601
        assertTrue(e["start"]!!.jsonPrimitive.content, Regex("""^\d{4}-\d{2}-\d{2}T09:00:00[+-]\d{2}:\d{2}$""").matches(e["start"]!!.jsonPrimitive.content))
        assertTrue(e["end"]!!.jsonPrimitive.content, Regex("""^\d{4}-\d{2}-\d{2}T10:00:00[+-]\d{2}:\d{2}$""").matches(e["end"]!!.jsonPrimitive.content))
        // 默认不带地点与描述,也不暴露原始 id
        assertNull(e["location"])
        assertNull(e["description"])
        assertNull(e["eventId"])
        assertNull(e["calendarId"])

        val detailed = toolDispatcher(FakeScreen(), calendar = port).execute(call("""{"include_details":true}""")).content
        val d = detailed["events"]!!.jsonArray.single().jsonObject
        assertEquals("三楼", d["location"]!!.jsonPrimitive.content)
        assertEquals("带上季度报表", d["description"]!!.jsonPrimitive.content)
    }

    @Test fun permissionMissingIsReportedAndNothingIsInvented() = runTest {
        val port = FakePort { CalendarReadResult.PermissionMissing }
        val r = toolDispatcher(FakeScreen(), calendar = port).execute(call()).content
        assertEquals("false", r.s("ok"))
        assertEquals("permission_missing", r.s("error"))
        assertNull(r["events"])
        assertNull(r["count"])
    }

    @Test fun unavailableIsReportedWithTheReason() = runTest {
        val port = FakePort { CalendarReadResult.Unavailable("no calendar provider") }
        val r = toolDispatcher(FakeScreen(), calendar = port).execute(call()).content
        assertEquals("false", r.s("ok"))
        assertEquals("calendar_unavailable", r.s("error"))
        assertTrue(r.s("message"), r.s("message").contains("no calendar provider"))
        assertNull(r["events"])
    }

    @Test fun withoutAPortTheToolSaysUnavailable() = runTest {
        val d = toolDispatcher(FakeScreen())
        assertTrue(d.offeredNow().any { it.name == "calendar_read" })
        val r = d.execute(call()).content
        assertEquals("false", r.s("ok"))
        assertEquals("calendar_unavailable", r.s("error"))
        assertNull(r["events"])
    }

    @Test fun portFailuresBecomeErrorsInsteadOfCrashing() = runTest {
        val denied = toolDispatcher(FakeScreen(), calendar = FakePort { throw SecurityException("denied") })
            .execute(call()).content
        assertEquals("permission_missing", denied.s("error"))
        val broken = toolDispatcher(FakeScreen(), calendar = FakePort { throw IllegalStateException("boom") })
            .execute(call()).content
        assertEquals("calendar_unavailable", broken.s("error"))
        assertNull(broken["events"])
    }

    @Test fun emptyCalendarIsAnEmptyListNotAnError() = runTest {
        val port = FakePort { CalendarReadResult.Ok(emptyList(), false) }
        val r = toolDispatcher(FakeScreen(), calendar = port).execute(call()).content
        assertEquals("true", r.s("ok"))
        assertEquals("0", r.s("count"))
        assertEquals(0, r["events"]!!.jsonArray.size)
    }

    @Test fun providerSideTruncationIsCarriedOver() = runTest {
        val port = FakePort { CalendarReadResult.Ok(listOf(todayEvent()), true) }
        val r = toolDispatcher(FakeScreen(), calendar = port).execute(call()).content
        assertEquals("true", r.s("truncated"))
        assertEquals("1", r.s("count"))
    }
}
