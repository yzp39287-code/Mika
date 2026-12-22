package com.wangzan101.mika.task.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.task.ReminderOccurrences
import com.wangzan101.mika.task.TriggerRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 提醒通知上「推迟 15 分钟」「已完成」两个按钮的落点(exported=false,只由本应用的 PendingIntent 显式调起)。
 *
 * 只做四件事:校验 URI 里的 occurrence key/generation → 用 [ReminderOccurrencePolicy] 在 [ReminderOccurrences] 里
 * 原子落盘新状态 → 撤掉旧通知 → 调 [TriggerRuntime.rearm] 让下一次唤醒取 min(下一计划, nextSnoozeAt)。
 * **不**启动 TaskService、不写对话、不改 TriggerWindow、不改父计划的 nextAtMs/intervalMs/enabled;这些留给可见 Activity
 * 或 TriggerRuntime 的既有路径。任何异常只记固定日志,不记提醒正文。
 */
class ReminderActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != ReminderIntents.ACTION_SNOOZE && action != ReminderIntents.ACTION_DONE) return
        val key = ReminderIntents.keyOf(intent) ?: return
        val generation = ReminderIntents.generationOf(intent) ?: return
        val expectedTriggerId = intent.getStringExtra(ReminderIntents.EXTRA_TRIGGER_ID)
        val pending = goAsync()
        val app = context.applicationContext ?: context
        CoroutineScope(Dispatchers.IO).launch {
            try {
                handle(app, action, key, generation, expectedTriggerId)
            } catch (e: Exception) {
                MikaLog.w("MikaTrigger", "reminder action failed: $action", e)
            } finally {
                pending.finish()
            }
        }
    }

    /**
     * 执行一次动作。先经 [ReminderOccurrences.update] 原子落盘(写盘失败会抛出,由 [onReceive] 记日志后结束,
     * 不撤通知、不重排);成功后才撤旧通知、记测试结果、rearm。
     */
    internal fun handle(context: Context, action: String, key: String, generation: Int, expectedTriggerId: String?) {
        val now = System.currentTimeMillis()
        val occurrences = ReminderOccurrences.default(context)
        val updated = occurrences.update(key) { current ->
            // 通知 extras 里带的 triggerId 与账本对不上(伪造/过期令牌)就忽略。
            if (expectedTriggerId != null && current.triggerId != expectedTriggerId) return@update null
            when (action) {
                ReminderIntents.ACTION_SNOOZE -> ReminderOccurrencePolicy.snooze(current, now, generation)
                ReminderIntents.ACTION_DONE -> ReminderOccurrencePolicy.done(current, now, generation)
                else -> null
            }
        } ?: return
        // 撤掉这次令牌对应的旧通知;Done 可能来自旧代令牌,把当前代的通知也一并撤掉(如果有)。
        ReminderNotifier.cancel(context, key, generation)
        if (action == ReminderIntents.ACTION_DONE && updated.generation != generation) {
            ReminderNotifier.cancel(context, key, updated.generation)
        }
        if (updated.triggerId == ReminderState.TEST_TRIGGER_ID) {
            when (action) {
                ReminderIntents.ACTION_SNOOZE -> ReminderState.markTestResult(context, ReminderState.TEST_RESULT_SNOOZED)
                ReminderIntents.ACTION_DONE -> ReminderState.markTestResult(context, ReminderState.TEST_RESULT_DONE)
            }
        }
        runCatching { TriggerRuntime.rearm(context) }
            .onFailure { MikaLog.w("MikaTrigger", "reminder rearm failed", it) }
    }
}
