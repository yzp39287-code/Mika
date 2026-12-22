package com.wangzan101.mika.task.reminder

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.annotation.StringRes
import com.wangzan101.mika.R
import com.wangzan101.mika.core.device.VendorFamily
import com.wangzan101.mika.device.DeviceProfiles
import com.wangzan101.mika.task.TriggerRuntime

/** 一步手动检查的类型。顺序由 [ReminderOemGuidance.plan] 决定。 */
enum class ReminderOemStepKind { AppDetails, BatteryOptimization, Autostart, NotificationChannel, ExactAlarm }

/**
 * 一步手动指引:标题、说明,和可选的安全跳转(系统标准设置页)。
 * [ReminderOemStepKind.Autostart] 没有公开且稳定的系统入口,`intent` 恒为 null,只给文字步骤。
 */
data class ReminderOemStep(
    val kind: ReminderOemStepKind,
    @StringRes val titleRes: Int,
    @StringRes val bodyRes: Int,
    val intent: Intent?,
)

/**
 * OEM 保活/通知/精确闹钟的手动步骤。按 [DeviceProfiles] 认出的厂商族([VendorFamily])分支,不认品牌字面量:
 * ColorOS(OPPO/OnePlus/realme 一族)与 OriginOS(vivo/iQOO 一族)多一步「自启动 / 后台耗电管理」说明;
 * 其他厂商(含认不出的)回退通用四步:应用详情、电池优化、提醒频道、精确闹钟。
 *
 * 只给系统标准设置页 Intent(应用详情、电池优化列表、通知频道设置、精确闹钟授权页),
 * 不硬编码 OEM 组件、不申请厂商私有权限、不声称「自启动已开启」(这些没有公开 API 可检测)。
 */
object ReminderOemGuidance {
    /** 本机的步骤。 */
    fun steps(context: Context): List<ReminderOemStep> = steps(context, DeviceProfiles.family)

    /** 指定厂商族的步骤(测试/预览时可传具体族)。 */
    fun steps(context: Context, family: VendorFamily): List<ReminderOemStep> {
        val app = context.applicationContext ?: context
        return plan(family).map { kind -> step(app, family, kind) }
    }

    /**
     * 纯函数:要展示哪些步骤、什么顺序。ColorOS/OriginOS 一族在电池优化后加一步手动说明;
     * 未知/其他厂商只给通用四步。
     */
    fun plan(family: VendorFamily): List<ReminderOemStepKind> = buildList {
        add(ReminderOemStepKind.AppDetails)
        add(ReminderOemStepKind.BatteryOptimization)
        if (family == VendorFamily.Oplus || family == VendorFamily.Vivo) add(ReminderOemStepKind.Autostart)
        add(ReminderOemStepKind.NotificationChannel)
        add(ReminderOemStepKind.ExactAlarm)
    }

    private fun step(context: Context, family: VendorFamily, kind: ReminderOemStepKind): ReminderOemStep {
        val (title, body) = when (kind) {
            ReminderOemStepKind.AppDetails ->
                R.string.reminder_oem_app_details_title to R.string.reminder_oem_app_details_body
            ReminderOemStepKind.BatteryOptimization ->
                R.string.reminder_oem_battery_title to R.string.reminder_oem_battery_body
            ReminderOemStepKind.Autostart -> if (family == VendorFamily.Vivo) {
                R.string.reminder_oem_autostart_vivo_title to R.string.reminder_oem_autostart_vivo_body
            } else {
                R.string.reminder_oem_autostart_oplus_title to R.string.reminder_oem_autostart_oplus_body
            }
            ReminderOemStepKind.NotificationChannel ->
                R.string.reminder_oem_channel_title to R.string.reminder_oem_channel_body
            ReminderOemStepKind.ExactAlarm ->
                R.string.reminder_oem_exact_alarm_title to R.string.reminder_oem_exact_alarm_body
        }
        return ReminderOemStep(kind, title, body, intentFor(context, kind))
    }

    /** 只给安全的标准设置入口;Autostart 只给手动说明,不猜 OEM 组件。 */
    private fun intentFor(context: Context, kind: ReminderOemStepKind): Intent? = when (kind) {
        ReminderOemStepKind.AppDetails -> Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // 不带 REQUEST_IGNORE_BATTERY_OPTIMIZATIONS 权限/动作,只打开系统的电池优化列表让用户自己选。
        ReminderOemStepKind.BatteryOptimization -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ReminderOemStepKind.Autostart -> null
        ReminderOemStepKind.NotificationChannel -> Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, ReminderNotifier.CHANNEL_REMINDER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ReminderOemStepKind.ExactAlarm -> TriggerRuntime.exactAlarmSettings(context)
    }
}
