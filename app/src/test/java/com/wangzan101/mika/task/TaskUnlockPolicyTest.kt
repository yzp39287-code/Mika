package com.wangzan101.mika.task

import com.wangzan101.mika.core.run.RunOrigin
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskUnlockPolicyTest {
    @Test fun scheduledTasksKeepUnlock() {
        val authorized = taskUnlockAuthorization(RunOrigin.Trigger)
        assertTrue(requireNotNull(authorized).invoke())
    }

    @Test fun otherTaskOriginsFollowTheOneUnlockSwitch() {
        for (origin in listOf(RunOrigin.Channel, RunOrigin.Child)) {
            assertNull(taskUnlockAuthorization(origin, unlockEnabled = { true }))
        }
    }

    /** 界面任务和电脑交来的任务都跟着同一个开关走:判定 lambda 每次调用都重查,不缓存开跑那一刻的值。 */
    @Test fun uiAndMcpTasksFollowTheOneUnlockSwitchInRealTime() {
        for (origin in listOf(RunOrigin.Ui, RunOrigin.Mcp)) {
            assertNull(taskUnlockAuthorization(origin, unlockEnabled = { false }))
            var on = true
            var checks = 0
            val authorized = requireNotNull(taskUnlockAuthorization(origin, unlockEnabled = { checks++; on }))
            assertTrue(authorized())
            on = false
            assertFalse(authorized())
            on = true
            assertTrue(authorized())
            // 开跑时读一次,之后每次实际解锁再读一次
            assertTrue(checks >= 3)
        }
    }

    @Test fun childTasksStayUnauthorizedWhateverTheSwitchSays() {
        assertNull(taskUnlockAuthorization(RunOrigin.Child, unlockEnabled = { true }))
    }
}
