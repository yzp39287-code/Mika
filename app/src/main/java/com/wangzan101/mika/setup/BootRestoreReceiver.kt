package com.wangzan101.mika.setup

import com.wangzan101.mika.cap.phone.setup.BootRestoreHandler
import com.wangzan101.mika.task.TriggerRuntime
import android.content.Context
import android.content.Intent
import android.app.AlarmManager

/**
 * 开机广播的入口:清单里登记的是这个全名;实现在手机能力里。
 * App 更新后([Intent.ACTION_MY_PACKAGE_REPLACED])和开机一样恢复附属服务,见 [BootRestoreHandler.isRestart]。
 * 提醒/计划的闹钟恢复(开机、更新、改时间、换时区、精确闹钟权限变化)也走这里:先 [TriggerRuntime.rearm],
 * 换时区时再 [TriggerRuntime.syncTimeZone](内部会按新时区重排);两处都只重新布置闹钟,不启动任何前台服务。
 * 如果以后另拆 ScheduleRestoreReceiver,让清单只把调度广播投给其中一个,避免同一广播重复 rearm。
 * 个人精简版已移除 MCP 远程入口与 AI 电话,这里只恢复无障碍/助手与提醒闹钟。
 */
class BootRestoreReceiver : BootRestoreHandler() {
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val restart = isRestart(intent.action)
        if (restart || intent.action == Intent.ACTION_TIME_CHANGED ||
            intent.action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED ||
            intent.action == Intent.ACTION_TIMEZONE_CHANGED) TriggerRuntime.rearm(context)
        // 换了时区:跟随设备时区的当地时间计划立刻按新时区重算(内部会重新布置闹钟),显式钉了其他时区的不动
        if (intent.action == Intent.ACTION_TIMEZONE_CHANGED) TriggerRuntime.syncTimeZone(context)
    }
}
