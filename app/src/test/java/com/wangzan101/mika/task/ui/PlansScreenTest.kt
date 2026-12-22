package com.wangzan101.mika.task.ui

import com.wangzan101.mika.core.trigger.PlanRepeat
import com.wangzan101.mika.core.trigger.PlanValidation
import com.wangzan101.mika.core.trigger.PlanValidationException
import com.wangzan101.mika.core.trigger.ReminderContext
import com.wangzan101.mika.core.trigger.ReminderLaunch
import com.wangzan101.mika.core.trigger.editedTrigger
import com.wangzan101.mika.core.trigger.newPlanDraft
import com.wangzan101.mika.core.trigger.toPlanDraft
import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.R
import com.wangzan101.mika.task.reminder.BatteryState
import com.wangzan101.mika.task.reminder.ExactAlarmState
import com.wangzan101.mika.task.reminder.ReadinessLevel
import com.wangzan101.mika.task.reminder.ReminderChannelState
import com.wangzan101.mika.task.reminder.ReminderReadiness
import com.wangzan101.mika.task.reminder.ReminderReadinessInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * 计划页/编辑器的提醒相关纯逻辑:就绪度缺口、提醒选项校验与回填、错误文案。
 * Compose 交互与系统设置跳转在设备/手工验证里覆盖(本机无 JDK/Gradle,未运行)。
 */
class PlansScreenTest {
    @get:Rule val texts = ChineseTexts()

    private val zone = ZoneId.of("Asia/Shanghai")
    private val nowMs = Instant.parse("2026-12-22T02:00:00Z").toEpochMilli() // 当地 10:00

    private fun readiness(
        exact: ExactAlarmState = ExactAlarmState.Granted,
        notifications: Boolean = true,
        channel: ReminderChannelState = ReminderChannelState.High,
        dnd: Boolean = false,
        battery: BatteryState = BatteryState.Unrestricted,
        unreadable: Boolean = false,
    ) = ReminderReadiness.compute(
        ReminderReadinessInput(
            exactAlarm = exact,
            notificationPermission = notifications,
            channel = channel,
            dndActive = dnd,
            battery = battery,
            unreadable = unreadable,
        ),
    )

    @Test fun readyReminderHasNoGaps() {
        val r = readiness()
        assertEquals(ReadinessLevel.Ready, r.overall)
        assertTrue(reminderGaps(r).isEmpty())
        // 频道还没建(Missing)不算缺口:第一次发提醒时才会建;电池「已优化」也不算 Degraded
        assertEquals(ReadinessLevel.Ready, readiness(channel = ReminderChannelState.Missing).overall)
        assertTrue(reminderGaps(readiness(channel = ReminderChannelState.Missing)).isEmpty())
        assertEquals(ReadinessLevel.Ready, readiness(battery = BatteryState.Optimized).overall)
        assertTrue(reminderGaps(readiness(battery = BatteryState.Optimized)).isEmpty())
        // 安卓 12 以下不需要精确闹钟
        assertEquals(ReadinessLevel.Ready, readiness(exact = ExactAlarmState.NotRequired).overall)
    }

    @Test fun gapsListNotificationsChannelExactBatteryDndInOrder() {
        // 通知总开关关 → 挡住
        val blocked = readiness(notifications = false)
        assertEquals(ReadinessLevel.Blocked, blocked.overall)
        assertEquals(listOf(ReminderGap.Notifications), reminderGaps(blocked))
        // 提醒频道被关/分组被屏蔽 → 挡住;被调低 → 降级
        assertEquals(listOf(ReminderGap.ChannelOff), reminderGaps(readiness(channel = ReminderChannelState.Off)))
        assertEquals(listOf(ReminderGap.ChannelOff), reminderGaps(readiness(channel = ReminderChannelState.GroupBlocked)))
        val silent = readiness(channel = ReminderChannelState.Silent)
        assertEquals(ReadinessLevel.Degraded, silent.overall)
        assertEquals(listOf(ReminderGap.ChannelSilent), reminderGaps(silent))
        // 精确闹钟未授、后台受限、勿扰:降级但不挡
        val degraded = readiness(
            exact = ExactAlarmState.Denied, battery = BatteryState.Restricted, dnd = true,
        )
        assertEquals(ReadinessLevel.Degraded, degraded.overall)
        assertEquals(listOf(ReminderGap.ExactAlarm, ReminderGap.Battery, ReminderGap.Dnd), reminderGaps(degraded))
        // 多项同时存在时按固定顺序列出
        assertEquals(
            listOf(ReminderGap.Notifications, ReminderGap.ChannelOff, ReminderGap.ExactAlarm),
            reminderGaps(readiness(notifications = false, channel = ReminderChannelState.Off, exact = ExactAlarmState.Denied)),
        )
        // 读不到状态:未知,不误报就绪
        val unreadable = readiness(unreadable = true)
        assertEquals(ReadinessLevel.Unknown, unreadable.overall)
        assertTrue(reminderGaps(unreadable).isEmpty())
    }

