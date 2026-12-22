package com.wangzan101.mika.task.reminder

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import com.wangzan101.mika.core.device.VendorFamily
import com.wangzan101.mika.core.trigger.slotTaken
import com.wangzan101.mika.device.DeviceProfiles
import com.wangzan101.mika.settings.SystemPermissions
import com.wangzan101.mika.task.OccurrenceState
import com.wangzan101.mika.task.ReminderOccurrences
import com.wangzan101.mika.task.TriggerRuntime

/** 提醒这条链路整体能不能用。 */
enum class ReadinessLevel { Ready, Degraded, Blocked, Unknown }

/** 精确闹钟:安卓 12 以下不需要;12+ 以 `canScheduleExactAlarms()` 为唯一真源。 */
enum class ExactAlarmState { NotRequired, Granted, Denied }

/** 提醒专用频道的状态。判定优先级:Missing > GroupBlocked > Off > Silent > High。 */
enum class ReminderChannelState { Missing, Off, Silent, High, GroupBlocked }

enum class BatteryState { Unrestricted, Optimized, Restricted, Unknown }

/**
 * `ReminderReadiness.compute` 的纯输入(便于 JVM 单测);[read] 从系统与账本拼出它。
 * [unreadable] 为真表示系统状态读不出来,整体记 Unknown。
 */
data class ReminderReadinessInput(
    val exactAlarm: ExactAlarmState = ExactAlarmState.NotRequired,
    val notificationPermission: Boolean = true,
    val channel: ReminderChannelState = ReminderChannelState.Missing,
    val dndActive: Boolean = false,
    val battery: BatteryState = BatteryState.Unrestricted,
    val pendingTriggers: Int = 0,
    val nextTriggerAtMs: Long? = null,
    val pendingSnoozes: Int = 0,
    val nextSnoozeAtMs: Long? = null,
    val lastArmedAtMs: Long? = null,
    val lastAlarmFiredAtMs: Long? = null,
    val lastAlarmDelayMs: Long? = null,
    val lastReminderPostedAtMs: Long? = null,
    val lastTestResult: String? = null,
    val lastBootRearmAtMs: Long? = null,
    val oemFamily: VendorFamily = VendorFamily.Generic,
    val unreadable: Boolean = false,
)

/**
 * 提醒就绪度快照:权限、频道、勿扰、电池、待触发数量与最近调度记录。只含状态/时间/数量,不含任何提醒或日历正文。
 *
 * overall 规则(测试见 ReminderReadinessTest):
 * - [ReminderReadinessInput.unreadable] → Unknown;
 * - 通知总开关关、提醒频道被关(Off)或被通知组屏蔽(GroupBlocked) → Blocked;
 * - 无精确闹钟、频道被调低(Silent)、电池后台受限(Restricted)、勿扰开着 → Degraded;
 * - 其余 → Ready(频道还没建(Missing)不算缺口:首次发通知会建立;电池「已优化」不算受限)。
 */
