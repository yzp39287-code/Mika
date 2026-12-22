package com.wangzan101.mika.settings

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.cap.phone.PhoneServices
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.core.device.shell.PermissionCommands
import com.wangzan101.mika.settings.AccessibilityState
import com.wangzan101.mika.settings.Prerequisites
import com.wangzan101.mika.settings.SystemStatus
import com.wangzan101.mika.settings.ui.SettingsFocusKey
import com.wangzan101.mika.task.TriggerRuntime

/**
 * 设置 › 权限 一页列的系统权限:Mika 一直要开着的那一类(用到时才问的麦克风、相机、相册、位置、安装更新不在这里)。
 * 功能页不再各放一行权限,缺了只出一句提示,点了跳到这一页对应那一行([focusKey])。
 */
enum class SystemPermission(val focusKey: String) {
    Accessibility(SettingsFocusKey.ACCESSIBILITY),
    Notifications(SettingsFocusKey.PERM_NOTIFICATIONS),
    Battery(SettingsFocusKey.SCREEN_OFF_BATTERY),
    ExactAlarm(SettingsFocusKey.SCREEN_OFF_ALARM),
    NotificationAccess(SettingsFocusKey.PERM_NOTIFICATION_ACCESS),
    Phone(SettingsFocusKey.PERM_PHONE),
    Contacts(SettingsFocusKey.PERM_CONTACTS),
    /** 只读日历:只在用户打开「今天」卡片、问日程时才用;没授过就不算缺,授权只能由用户点出来。 */
    Calendar(SettingsFocusKey.PERM_CALENDAR);

    /** Mika 干活一直要用的;其余是某个功能打开时才要。 */
    val always: Boolean get() = this in listOf(Accessibility, Notifications, Battery, ExactAlarm)
}

/** 开着、部分开着(电池「已优化」:能干活,只是可能被系统延后)、没开。 */
enum class PermissionLevel { On, Partly, Off }

/**
 * 一行的状态:[used] 为 false 时是功能没开、用不到,不算缺。
 * [lowered] 只用于通知:开着,但「需要你处理」「任务结果」有几类被调成不弹出,也算要处理。
 */
data class PermissionRow(val permission: SystemPermission, val level: PermissionLevel, val used: Boolean, val lowered: Int = 0) {
    val missing: Boolean get() = used && (level == PermissionLevel.Off || lowered > 0)
}

