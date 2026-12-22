package com.wangzan101.mika.task.reminder

import android.content.Context
import android.content.SharedPreferences

/**
 * 提醒调度最近发生了什么:只存时间戳、结果码和测试用 trigger 的固定 ID,**绝不存提醒正文、日历内容或消息**。
 * 供 readiness(最近一次布置/触发/发通知)、1 分钟测试提醒和「Scheduled reminders」诊断读取。
 */
data class ReminderStateSnapshot(
    val lastArmedAtMs: Long? = null,
    val lastAlarmFiredAtMs: Long? = null,
    val lastAlarmDelayMs: Long? = null,
    val lastReminderPostedAtMs: Long? = null,
    val lastTestRequestedAtMs: Long? = null,
    val lastTestAlarmAtMs: Long? = null,
    val lastTestNotifiedAtMs: Long? = null,
    /** 测试提醒最近一次结果码,见 [ReminderState.TEST_RESULT_NOTIFIED] 等。 */
    val lastTestResult: String? = null,
    val lastBootRearmAtMs: Long? = null,
)

/** SharedPreferences `reminder-state` 的读写;每次读盘都拿一份新快照,进程里没有缓存。 */
object ReminderState {
    const val PREFS = "reminder-state"

    /** 1 分钟测试提醒用的固定计划 ID(一次性 trigger,`source=User`);Plans 列表按它过滤。 */
    const val TEST_TRIGGER_ID = "test-reminder-1m"

    /** 测试提醒的结果码:已发通知 / 发送失败 / 已推迟 / 已完成 / 已点开 / 30 分钟内没触发被清理。 */
    const val TEST_RESULT_NOTIFIED = "notified"
    const val TEST_RESULT_FAILED = "failed"
    const val TEST_RESULT_SNOOZED = "snoozed"
    const val TEST_RESULT_DONE = "done"
    const val TEST_RESULT_OPENED = "opened"
    const val TEST_RESULT_UNTRIGGERED = "untriggered"

    private const val KEY_ARMED = "last_armed_at_ms"
    private const val KEY_ALARM_FIRED = "last_alarm_fired_at_ms"
    private const val KEY_ALARM_DELAY = "last_alarm_delay_ms"
    private const val KEY_REMINDER_POSTED = "last_reminder_posted_at_ms"
    private const val KEY_TEST_REQUESTED = "last_test_requested_at_ms"
    private const val KEY_TEST_ALARM = "last_test_alarm_at_ms"
    private const val KEY_TEST_NOTIFIED = "last_test_notified_at_ms"
    private const val KEY_TEST_RESULT = "last_test_result"
    private const val KEY_BOOT_REARM = "last_boot_rearm_at_ms"

    /** 读出全部记录;没写过的项为 null。只读,不改盘。 */
    fun read(context: Context): ReminderStateSnapshot {
        val prefs = prefs(context)
        return ReminderStateSnapshot(
            lastArmedAtMs = prefs.longOrNull(KEY_ARMED),
            lastAlarmFiredAtMs = prefs.longOrNull(KEY_ALARM_FIRED),
            lastAlarmDelayMs = prefs.longOrNull(KEY_ALARM_DELAY),
            lastReminderPostedAtMs = prefs.longOrNull(KEY_REMINDER_POSTED),
            lastTestRequestedAtMs = prefs.longOrNull(KEY_TEST_REQUESTED),
            lastTestAlarmAtMs = prefs.longOrNull(KEY_TEST_ALARM),
            lastTestNotifiedAtMs = prefs.longOrNull(KEY_TEST_NOTIFIED),
            lastTestResult = prefs.getString(KEY_TEST_RESULT, null)?.takeIf { it.isNotBlank() },
            lastBootRearmAtMs = prefs.longOrNull(KEY_BOOT_REARM),
        )
    }

    /** 最近一次把闹钟排到某个时间(TriggerRuntime 的 arm 落定后调)。 */
    fun markArmed(context: Context, atMs: Long) = edit(context) { putLong(KEY_ARMED, atMs) }

    /** 闹钟广播实际到达;delayMs 是比预定时间晚了多少毫秒,读不到就传 null(不保留旧值)。 */
    fun markAlarmFired(context: Context, atMs: Long, delayMs: Long?) = edit(context) {
        putLong(KEY_ALARM_FIRED, atMs)
        if (delayMs == null) remove(KEY_ALARM_DELAY) else putLong(KEY_ALARM_DELAY, delayMs)
    }

    /** 提醒通知成功交给系统。 */
    fun markReminderPosted(context: Context, atMs: Long) = edit(context) { putLong(KEY_REMINDER_POSTED, atMs) }

    fun markTestRequested(context: Context, atMs: Long) = edit(context) { putLong(KEY_TEST_REQUESTED, atMs) }

    /** 测试提醒的闹钟广播到达。 */
    fun markTestAlarm(context: Context, atMs: Long) = edit(context) { putLong(KEY_TEST_ALARM, atMs) }

    /** 测试提醒的通知已发出。 */
    fun markTestNotified(context: Context, atMs: Long) = edit(context) { putLong(KEY_TEST_NOTIFIED, atMs) }

    /** 记下测试提醒最近一次结果码(用本对象的 TEST_RESULT_* 常量或调用方自己的短码)。 */
    fun markTestResult(context: Context, result: String) = edit(context) { putString(KEY_TEST_RESULT, result) }

    /** 调度恢复广播(开机/更新/改时/改时区/精确闹钟权限变化)完成 rearm 的时间。 */
    fun markBootRearm(context: Context, atMs: Long) = edit(context) { putLong(KEY_BOOT_REARM, atMs) }

    /** 清掉测试提醒的四个字段(30 分钟未触发、开始新一轮测试或测试结束后清理时用)。 */
    fun clearTest(context: Context) = edit(context) {
        remove(KEY_TEST_REQUESTED)
        remove(KEY_TEST_ALARM)
        remove(KEY_TEST_NOTIFIED)
        remove(KEY_TEST_RESULT)
    }

    private fun prefs(context: Context): SharedPreferences =
        (context.applicationContext ?: context).getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private inline fun edit(context: Context, change: SharedPreferences.Editor.() -> Unit) {
        val editor = prefs(context).edit()
        editor.change()
        editor.apply()
    }

    private fun SharedPreferences.longOrNull(key: String): Long? = if (contains(key)) getLong(key, 0L) else null
}