data class ReminderReadiness(
    val exactAlarm: ExactAlarmState,
    val notificationPermission: Boolean,
    val channel: ReminderChannelState,
    val dndActive: Boolean,
    val battery: BatteryState,
    val pendingTriggers: Int,
    val nextTriggerAtMs: Long?,
    val pendingSnoozes: Int,
    val nextSnoozeAtMs: Long?,
    val lastArmedAtMs: Long?,
    val lastAlarmFiredAtMs: Long?,
    val lastAlarmDelayMs: Long?,
    val lastReminderPostedAtMs: Long?,
    val lastTestResult: String?,
    val lastBootRearmAtMs: Long?,
    val oemFamily: VendorFamily,
    val overall: ReadinessLevel,
) {
    companion object {
        /** 纯判定:不碰系统、不读账本、不写日志。 */
        fun compute(input: ReminderReadinessInput): ReminderReadiness {
            val overall = when {
                input.unreadable -> ReadinessLevel.Unknown
                !input.notificationPermission -> ReadinessLevel.Blocked
                input.channel == ReminderChannelState.Off || input.channel == ReminderChannelState.GroupBlocked ->
                    ReadinessLevel.Blocked
                input.exactAlarm == ExactAlarmState.Denied ||
                    input.channel == ReminderChannelState.Silent ||
                    input.battery == BatteryState.Restricted ||
                    input.dndActive -> ReadinessLevel.Degraded
                else -> ReadinessLevel.Ready
            }
            return ReminderReadiness(
                exactAlarm = input.exactAlarm,
                notificationPermission = input.notificationPermission,
                channel = input.channel,
                dndActive = input.dndActive,
                battery = input.battery,
                pendingTriggers = input.pendingTriggers,
                nextTriggerAtMs = input.nextTriggerAtMs,
                pendingSnoozes = input.pendingSnoozes,
                nextSnoozeAtMs = input.nextSnoozeAtMs,
                lastArmedAtMs = input.lastArmedAtMs,
                lastAlarmFiredAtMs = input.lastAlarmFiredAtMs,
                lastAlarmDelayMs = input.lastAlarmDelayMs,
                lastReminderPostedAtMs = input.lastReminderPostedAtMs,
                lastTestResult = input.lastTestResult,
                lastBootRearmAtMs = input.lastBootRearmAtMs,
                oemFamily = input.oemFamily,
                overall = overall,
            )
        }

        /**
         * 只读采集:不弹权限框、不改系统设置、不创建频道、不读日历/提醒正文;也不启动任何服务。
         * 某个系统状态读不出来时整体记 Unknown(不误报 Ready)。
         */
        fun read(context: Context, nowMs: Long = System.currentTimeMillis()): ReminderReadiness {
            val app = context.applicationContext ?: context
            var unreadable = false

            val manager = runCatching { app.getSystemService(NotificationManager::class.java) }.getOrNull()
            val exactAlarm = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                ExactAlarmState.NotRequired
            } else {
                runCatching { TriggerRuntime.canScheduleExactly(app) }.getOrElse {
                    unreadable = true
                    false
                }.let { if (it) ExactAlarmState.Granted else ExactAlarmState.Denied }
            }
            val notifications = if (manager == null) {
                unreadable = true
                false
            } else {
                runCatching { SystemPermissions.notificationsOn(app) }.getOrDefault(true)
            }
            val channel = if (manager == null) {
                ReminderChannelState.Missing
            } else {
                runCatching { channelState(manager) }.getOrElse {
                    unreadable = true
                    ReminderChannelState.Missing
                }
            }
            val dndActive = if (manager == null) {
                false
            } else {
                runCatching {
                    val filter = manager.currentInterruptionFilter
                    filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
                        filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
                }.getOrElse {
                    unreadable = true
                    false
                }
            }
            val battery = batteryState(app)

            val snapshot = runCatching { TriggerRuntime.snapshot(app) }.getOrNull()
            val pendingTriggers = if (snapshot == null) {
                emptyList()
            } else {
                snapshot.triggers.filter { it.enabled && !it.slotTaken(snapshot.windows) }
            }
            val occurrences = runCatching { ReminderOccurrences.default(app).all() }.getOrElse {
                unreadable = true
                emptyList()
            }
            val snoozes = occurrences.filter { it.state == OccurrenceState.Snoozed && it.snoozeUntilMs != null }
            val state = ReminderState.read(app)
            val family = runCatching { DeviceProfiles.family }.getOrDefault(VendorFamily.Generic)

            return compute(
                ReminderReadinessInput(
                    exactAlarm = exactAlarm,
                    notificationPermission = notifications,
                    channel = channel,
                    dndActive = dndActive,
                    battery = battery,
                    pendingTriggers = pendingTriggers.size,
                    nextTriggerAtMs = pendingTriggers.minOfOrNull { maxOf(it.nextAtMs, nowMs) },
                    pendingSnoozes = snoozes.size,
                    nextSnoozeAtMs = snoozes.mapNotNull { it.snoozeUntilMs }.minOrNull(),
                    lastArmedAtMs = state.lastArmedAtMs,
                    lastAlarmFiredAtMs = state.lastAlarmFiredAtMs,
                    lastAlarmDelayMs = state.lastAlarmDelayMs,
                    lastReminderPostedAtMs = state.lastReminderPostedAtMs,
                    lastTestResult = state.lastTestResult,
                    lastBootRearmAtMs = state.lastBootRearmAtMs,
                    oemFamily = family,
                    unreadable = unreadable,
                ),
            )
        }

        private fun channelState(manager: NotificationManager): ReminderChannelState {
            val channel = manager.getNotificationChannel(ReminderNotifier.CHANNEL_REMINDER)
                ?: return ReminderChannelState.Missing
            if (channel.group?.let { manager.getNotificationChannelGroup(it)?.isBlocked } == true) {
                return ReminderChannelState.GroupBlocked
            }
            return when {
                channel.importance == NotificationManager.IMPORTANCE_NONE -> ReminderChannelState.Off
                channel.importance < NotificationManager.IMPORTANCE_HIGH -> ReminderChannelState.Silent
                else -> ReminderChannelState.High
            }
        }

        /** 后台受限优先;否则看是否在电池优化白名单里;读不到记 Unknown。 */
        private fun batteryState(context: Context): BatteryState {
            val activity = runCatching { context.getSystemService(ActivityManager::class.java) }.getOrNull()
            if (runCatching { activity?.isBackgroundRestricted == true }.getOrDefault(false)) {
                return BatteryState.Restricted
            }
            val power = runCatching { context.getSystemService(PowerManager::class.java) }.getOrNull()
            return when (runCatching { power?.isIgnoringBatteryOptimizations(context.packageName) }.getOrNull()) {
                true -> BatteryState.Unrestricted
                false -> BatteryState.Optimized
                null -> BatteryState.Unknown
            }
        }
    }
}