object SystemPermissions {
    val PHONE = listOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.CALL_PHONE)
    val CONTACTS = listOf(Manifest.permission.READ_CONTACTS)
    /** 只读:没有写日历的权限,也不经内置助手授予,只在用户点「允许读取日历」时由系统问。 */
    val CALENDAR = listOf(Manifest.permission.READ_CALENDAR)

    fun read(context: Context, status: SystemStatus): List<PermissionRow> {
        val app = context.applicationContext as MikaApp
        val callsOn = app.calls.settings.state.value.enabled
        val modern = status.sdkInt >= Prerequisites.MIN_SDK
        return SystemPermission.entries.map { p ->
            val level = when (p) {
                SystemPermission.Accessibility -> on(status.accessibility == AccessibilityState.On)
                SystemPermission.Notifications -> on(notificationsOn(context))
                SystemPermission.Battery -> battery(context)
                SystemPermission.ExactAlarm -> on(TriggerRuntime.canScheduleExactly(context))
                SystemPermission.NotificationAccess -> on(app.proactive.authorized())
                SystemPermission.Phone -> on(granted(context, PHONE))
                SystemPermission.Contacts -> on(granted(context, CONTACTS))
                SystemPermission.Calendar -> on(granted(context, CALENDAR))
            }
            val used = when (p) {
                SystemPermission.Accessibility -> modern
                SystemPermission.NotificationAccess -> app.proactive.enabled.value
                SystemPermission.Phone, SystemPermission.Contacts -> callsOn
                // 日历只有用户授过才算「在用」:没授过不提示缺,授权入口在「今天」卡片和这一行里
                SystemPermission.Calendar -> level == PermissionLevel.On
                else -> true
            }
            val lowered = if (p == SystemPermission.Notifications && level == PermissionLevel.On) {
                // 提醒频道被关掉/调低也要算进来:固定提醒走它,不弹出时用户会以为提醒没生效
                listOf(status.attentionLowered, status.resultLowered, reminderChannelBlockedOrSilent(context)).count { it }
            } else 0
            PermissionRow(p, level, used, lowered)
        }
    }

    fun missing(context: Context, status: SystemStatus): List<SystemPermission> =
        read(context, status).filter { it.missing }.map { it.permission }

    /**
     * 提醒频道(task_reminder)有没有被关掉/调低到不弹出/所在分组被屏蔽。
     * 频道还没建不算(首次发提醒时会按高优先级建);读不到系统服务时按没问题算,不误报。
     */
    fun reminderChannelBlockedOrSilent(context: Context): Boolean = runCatching {
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = manager.getNotificationChannel(reminderChannelId()) ?: return false
        val groupBlocked = channel.group?.let { manager.getNotificationChannelGroup(it)?.isBlocked } == true
        reminderChannelNeedsAttention(channel.importance, groupBlocked)
    }.getOrDefault(false)

    /** 纯判定:频道存在且重要程度低于「弹出」(含被关)或所在分组被屏蔽。 */
    internal fun reminderChannelNeedsAttention(importance: Int?, groupBlocked: Boolean): Boolean =
        importance != null && (importance < NotificationManager.IMPORTANCE_HIGH || groupBlocked)

    private fun reminderChannelId(): String = com.wangzan101.mika.task.reminder.ReminderNotifier.CHANNEL_REMINDER

    fun notificationsOn(context: Context): Boolean = runCatching {
        val granted = Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        granted && context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() != false
    }.getOrDefault(true)

    /** 受限(后台被拦)算没开;优化着能干活,算部分开着;读不到当开着,不误报。 */
    fun battery(context: Context): PermissionLevel = runCatching {
        val activity = context.getSystemService(ActivityManager::class.java)
        val power = context.getSystemService(PowerManager::class.java)
        when {
            activity?.isBackgroundRestricted == true -> PermissionLevel.Off
            power?.isIgnoringBatteryOptimizations(context.packageName) == false -> PermissionLevel.Partly
            else -> PermissionLevel.On
        }
    }.getOrDefault(PermissionLevel.On)

    fun granted(context: Context, permissions: List<String>): Boolean =
        permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun on(b: Boolean) = if (b) PermissionLevel.On else PermissionLevel.Off

    /**
     * 内置助手连着时,由它以 shell 身份替 Mika 开:通知(pm grant)、电池(后台不受限、白名单)、精确闹钟(appops)、电话、通讯录。
     * 无障碍、通知使用权各有自己的路子(设置首页的修复、读取通知的授权),不在这里。
     * 日历不经助手授:只读权限只能由用户点「允许读取日历」时由系统问(见 [PermissionsScreen] 与「今天」卡片)。
     * 助手不在或命令没成返回 false,调用方退回系统的设置页或请求框。
     */
    suspend fun grantViaHelper(context: Context, p: SystemPermission): Boolean {
        val services = PhoneServices.of(context)
        if (services.shellControl.status.value != BuiltinShellStatus.Running) return false
        val pkg = context.packageName
        val user = Process.myUid() / 100_000
        val commands = when (p) {
            SystemPermission.Notifications ->
                if (Build.VERSION.SDK_INT >= 33) listOf("pm grant --user $user $pkg ${Manifest.permission.POST_NOTIFICATIONS}") else return false
            SystemPermission.Battery -> listOf("appops set --user $user $pkg RUN_ANY_IN_BACKGROUND allow", PermissionCommands.whitelistAdd(pkg))
            SystemPermission.ExactAlarm ->
                if (Build.VERSION.SDK_INT >= 31) listOf("appops set --user $user $pkg SCHEDULE_EXACT_ALARM allow") else return false
            SystemPermission.Phone -> PHONE.map { "pm grant --user $user $pkg $it" }
            SystemPermission.Contacts -> CONTACTS.map { "pm grant --user $user $pkg $it" }
            SystemPermission.Accessibility, SystemPermission.NotificationAccess, SystemPermission.Calendar -> return false
        }
        return runCatching {
            commands.all { cmd ->
                PermissionCommands.exitCode(services.shellManager.commandRunner.exec(PermissionCommands.checked(cmd))) == 0
            }
        }.getOrDefault(false)
    }
}
