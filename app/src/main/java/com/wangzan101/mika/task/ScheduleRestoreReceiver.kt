package com.wangzan101.mika.task

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.task.reminder.ReminderState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 只负责提醒排期的恢复广播:开机、App 更新、改时间/时区、精确闹钟权限变化时重新布置闹钟。
 *
 * 和手机能力栈的 `BootRestoreReceiver` 分开:这里只做 `rearm` / `syncTimeZone` / 记诊断,不恢复无线调试、不启动任何前台服务、
 * 不调 TaskService。两个接收器同时存在时各自 rearm 是幂等的(闹钟按同一 PendingIntent 覆盖)。
 * 开机后用户尚未解锁时本接收器照常只读文件目录即可工作;凭据加密的数据不在这里碰。
 */
class ScheduleRestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in ACTIONS) return
        val pending = goAsync()
        val app = context.applicationContext ?: context
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (action == Intent.ACTION_TIMEZONE_CHANGED) {
                    // 跟随设备时区的当地时间计划立刻按新时区重算(内部自己会 rearm);失败不挡下面的常规重排。
                    runCatching { TriggerRuntime.syncTimeZone(app) }
                        .onFailure { MikaLog.w("MikaTrigger", "schedule timezone sync failed", it) }
                }
                TriggerRuntime.rearm(app)
                ReminderState.markBootRearm(app, System.currentTimeMillis())
            } catch (e: Exception) {
                MikaLog.w("MikaTrigger", "schedule restore failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        /** 系统受保护广播:BOOT_COMPLETED、App 更新、改时间、改时区、精确闹钟权限变化。 */
        private val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
        )
    }
}
