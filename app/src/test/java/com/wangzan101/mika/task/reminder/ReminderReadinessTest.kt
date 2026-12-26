package com.wangzan101.mika.task.reminder

import com.wangzan101.mika.core.device.VendorFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 提醒就绪度判定(纯函数 [ReminderReadiness.compute])。覆盖 Blocked / Degraded / Ready / Unknown 的优先级和各字段透传;
 * 以及 OEM 指引的步骤规划(纯函数 [ReminderOemGuidance.plan])。不需要安卓运行时。
 */
class ReminderReadinessTest {
    private fun input(
        exactAlarm: ExactAlarmState = ExactAlarmState.Granted,
        notificationPermission: Boolean = true,
        channel: ReminderChannelState = ReminderChannelState.High,
        dndActive: Boolean = false,
        battery: BatteryState = BatteryState.Unrestricted,
        unreadable: Boolean = false,
    ) = ReminderReadinessInput(
        exactAlarm = exactAlarm,
        notificationPermission = notificationPermission,
        channel = channel,
        dndActive = dndActive,
        battery = battery,
        unreadable = unreadable,
    )

    private fun overall(i: ReminderReadinessInput) = ReminderReadiness.compute(i).overall

    @Test fun everythingOnIsReady() {
        assertEquals(ReadinessLevel.Ready, overall(input()))
        // 安卓 12 以下不需要精确闹钟权限,也是 Ready。
        assertEquals(ReadinessLevel.Ready, overall(input(exactAlarm = ExactAlarmState.NotRequired)))
    }

    @Test fun notificationPermissionOffIsBlocked() {
        assertEquals(ReadinessLevel.Blocked, overall(input(notificationPermission = false)))
        // 权限关着时,频道还没建/已被调低都不改变 Blocked 的结论。
        assertEquals(
            ReadinessLevel.Blocked,
            overall(input(notificationPermission = false, channel = ReminderChannelState.Missing, dndActive = true)),
        )
    }

    @Test fun channelOffOrBlockedByGroupIsBlocked() {
        assertEquals(ReadinessLevel.Blocked, overall(input(channel = ReminderChannelState.Off)))
        assertEquals(ReadinessLevel.Blocked, overall(input(channel = ReminderChannelState.GroupBlocked)))
    }

    @Test fun blockedWinsOverDegradedSignals() {
        val blocked = input(
            exactAlarm = ExactAlarmState.Denied, channel = ReminderChannelState.Silent,
            dndActive = true, battery = BatteryState.Restricted,
        )
        assertEquals(ReadinessLevel.Degraded, overall(blocked))
        assertEquals(ReadinessLevel.Blocked, overall(blocked.copy(channel = ReminderChannelState.Off)))
        assertEquals(ReadinessLevel.Blocked, overall(blocked.copy(channel = ReminderChannelState.GroupBlocked)))
        assertEquals(ReadinessLevel.Blocked, overall(blocked.copy(notificationPermission = false)))
    }

    @Test fun channelMissingIsNotAGapBecausePostingCreatesIt() {
        // 首次使用还没建频道:发通知时会 ensureChannel,不算被关,也不要求用户去改设置。
        assertEquals(ReadinessLevel.Ready, overall(input(channel = ReminderChannelState.Missing)))
    }

    @Test fun deniedExactAlarmDegrades() {
        assertEquals(ReadinessLevel.Degraded, overall(input(exactAlarm = ExactAlarmState.Denied)))
    }

    @Test fun loweredChannelDegrades() {
        assertEquals(ReadinessLevel.Degraded, overall(input(channel = ReminderChannelState.Silent)))
    }

    @Test fun restrictedBatteryDegradesButOptimizedDoesNot() {
        assertEquals(ReadinessLevel.Degraded, overall(input(battery = BatteryState.Restricted)))
        assertEquals(ReadinessLevel.Ready, overall(input(battery = BatteryState.Optimized)))
        assertEquals(ReadinessLevel.Ready, overall(input(battery = BatteryState.Unknown)))
    }

    @Test fun doNotDisturbDegrades() {
        assertEquals(ReadinessLevel.Degraded, overall(input(dndActive = true)))
    }

    @Test fun unreadableSystemStateIsUnknownEvenWhenOtherSignalsLookBad() {
        assertEquals(ReadinessLevel.Unknown, overall(input(unreadable = true)))
        assertEquals(ReadinessLevel.Unknown, overall(input(unreadable = true, notificationPermission = false)))
        assertEquals(ReadinessLevel.Unknown, overall(input(unreadable = true, channel = ReminderChannelState.Off)))
    }

