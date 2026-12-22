package com.wangzan101.mika.task.reminder

import android.content.Context
import java.time.Instant
import java.util.Locale

/**
 * 「Scheduled reminders」诊断段的内容。只输出状态、时间、数量、结果码和厂商族:
 * **不**输出提醒正文、日历内容、消息、账号或通知原文。
 *
 * [lines] 返回的是段内的 `key: value` 行(不含段标题、不带缩进),由 Diagnostics 组装时放在
 * `section("Scheduled reminders")` 下面。
 */
object ReminderDiagnostics {
    private const val NONE = "none"

    fun lines(context: Context): List<String> {
        val app = context.applicationContext ?: context
        val readiness = ReminderReadiness.read(app)
        val state = ReminderState.read(app)
        return buildList {
            add("overall: ${readiness.overall.name.lowercase(Locale.ROOT)}")
            add("exact alarm: ${exactAlarm(readiness.exactAlarm)}")
            add("notifications allowed: ${if (readiness.notificationPermission) "yes" else "no"}")
            add("reminder channel: ${channel(readiness.channel)}")
            add("battery: ${battery(readiness.battery)}")
            add("DND: ${if (readiness.dndActive) "on" else "off"}")
            add("pending triggers: ${readiness.pendingTriggers}, next: ${time(readiness.nextTriggerAtMs)}")
            add("pending snoozes: ${readiness.pendingSnoozes}, next: ${time(readiness.nextSnoozeAtMs)}")
            add("last armed: ${time(readiness.lastArmedAtMs)}")
            add("last alarm fired: ${time(readiness.lastAlarmFiredAtMs)}, delay: ${delay(readiness.lastAlarmDelayMs)}")
            add("last reminder posted: ${time(readiness.lastReminderPostedAtMs)}")
            add("last test requested: ${time(state.lastTestRequestedAtMs)}")
            add("last test alarm fired: ${time(state.lastTestAlarmAtMs)}")
            add("last test notified: ${time(state.lastTestNotifiedAtMs)}")
            // 结果码是短的固定码;截一下,防止调用方意外写进长文本。
            add("last test result: ${state.lastTestResult?.take(40) ?: NONE}")
            add("last boot rearm: ${time(readiness.lastBootRearmAtMs)}")
            add("OEM family: ${readiness.oemFamily.name}")
        }
    }

    private fun time(atMs: Long?): String =
        atMs?.let { Instant.ofEpochMilli(it).toString() } ?: NONE

    private fun delay(ms: Long?): String = ms?.let { "$it ms" } ?: NONE

    private fun exactAlarm(state: ExactAlarmState): String = when (state) {
        ExactAlarmState.NotRequired -> "not required"
        ExactAlarmState.Granted -> "granted"
        ExactAlarmState.Denied -> "denied"
    }

    private fun channel(state: ReminderChannelState): String = when (state) {
        ReminderChannelState.Missing -> "missing"
        ReminderChannelState.Off -> "off"
        ReminderChannelState.Silent -> "silent"
        ReminderChannelState.High -> "high"
        ReminderChannelState.GroupBlocked -> "group blocked"
    }

    private fun battery(state: BatteryState): String = when (state) {
        BatteryState.Unrestricted -> "unrestricted"
        BatteryState.Optimized -> "optimized"
        BatteryState.Restricted -> "restricted"
        BatteryState.Unknown -> "unknown"
    }
}