    @Test fun gapTextsAreLocalized() {
        assertEquals("通知未开", reminderGapText(ReminderGap.Notifications))
        assertEquals("提醒频道被关", reminderGapText(ReminderGap.ChannelOff))
        assertEquals("提醒频道被调低", reminderGapText(ReminderGap.ChannelSilent))
        assertEquals("精确闹钟未开", reminderGapText(ReminderGap.ExactAlarm))
        assertEquals("后台受限", reminderGapText(ReminderGap.Battery))
        assertEquals("勿扰已开", reminderGapText(ReminderGap.Dnd))
        // 点了会做什么也写清楚
        assertEquals("允许通知", reminderGapAction(ReminderGap.Notifications))
        assertEquals("提醒频道设置", reminderGapAction(ReminderGap.ChannelOff))
        assertEquals("提醒频道设置", reminderGapAction(ReminderGap.ChannelSilent))
        assertEquals("闹钟和提醒", reminderGapAction(ReminderGap.ExactAlarm))
        assertEquals("电池设置", reminderGapAction(ReminderGap.Battery))
        assertEquals("勿扰设置", reminderGapAction(ReminderGap.Dnd))
    }

    private fun reminderDraft() = newPlanDraft(nowMs, zone).copy(
        content = "喝水",
        reminder = true,
        repeat = PlanRepeat.Once,
        reminderContext = ReminderContext.TodayAgenda,
        reminderLaunch = ReminderLaunch.RunLinkedTask,
        reminderLinkGoal = "把今天的待办整理成清单",
    )

    @Test fun reminderOptionsRoundTripThroughEditedTriggerAndDraft() {
        val plan = editedTrigger(reminderDraft(), original = null, newId = "p1", newThreadId = "th", nowMs = nowMs)
        assertEquals("喝水", plan.reminderText)
        assertEquals(ReminderContext.TodayAgenda, plan.reminderContext)
        assertEquals(ReminderLaunch.RunLinkedTask, plan.reminderLaunch)
        assertEquals("把今天的待办整理成清单", plan.reminderLinkGoal)

        val back = plan.toPlanDraft()
        assertTrue(back.reminder)
        assertEquals("喝水", back.content)
        assertEquals(ReminderContext.TodayAgenda, back.reminderContext)
        assertEquals(ReminderLaunch.RunLinkedTask, back.reminderLaunch)
        assertEquals("把今天的待办整理成清单", back.reminderLinkGoal)
    }

    @Test fun openPlanDropsLinkedGoalAndTaskModeClearsReminderOptions() {
        // 「只打开计划」不保存绑定任务(即使表单里还残留文字)
        val openPlan = editedTrigger(
            reminderDraft().copy(reminderLaunch = ReminderLaunch.OpenPlan),
            original = null, newId = "p2", newThreadId = "th", nowMs = nowMs,
        )
        assertEquals(ReminderLaunch.OpenPlan, openPlan.reminderLaunch)
        assertNull(openPlan.reminderLinkGoal)
        assertEquals("", openPlan.toPlanDraft().reminderLinkGoal)

        // 切回任务计划:提醒专用字段全部清掉,残留的表单值不落盘
        val task = editedTrigger(
            reminderDraft().copy(reminder = false, content = "整理今天的文件"),
            original = null, newId = "p3", newThreadId = "th", nowMs = nowMs,
        )
        assertNull(task.reminderText)
        assertEquals("整理今天的文件", task.goal)
        assertEquals(ReminderContext.None, task.reminderContext)
        assertEquals(ReminderLaunch.OpenPlan, task.reminderLaunch)
        assertNull(task.reminderLinkGoal)
        assertEquals(ReminderContext.None, task.toPlanDraft().reminderContext)
    }

    @Test fun linkedGoalOverFourThousandCharactersIsRejectedWithCopy() {
        val reason = try {
            editedTrigger(
                reminderDraft().copy(reminderLinkGoal = "长".repeat(4_001)),
                original = null, newId = "p4", newThreadId = "th", nowMs = nowMs,
            )
            error("expected PlanValidationException")
        } catch (e: PlanValidationException) {
            e.reason
        }
        assertEquals(PlanValidation.InvalidReminderLink, reason)
        assertEquals(tr(R.string.plans_error_reminder_link), planValidationText(reason))
        assertTrue(planValidationText(reason).isNotBlank())
        // 恰好 4000 字可以保存(trim 后)
        val ok = editedTrigger(
            reminderDraft().copy(reminderLinkGoal = "长".repeat(4_000)),
            original = null, newId = "p5", newThreadId = "th", nowMs = nowMs,
        )
        assertEquals(4_000, ok.reminderLinkGoal?.length)
        assertFalse(ok.reminderLinkGoal.isNullOrBlank())
    }
}