    @Test fun computeCarriesEveryFieldThrough() {
        val source = ReminderReadinessInput(
            exactAlarm = ExactAlarmState.NotRequired,
            notificationPermission = true,
            channel = ReminderChannelState.High,
            dndActive = false,
            battery = BatteryState.Unrestricted,
            pendingTriggers = 3,
            nextTriggerAtMs = 1_700_000_000_000,
            pendingSnoozes = 1,
            nextSnoozeAtMs = 1_700_000_900_000,
            lastArmedAtMs = 1_699_999_000_000,
            lastAlarmFiredAtMs = 1_699_999_100_000,
            lastAlarmDelayMs = 250,
            lastReminderPostedAtMs = 1_699_999_100_100,
            lastTestResult = ReminderState.TEST_RESULT_NOTIFIED,
            lastBootRearmAtMs = 1_699_998_000_000,
            oemFamily = VendorFamily.Oplus,
        )
        val readiness = ReminderReadiness.compute(source)
        assertEquals(ExactAlarmState.NotRequired, readiness.exactAlarm)
        assertEquals(true, readiness.notificationPermission)
        assertEquals(ReminderChannelState.High, readiness.channel)
        assertEquals(false, readiness.dndActive)
        assertEquals(BatteryState.Unrestricted, readiness.battery)
        assertEquals(3, readiness.pendingTriggers)
        assertEquals(1_700_000_000_000L, readiness.nextTriggerAtMs)
        assertEquals(1, readiness.pendingSnoozes)
        assertEquals(1_700_000_900_000L, readiness.nextSnoozeAtMs)
        assertEquals(1_699_999_000_000L, readiness.lastArmedAtMs)
        assertEquals(1_699_999_100_000L, readiness.lastAlarmFiredAtMs)
        assertEquals(250L, readiness.lastAlarmDelayMs)
        assertEquals(1_699_999_100_100L, readiness.lastReminderPostedAtMs)
        assertEquals(ReminderState.TEST_RESULT_NOTIFIED, readiness.lastTestResult)
        assertEquals(1_699_998_000_000L, readiness.lastBootRearmAtMs)
        assertEquals(VendorFamily.Oplus, readiness.oemFamily)
        assertEquals(ReadinessLevel.Ready, readiness.overall)
    }

    @Test fun combinedDegradationsStayDegradedNotBlocked() {
        val degraded = input(
            exactAlarm = ExactAlarmState.Denied, channel = ReminderChannelState.Silent,
            dndActive = true, battery = BatteryState.Restricted,
        )
        val readiness = ReminderReadiness.compute(degraded)
        assertEquals(ReadinessLevel.Degraded, readiness.overall)
        assertTrue(readiness.notificationPermission)
        assertFalse(readiness.overall == ReadinessLevel.Blocked)
    }
}

/** OEM 指引的纯步骤规划:ColorOS/OriginOS 一族多一步手动「自启动/后台耗电管理」,其他走通用四步。 */
class ReminderOemGuidanceTest {
    private val generic = listOf(
        ReminderOemStepKind.AppDetails,
        ReminderOemStepKind.BatteryOptimization,
        ReminderOemStepKind.NotificationChannel,
        ReminderOemStepKind.ExactAlarm,
    )
    private val withAutostart = listOf(
        ReminderOemStepKind.AppDetails,
        ReminderOemStepKind.BatteryOptimization,
        ReminderOemStepKind.Autostart,
        ReminderOemStepKind.NotificationChannel,
        ReminderOemStepKind.ExactAlarm,
    )

    @Test fun colorOsAndOriginOsFamiliesGetTheManualBackgroundStep() {
        assertEquals(withAutostart, ReminderOemGuidance.plan(VendorFamily.Oplus))
        assertEquals(withAutostart, ReminderOemGuidance.plan(VendorFamily.Vivo))
    }

    @Test fun otherAndUnknownFamiliesFallBackToTheCommonSteps() {
        assertEquals(generic, ReminderOemGuidance.plan(VendorFamily.Generic))
        assertEquals(generic, ReminderOemGuidance.plan(VendorFamily.Google))
        assertEquals(generic, ReminderOemGuidance.plan(VendorFamily.Xiaomi))
        assertEquals(generic, ReminderOemGuidance.plan(VendorFamily.Huawei))
        assertEquals(generic, ReminderOemGuidance.plan(VendorFamily.Honor))
        assertEquals(generic, ReminderOemGuidance.plan(VendorFamily.Samsung))
    }
}
