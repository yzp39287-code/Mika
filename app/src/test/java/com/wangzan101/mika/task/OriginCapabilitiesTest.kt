package com.wangzan101.mika.task

import com.wangzan101.mika.core.run.Attendance
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.run.RunProvenance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OriginCapabilitiesTest {

    private val personal = listOf<(OriginCapabilities) -> Boolean>(
        { it.deviceImports }, { it.childAgents }, { it.calendar },
    )

    @Test fun ownerTasksGetThePhoneCapabilitiesGroupChatsDoNot() {
        val owner = listOf(RunProvenance(RunOrigin.Ui), RunProvenance(RunOrigin.Channel, Attendance.Reachable),
            RunProvenance(RunOrigin.Trigger, Attendance.Unattended))
        val others = listOf(RunProvenance(RunOrigin.Channel, Attendance.Reachable, groupChat = true),
            RunProvenance(RunOrigin.Trigger, Attendance.Unattended, groupChat = true), RunProvenance(RunOrigin.Child, Attendance.Unattended))
        owner.forEach { run -> personal.forEach { assertTrue("$run", it(OriginCapabilities.of(run))) } }
        others.forEach { run -> listOf<(OriginCapabilities) -> Boolean>({ it.deviceImports }, { it.calendar })
            .forEach { assertFalse("$run", it(OriginCapabilities.of(run))) } }
        // 看/操作 Mika 自己的界面只给手机上的任务
        RunOrigin.entries.forEach { assertEquals("$it", it == RunOrigin.Ui, OriginCapabilities.of(RunProvenance(it)).selfPort) }
    }

    /** 只读日历只给机主自己的任务:电脑(MCP)交来的、群聊、子任务一律不给。 */
    @Test fun onlyOwnerTasksMayReadTheCalendar() {
        assertTrue(OriginCapabilities.of(RunProvenance(RunOrigin.Ui)).calendar)
        assertTrue(OriginCapabilities.of(RunProvenance(RunOrigin.Channel, Attendance.Reachable)).calendar)
        assertTrue(OriginCapabilities.of(RunProvenance(RunOrigin.Trigger, Attendance.Unattended)).calendar)
        assertFalse(OriginCapabilities.of(RunProvenance(RunOrigin.Mcp)).calendar)
        assertFalse(OriginCapabilities.of(RunProvenance(RunOrigin.Channel, groupChat = true)).calendar)
        assertFalse(OriginCapabilities.of(RunProvenance(RunOrigin.Child)).calendar)
    }

    /** 建/管定时只给机主自己的非定时来源任务;子代理与定时任务本身不给;非机主来源(含 MCP)一律没有额外能力。 */
    @Test fun scheduleAndChildAgentsFollowOwnerTaskRules() {
        assertTrue(OriginCapabilities.of(RunProvenance(RunOrigin.Channel)).schedule)
        assertTrue(OriginCapabilities.of(RunProvenance(RunOrigin.Channel)).scheduleAdmin)
        assertFalse(OriginCapabilities.of(RunProvenance(RunOrigin.Channel, groupChat = true)).schedule)
        assertFalse(OriginCapabilities.of(RunProvenance(RunOrigin.Trigger)).schedule)
        assertFalse(OriginCapabilities.of(RunProvenance(RunOrigin.Trigger)).scheduleAdmin)
        assertFalse(OriginCapabilities.of(RunProvenance(RunOrigin.Child)).schedule)
        assertTrue(OriginCapabilities.of(RunProvenance(RunOrigin.Channel)).childAgents)
        assertFalse(OriginCapabilities.of(RunProvenance(RunOrigin.Mcp)).childAgents)
        assertFalse(OriginCapabilities.of(RunProvenance(RunOrigin.Mcp)).selfPort)
    }
}
