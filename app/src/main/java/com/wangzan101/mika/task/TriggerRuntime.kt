package com.wangzan101.mika.task

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.provider.Settings
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.cap.calendar.CalendarComposer
import com.wangzan101.mika.core.cap.calendar.CalendarReadResult
import com.wangzan101.mika.core.cap.calendar.CalendarWindow
import com.wangzan101.mika.core.run.RunId
import com.wangzan101.mika.core.run.RunPhase
import com.wangzan101.mika.core.run.StoredRun
import com.wangzan101.mika.core.run.neverStartedScheduled
import com.wangzan101.mika.core.trigger.ConditionOutcome
import com.wangzan101.mika.core.trigger.EditedSchedule
import com.wangzan101.mika.core.trigger.ReminderContext
import com.wangzan101.mika.core.trigger.ReminderLaunch
import com.wangzan101.mika.core.trigger.Scheduled
import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.core.trigger.TriggerEngine
import com.wangzan101.mika.core.trigger.TriggerSnapshot
import com.wangzan101.mika.core.trigger.TriggerSource
import com.wangzan101.mika.core.trigger.TriggerWindow
import com.wangzan101.mika.core.trigger.TriggerWindowState
import com.wangzan101.mika.core.trigger.afterCheck
import com.wangzan101.mika.core.trigger.conditionCheckGoal
import com.wangzan101.mika.core.trigger.reopenedIfRanAndMoved
import com.wangzan101.mika.core.trigger.rescheduledTo
import com.wangzan101.mika.core.trigger.revertFire
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.settings.SystemPermissions
import com.wangzan101.mika.task.reminder.ReminderIntents
import com.wangzan101.mika.task.reminder.ReminderNotifier
import com.wangzan101.mika.task.reminder.ReminderState
import com.wangzan101.mika.ui.MainActivity
import java.io.File
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 旧版把提醒回执写进 Chat 对话时的 runId 前缀;对话页仍按它识别旧的提醒轮次,保留常量。
 * 新版提醒只写 occurrence 账本和本地通知,不再向对话追加任何轮次。
 */
internal const val REMINDER_RUN_PREFIX = "reminder:"

/** 测试提醒的固定 id 前缀与正文超时:超过 30 分钟仍没触发的一次性测试计划会被清理。 */
internal const val TEST_REMINDER_PREFIX = "test-reminder-"
internal const val TEST_REMINDER_THREAD = "test-reminder"
internal const val TEST_REMINDER_DELAY_MS = 60_000L
internal const val TEST_REMINDER_TIMEOUT_MS = 30 * 60_000L

/** 任务计划到点但精确闹钟不可用:不自动启动,改为「该做计划了」通知;窗口记跳过时用的原因码。 */
internal const val INEXACT_ALARM_SKIPPED = "inexact_alarm"

/** 日历上下文软预算:超过就不等日历,直接发基础提醒(后台查询不能拖住闹钟广播)。 */
private const val CALENDAR_BUDGET_MS = 2_000L

/** 安卓闹钟的薄壳；时间与去重由持久化 TriggerStore 决定，闹钟广播可以重复来。 */
object TriggerRuntime {
    private var recovered = false

    /**
     * 当前是否主线程:[composeReminderBody] 在主线程上不等只读日历查询。
     * 纯 JVM 单测没有 mock android.os.Looper 会抛 "not mocked",这里兜底为 false 并允许单测注入;
     * 安卓运行时正常返回 Looper.getMainLooper() 上的判定。
     */
    internal var isMainThread: () -> Boolean = {
        runCatching {
            val main = Looper.getMainLooper()
            main != null && Looper.myLooper() == main
        }.getOrDefault(false)
    }

    /** 存下并布置闹钟;系统没准许准时闹钟(到点可能不准时或起不来)时引导用户去开一次,结果里照实说有没有提示到。 */
    @Synchronized fun schedule(context: Context, definition: TriggerDefinition, original: TriggerDefinition? = null): Scheduled {
        val store = store(context)
        if (original != null) {
            check(store.edit(definition, original)) { tr(R.string.trigger_deleted) }
            // 文案/上下文/点「去做」后的行为变了:未到点的推迟按旧内容取消,新计划到点按新内容提醒。
            if (reminderDeliveryChanged(original, definition)) cancelSnoozes(context, definition.id)
        } else store.upsert(definition)
        engine(context, store).rearm(System.currentTimeMillis())
        val granted = canScheduleExactly(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // 只有通知真的发出去了才算提示过;没发出去下次再试
        val notified = ExactAlarmGuide.shouldPrompt(granted, prefs.getBoolean(PROMPTED, false)) && promptExactAlarm(context)
        if (notified) prefs.edit().putBoolean(PROMPTED, true).apply()
        return Scheduled(granted, notified, reminderNotificationsBlocked =
            definition.reminderText != null && !reminderNotificationsOn(context))
    }

    /** 模型编辑仍限本对话；在同一锁内复核后保存，不能把已删除或换了归属的计划写回来。 */
    @Synchronized fun edit(context: Context, threadId: String, id: String,
        change: (TriggerDefinition) -> TriggerDefinition): EditedSchedule? {
        val current = store(context).get(id)?.takeIf { it.threadId == threadId } ?: return null
        val plan = change(current).reopenedIfRanAndMoved(current, store(context).windows())
        if (plan.id != id || plan.threadId != threadId) return null
        // schedule 里会按新旧内容决定是否取消未到点的推迟
        return EditedSchedule(plan, schedule(context, plan, original = current))
    }

    /** 系统的「闹钟和提醒」授权页(安卓 12 起)。 */
    fun exactAlarmSettings(context: Context): Intent =
        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** 第一次没有权限就建了定时任务:发一条通知,点开就是授权页(任务在后台跑,不直接跳页面)。返回通知有没有发出去。 */
    private fun promptExactAlarm(context: Context): Boolean {
        val notifications = context.getSystemService(NotificationManager::class.java)
        if (!notifications.areNotificationsEnabled()) return false
        TaskService.ensureChannels(context)
        val open = PendingIntent.getActivity(context, PROMPTED.hashCode(), exactAlarmSettings(context),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return runCatching { notifications.notify(PROMPTED.hashCode(), Notification.Builder(context, TaskService.CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_notification).setContentTitle(ExactAlarmGuide.TITLE)
            .setContentText(ExactAlarmGuide.BODY).setStyle(Notification.BigTextStyle().bigText(ExactAlarmGuide.BODY))
            .setContentIntent(open).setAutoCancel(true).build()) }
            .onFailure { MikaLog.w("MikaTrigger", "exact alarm prompt failed", it) }.isSuccess
    }

    /**
     * 重新布置下一次唤醒:计划的下一次到点、未到点的推迟、以及清理。
     * 清掉 30 分钟没触发的测试计划、过期的账本条目;已完成的 occurrence 把残留通知撤掉。
     */
    @Synchronized fun rearm(context: Context) {
        val now = System.currentTimeMillis()
        val store = store(context)
        val occurrences = ReminderOccurrences.default(context)
        cleanupStaleTestReminders(context, store, occurrences, now)
        runCatching { occurrences.prune(now) }.onFailure { MikaLog.w("MikaTrigger", "could not prune reminders", it) }
        occurrences.all().filter { it.state == OccurrenceState.Done }.forEach { occurrence ->
            runCatching { ReminderNotifier.cancel(context, occurrence) }
        }
        engine(context, store).rearm(now)
    }

    /**
     * 闹钟到点:先记下这次唤醒的延迟,再送达到点的推迟,最后让引擎认领到点的计划。
     * 提醒只发本地通知/写账本,不启动任务服务、不调模型、不写对话。
     */
    @Synchronized fun fire(context: Context) {
        val now = System.currentTimeMillis()
        val store = store(context)
        val occurrences = ReminderOccurrences.default(context)
        cleanupStaleTestReminders(context, store, occurrences, now)
        recordAlarmFired(context, store, occurrences, now)
        deliverDueSnoozes(context, store, occurrences, now)
        engine(context, store).fire(now)
    }

    /** 设备时区变化后,跟随旧设备时区的当地时间计划重算到新时区;显式钉了其他时区的不动。没有基线(首次使用)就只记下当前时区。 */
    @Synchronized fun syncTimeZone(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = ZoneId.systemDefault().id
        val previous = prefs.getString(KEY_DEVICE_ZONE, null)
        prefs.edit().putString(KEY_DEVICE_ZONE, current).apply()
        if (previous == null || previous == current) return
        engine(context, store(context)).rezone(System.currentTimeMillis(), previous, ZoneId.of(current))
    }

    @Synchronized fun delivered(context: Context, key: String) {
        val store = store(context)
        store.mark(key, TriggerWindowState.Delivered)
        store.retireDeliveredOneShots()
        engine(context, store).rearm(System.currentTimeMillis())
    }

    @Synchronized fun actionFailed(context: Context, key: String, reason: String) {
        val store = store(context)
        if (store.windows().none { it.key == key }) return
        if (store.mark(key, TriggerWindowState.Failed, reason.take(160))) finishQueuedRuns(context, key)
        engine(context, store).rearm(System.currentTimeMillis())
    }

    @Synchronized fun interrupted(context: Context, key: String, reason: String) {
        val store = store(context)
        if (!store.mark(key, TriggerWindowState.Unknown, reason)) return
        store.windows().firstOrNull { it.key == key }?.let { window ->
            store.get(window.triggerId)?.let { trigger ->
                if (!hasSavedResult(context, key)) runCatching { reportUncertain(context, trigger, key) }
                    .onFailure { MikaLog.w("MikaTrigger", "could not report interrupted task", it) }
            }
        }
        engine(context, store).rearm(System.currentTimeMillis())
    }

    /** The service can stop after a result is persisted while outcome judging still runs in the app scope. */
    @Synchronized fun recoverAfterServiceStop(context: Context) {
        val store = store(context)
        recoverActive(context, store, "task service stopped before result confirmation")
        rearm(context)
    }

    @Synchronized fun checked(context: Context, key: String, goal: String, threadId: String, outcome: ConditionOutcome) {
        val store = store(context)
        val window = store.windows().firstOrNull { it.key == key && it.state == TriggerWindowState.Dispatched } ?: return
        if (outcome is ConditionOutcome.Error) {
            store.mark(window.key, TriggerWindowState.Failed, outcome.reason)
            return
        }
        outcome as ConditionOutcome.Checked
        val trigger = store.get(window.triggerId) ?: return
        val decision = trigger.afterCheck(outcome, System.currentTimeMillis(), slotMs = window.dueAtMs)
        store.upsert(decision.next)
        if (!decision.fire) {
            store.mark(window.key, TriggerWindowState.Skipped, decision.reason)
            return
        }
        store.mark(window.key, TriggerWindowState.ActionDispatched)
        try { startTrigger(context, trigger, key, checking = false, goal = goal, threadId = threadId) }
        catch (e: Exception) { reportStartFailure(context, store, trigger, window.key, e, before = trigger) }
    }

    @Synchronized fun list(context: Context): List<TriggerDefinition> = store(context).all()

    /** 这个计划在 [key] 这一次之前接连失败了几次,见 [com.wangzan101.mika.core.trigger.failureStreakBefore]。 */
    @Synchronized fun failureStreakBefore(context: Context, key: String): Int = com.wangzan101.mika.core.trigger.failureStreakBefore(store(context).windows(), key)

    fun canScheduleExactly(context: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    @Synchronized fun snapshot(context: Context): TriggerSnapshot = store(context).let {
        TriggerSnapshot(it.all(), it.windows())
    }

    /** 暂停或恢复;改不了(没有这个计划、恢复跑过的一次性计划)时返回 false,见 [TriggerEngine.setEnabled]。 */
    @Synchronized fun setEnabled(context: Context, id: String, enabled: Boolean): Boolean {
        val store = store(context)
        // 暂停计划:未到点的推迟和已弹出的提醒一起撤掉;停止后不再按旧内容送。先撤再重排,免得闹钟按旧推迟布置。
        if (!enabled && store.get(id) != null) cancelTriggerReminders(context, id)
        return engine(context, store).setEnabled(id, enabled, System.currentTimeMillis())
    }

    @Synchronized fun remove(context: Context, id: String) {
        val store = store(context)
        store.remove(id)
        // 一次性提醒送达后计划已被退休,这里仍按 triggerId 把它的通知/推迟撤掉(删除当前仍挂着的提醒)。
        cancelTriggerReminders(context, id)
        engine(context, store).rearm(System.currentTimeMillis())
    }

    @Synchronized fun reschedule(context: Context, id: String, nextAtMs: Long) {
        val store = store(context)
        store.get(id)?.let { trigger ->
            store.upsert(trigger.rescheduledTo(nextAtMs, store.windows()))
        }
        engine(context, store).rearm(System.currentTimeMillis())
    }

    @Synchronized fun runNow(context: Context, id: String) {
        val store = store(context)
        val trigger = store.get(id) ?: error(tr(R.string.trigger_deleted))
        // 立即执行用新的窗口 key,不动原来的下一次,也不取消用户点过的推迟。
        val window = store.claimNow(id, System.currentTimeMillis()) ?: error(tr(R.string.trigger_busy))
        try {
            if (trigger.reminderText != null) {
                // 提醒:送通知/写账本;窗口终态由 deliverReminder 写(送达/失败/待确认)
                deliverReminder(context, store, trigger, window.key)
            } else {
                startTrigger(context, trigger, window.key)
                store.mark(window.key, TriggerWindowState.Dispatched)
            }
        } catch (e: Exception) {
            if (trigger.reminderText != null) {
                // 提醒路径出错也不能往对话里补「任务失败」轮次
                runCatching { store.mark(window.key, TriggerWindowState.Unknown, e::class.simpleName) }
            } else reportStartFailure(context, store, trigger, window.key, e)
            throw e
        } finally {
            engine(context, store).rearm(System.currentTimeMillis())
        }
    }

    /**
     * 备份恢复后的对账(计划文件换成了备份那一份,本机 occurrence 账本/reminder-state 偏好不随备份走):
     * 1. 旧设备带过来的测试提醒(计划、账本、通知)一律清掉,不到点、不进列表;
     * 2. 丢掉恢复后父计划不在/已停用/变成任务计划的旧推迟,但导入前父计划就已不在的(已退休一次性提醒上用户刚点的推迟)保留;
     * 3. 清掉恢复前的测试结果码,不污染本机诊断。随后由调用方 [rearm]。
     */
    @Synchronized fun reconcileAfterRestore(context: Context, preImportTriggerIds: Set<String>? = null) {
        // 用原始 store 对账:清理/删测试提醒之前不触发 recoverActive,免得恢复回来的旧测试窗口先被补投一次
        val store = FileTriggerStore(File(context.filesDir, "triggers-v3.json"))
        val occurrences = ReminderOccurrences.default(context)
        store.all().filter { it.id.startsWith(TEST_REMINDER_PREFIX) }.forEach { trigger ->
            occurrences.all().filter { it.triggerId == trigger.id }.forEach { occ ->
                runCatching { ReminderNotifier.cancel(context, occ) }
                runCatching { occurrences.remove(occ.key) }
            }
            runCatching { store.remove(trigger.id) }
        }
        occurrences.all().filter { it.triggerId.startsWith(TEST_REMINDER_PREFIX) }.forEach { occ ->
            runCatching { ReminderNotifier.cancel(context, occ) }
            runCatching { occurrences.remove(occ.key) }
        }
        dropRestoredOrphanSnoozes(context, preImportTriggerIds, store, occurrences)
        runCatching { ReminderState.clearTest(context) }
    }

    /**
     * 备份恢复后丢弃本机不再有效的旧推迟;导入前父计划就已不在的(退休一次性提醒留下的推迟)不动。
     * 只清推迟及其通知,不碰别的账本记录;正常运行时一次性提醒退休后的推迟不走这里(它们要照常重送)。
     */
    @Synchronized fun dropOrphanSnoozes(context: Context, preImportTriggerIds: Set<String>? = null) {
        dropRestoredOrphanSnoozes(
            context, preImportTriggerIds,
            FileTriggerStore(File(context.filesDir, "triggers-v3.json")),
            ReminderOccurrences.default(context),
        )
    }

    private fun dropRestoredOrphanSnoozes(
        context: Context, preImportTriggerIds: Set<String>?, store: FileTriggerStore, occurrences: ReminderOccurrences,
    ) {
        val live = store.all().filter { it.enabled && it.reminderText != null }.mapTo(mutableSetOf()) { it.id }
        occurrences.all().filter { snoozeOrphanedByRestore(it, live, preImportTriggerIds) }.forEach { occ ->
            runCatching { ReminderNotifier.cancel(context, occ) }
            runCatching { occurrences.remove(occ.key) }
        }
    }

    /**
     * 安排一条 1 分钟后的测试提醒(走真实闹钟/通知/账本链路):固定 id [ReminderState.TEST_TRIGGER_ID],
     * 已有就替换;记录测试请求时间供诊断对照。默认不附今日日程,传入 [withTodayAgenda] 时按 TodayAgenda 链路测。
     */
    @Synchronized fun scheduleTestReminder(context: Context, withTodayAgenda: Boolean = false): Scheduled {
        val now = System.currentTimeMillis()
        val store = store(context)
        val occurrences = ReminderOccurrences.default(context)
        cleanupStaleTestReminders(context, store, occurrences, now)
        // 新一轮测试:清掉上一轮的结果,免得诊断显示旧的“已通知/失败”
        runCatching { ReminderState.clearTest(context) }
        val definition = testReminderDefinition(
            nowMs = now,
            withTodayAgenda = withTodayAgenda,
            goal = tr(R.string.reminder_test_goal),
            text = tr(R.string.reminder_test_body),
        )
        val scheduled = schedule(context, definition, original = store.get(definition.id))
        runCatching { ReminderState.markTestRequested(context, now) }
        return scheduled
    }

    private fun store(context: Context): FileTriggerStore {
        val store = FileTriggerStore(File(context.filesDir, "triggers-v3.json"))
        if (!recovered) {
            recoverActive(context, store, "process restarted before result was confirmed")
            recovered = true
        }
        return store
    }

    private fun recoverActive(context: Context, store: FileTriggerStore, reason: String) {
        val app = context.applicationContext as MikaApp
        val runs = app.runStore.all()
        val active = store.windows().filter { it.state in setOf(
            TriggerWindowState.Claimed, TriggerWindowState.Dispatched, TriggerWindowState.ActionDispatched,
        ) }
        val activeKeys = active.mapTo(mutableSetOf()) { it.key }
        // 窗口已记终态后进程退出时，补收尾还没来得及结束的排队记录。
        runs.filter { it.neverStartedScheduled && it.triggerWindowKey !in activeKeys }
            .forEach { run -> runCatching { app.runStore.save(run.copy(phase = RunPhase.Ended)) } }
        active.forEach { window ->
            val trigger = store.get(window.triggerId)
            when {
                trigger?.reminderText != null && window.state == TriggerWindowState.Dispatched -> {
                    // 上个进程可能已经把通知发出去了:账本已记送达/完成才算送达,否则标待确认、不重复通知。
                    val delivered = runCatching { ReminderOccurrences.default(context).get(window.key) }
                        .getOrNull()?.state.let { it == OccurrenceState.Delivered || it == OccurrenceState.Done }
                    if (delivered) {
                        store.mark(window.key, TriggerWindowState.Delivered)
                        store.retireDeliveredOneShots()
                    } else store.mark(window.key, TriggerWindowState.Unknown, reason)
                }
                trigger?.reminderText != null -> runCatching { deliverReminder(context, store, trigger, window.key) }
                    .onFailure { error -> store.mark(window.key, TriggerWindowState.Unknown, error::class.simpleName) }
                // 这一次的任务还没登记(只有交接记录)或还在排队、一次都没开始执行:重新派发,当它还在排队;不写「结果待确认」,也不提示去核实
                trigger != null && neverStartedScheduledRun(runs, window.key) != null ->
                    restartQueued(context, store, trigger, window)
                else -> {
                    if (store.mark(window.key, TriggerWindowState.Unknown, reason)) finishQueuedRuns(context, window.key)
                    if (trigger != null && !hasSavedResult(context, window.key))
                        runCatching { reportUncertain(context, trigger, window.key) }
                            .onFailure { error -> MikaLog.w("MikaTrigger", "could not report recovered task", error) }
                }
            }
        }
    }

    /**
     * 这个时段派出去的任务一次都没开始执行(派出后任务服务还没登记、或它还排着队时进程被回收/重启,或排着队时任务服务没了):按原来的时段重新派发,当它还在排队。
     * 重派照常先留交接记录([startTrigger]),旧记录由它替下;派不出去时按「未能启动」交代(窗口记 Failed),
     * 不写成「结果待确认」,也不把窗口留在进行中(留着的话 claimDue/claimNow 会一直跳过这个计划)。
     */
    private fun restartQueued(context: Context, store: FileTriggerStore, trigger: TriggerDefinition, window: TriggerWindow) {
        // 条件计划在检查阶段派的是只读检查;检查通过后的动作那一次按 ActionDispatched 认
        val checking = window.state != TriggerWindowState.ActionDispatched
        try {
            startTrigger(context, trigger, window.key, checking)
        } catch (error: Exception) {
            runCatching { reportStartFailure(context, store, trigger, window.key, error) }
                .onFailure { failure -> MikaLog.w("MikaTrigger", "could not report restart failure", failure) }
            return
        }
        // 派发前已记过账(Claimed)的,这次派出去了,和 TriggerEngine.fire 一样记成已派出
        if (window.state == TriggerWindowState.Claimed) runCatching { store.mark(window.key, TriggerWindowState.Dispatched) }
    }

    /**
     * 按计划把 [key] 这一次交给任务服务;[checking] 时条件计划先派只读检查(没有条件的计划两者一样)。
     * 到点、立即执行、重启后重派、条件通过后的动作都经这里:先在运行账本留交接记录([triggerHandoff]),再发给任务服务,
     * 派发和登记之间进程被杀时,恢复能认出这一次还没开始。
     */
    private fun startTrigger(context: Context, trigger: TriggerDefinition, key: String, checking: Boolean = true,
        goal: String = trigger.goal, threadId: String = trigger.threadId) {
        (context.applicationContext as MikaApp).runStore.save(
            triggerHandoff(key, threadId, goal, ConversationStore.shared(context).epoch(threadId)))
        TaskService.startTrigger(context, goal, threadId, key,
            if (checking) trigger.conditionCheckGoal(ZoneId.systemDefault()) else null,
            if (checking) trigger.conditionGoal else null,
            trigger.preauthorizedCallNumber, trigger.miniappId, trigger.miniappFeed, trigger.channelPeer)
    }

    private fun engine(context: Context, store: FileTriggerStore) = TriggerEngine(store,
        { at -> arm(context, at) }, isIdle = { !((context.applicationContext as MikaApp).taskState.busy.value) }) { trigger, window ->
            when {
                trigger.reminderText != null -> {
                    // 账本已到终态(送达/失败)就结束;结果待确认时抛出让引擎按待确认收尾,避免被后面的 Dispatched 覆盖。
                    if (!deliverReminder(context, store, trigger, window.key)) throw ReminderUnsettled()
                }
                // 任务计划:只有系统允许精确闹钟时才到点自动启动;否则不在这里拉前台服务,改发「该做计划了」通知,
                // 这一次窗口记跳过(一次性计划随后留在已完成里,重复计划照常递进到下一次)。
                else -> dispatchTaskPlan(
                    canExact = canScheduleExactly(context),
                    start = {
                        try { startTrigger(context, trigger, window.key) }
                        catch (e: Exception) { reportStartFailure(context, store, trigger, window.key, e); throw e }
                    },
                    notifyInexact = {
                        runCatching { notifyInexactTaskPlan(context, trigger, window) }
                            .onFailure { MikaLog.w("MikaTrigger", "could not post inexact task plan notice", it) }
                    },
                    markSkipped = { store.mark(window.key, TriggerWindowState.Skipped, INEXACT_ALARM_SKIPPED) },
                )
            }
        }

    /**
     * 固定提醒送达(零 token):组装 occurrence → 写 Delivering →(TodayAgenda 时只读日历拼正文)→ 发本地通知 → 写 Delivered/Failed
     * 并记 TriggerWindow。返回 false 表示结果待确认(窗口已记 Unknown,调用方不要再覆盖成已派出)。
     */
    private fun deliverReminder(context: Context, store: FileTriggerStore, trigger: TriggerDefinition, key: String): Boolean {
        val text = trigger.reminderText ?: return true
        val occurrences = ReminderOccurrences.default(context)
        val now = System.currentTimeMillis()
        // 幂等:同一次发生已经有账本记录就不再重发;已完成/已送达的只补窗口状态,并发中/待确认的标待确认。
        val existing = runCatching { occurrences.get(key) }.getOrNull()
        if (existing != null) {
            return when (existing.state) {
                OccurrenceState.Done, OccurrenceState.Delivered, OccurrenceState.Snoozed -> {
                    store.mark(key, TriggerWindowState.Delivered)
                    store.retireDeliveredOneShots()
                    true
                }
                OccurrenceState.Failed -> {
                    store.mark(key, TriggerWindowState.Failed, tr(R.string.reminder_not_delivered))
                    true
                }
                OccurrenceState.Delivering, OccurrenceState.Unknown -> {
                    store.mark(key, TriggerWindowState.Unknown, tr(R.string.trigger_unconfirmed))
                    false
                }
            }
        }
        val delivering = ReminderOccurrence(
            key = key,
            triggerId = trigger.id,
            threadId = trigger.threadId,
            baseReminderText = text,
            context = trigger.reminderContext,
            linkGoal = trigger.reminderLinkGoal,
            launch = trigger.reminderLaunch,
            state = OccurrenceState.Delivering,
            generation = 0,
            updatedAtMs = now,
        )
        // 先落账本再发通知:进程中途被杀时账本里的 Delivering 会在下次加载变成 Unknown,不会重复提醒。
        val recorded = runCatching { occurrences.put(delivering) }
            .onFailure { MikaLog.w("MikaTrigger", "could not record reminder", it) }.isSuccess
        if (!recorded) {
            store.mark(key, TriggerWindowState.Failed, tr(R.string.reminder_not_delivered))
            return true
        }
        if (postOccurrence(context, occurrences, delivering, now)) {
            store.mark(key, TriggerWindowState.Delivered)
            store.retireDeliveredOneShots()
            return true
        }
        store.mark(key, TriggerWindowState.Failed, tr(R.string.reminder_not_delivered))
        return true
    }

    /** 到点的推迟逐条重送:同一条 occurrence 保留 generation,重新写账本/发通知/附今天的日程;不碰父计划与 TriggerWindow。 */
    private fun deliverDueSnoozes(context: Context, store: FileTriggerStore, occurrences: ReminderOccurrences, nowMs: Long) {
        occurrences.dueSnoozes(nowMs).forEach { snoozed ->
            val trigger = store.get(snoozed.triggerId)
            when {
                // 父计划还在但已变成任务计划/被停用:不再按旧提醒送
                trigger != null && (trigger.reminderText == null || !trigger.enabled) -> {
                    runCatching { occurrences.remove(snoozed.key) }
                    runCatching { ReminderNotifier.cancel(context, snoozed) }
                }
                // 父计划不在了:一次性提醒送达后计划已被退休,按 occurrence 快照继续送;
                // 用户删除/暂停时 [remove]/[setEnabled] 已用 cancelForTrigger 清掉推迟,不会走到这里。
                else -> redeliverOccurrence(context, store, occurrences, snoozed, nowMs)
            }
        }
    }

    private fun redeliverOccurrence(
        context: Context, store: FileTriggerStore, occurrences: ReminderOccurrences,
        snoozed: ReminderOccurrence, nowMs: Long,
    ) {
        // 保持 generation,清掉上一轮的动作回执:这一轮重新提醒,用户可以再次选「去做/推迟/已完成」。
        val delivering = snoozed.copy(
            state = OccurrenceState.Delivering,
            snoozeUntilMs = null,
            deliveredAtMs = null,
            handledAtMs = null,
            handledAction = null,
            handledAtGeneration = null,
            updatedAtMs = nowMs,
        )
        val recorded = runCatching { occurrences.put(delivering) }
            .onFailure { MikaLog.w("MikaTrigger", "could not record snoozed reminder", it) }.isSuccess
        if (!recorded) return
        postOccurrence(context, occurrences, delivering, nowMs)
    }

    /** 发一条提醒通知并把结果写回账本;通知被系统/频道挡住时记 Failed,不静默重试。返回是否发出。 */
    private fun postOccurrence(
        context: Context, occurrences: ReminderOccurrences, delivering: ReminderOccurrence, nowMs: Long,
    ): Boolean {
        val isTest = delivering.triggerId.startsWith(TEST_REMINDER_PREFIX)
        val title = reminderTitle(isTest, delivering.context)
        val body = composeReminderBody(context, delivering.baseReminderText, delivering.context, nowMs)
        if (isTest) runCatching { ReminderState.markTestAlarm(context, nowMs) }
        val posted = runCatching { ReminderNotifier.post(context, delivering, title, body) }
            .onFailure { MikaLog.w("MikaTrigger", "reminder notification failed", it) }.getOrDefault(false)
        val result = delivering.copy(
            state = if (posted) OccurrenceState.Delivered else OccurrenceState.Failed,
            deliveredAtMs = if (posted) nowMs else null,
            updatedAtMs = nowMs,
        )
        runCatching { occurrences.put(result) }
            .onFailure { MikaLog.w("MikaTrigger", "could not record reminder result", it) }
        if (posted) {
            runCatching { ReminderState.markReminderPosted(context, nowMs) }
            if (isTest) {
                runCatching { ReminderState.markTestNotified(context, nowMs) }
                runCatching { ReminderState.markTestResult(context, ReminderState.TEST_RESULT_NOTIFIED) }
            }
        } else if (isTest) {
            runCatching { ReminderState.markTestResult(context, ReminderState.TEST_RESULT_FAILED) }
        }
        return posted
    }

    /**
     * 提醒通知标题:测试提醒、附今日日程的提醒、普通固定提醒分开写。
     */
    private fun reminderTitle(isTest: Boolean, context: ReminderContext): String = when {
        isTest -> tr(R.string.reminder_title_test)
        context == ReminderContext.TodayAgenda -> tr(R.string.reminder_title_today)
        else -> tr(R.string.reminder_title)
    }

    /**
     * 提醒正文:附今日日程时在 IO 线程只读查询日历,2 秒软预算内拼上「今天还没结束」的最多 6 行;
     * 没权限、读不到、超时或任何失败都原样回退基础提醒,绝不弹权限框,也不把日历正文写进日志。
     */
    private fun composeReminderBody(context: Context, base: String, reminderContext: ReminderContext, nowMs: Long): String {
        if (reminderContext != ReminderContext.TodayAgenda) return base
        // 主线程上不能等日历查询(启动恢复/工具误在主线程立即执行等):发基础提醒,不卡界面;
        // 正常提醒路径在闹钟广播的 IO 协程、Plans 页立即执行也已切到 IO,仍会附上今日日程。
        if (isMainThread()) return base
        val app = context.applicationContext as? MikaApp ?: return base
        return runCatching {
            runBlocking(Dispatchers.IO) {
                withTimeoutOrNull(CALENDAR_BUDGET_MS) {
                    val (window, result) = app.calendar.todayResult(nowMs)
                    composeReminderText(base, reminderContext, result, window, nowMs)
                }
            } ?: base
        }.onFailure { MikaLog.w("MikaTrigger", "calendar context unavailable: ${it::class.simpleName}") }.getOrDefault(base)
    }

    private fun recordAlarmFired(context: Context, store: FileTriggerStore, occurrences: ReminderOccurrences, nowMs: Long) {
        runCatching {
            val snoozeDue = occurrences.dueSnoozes(nowMs).minOfOrNull { it.snoozeUntilMs ?: nowMs }
            val triggerDue = store.all().filter { it.enabled && it.nextAtMs <= nowMs }.minOfOrNull { it.nextAtMs }
            val scheduled = listOfNotNull(snoozeDue, triggerDue).minOrNull()
            ReminderState.markAlarmFired(context, nowMs, scheduled?.let { (nowMs - it).coerceAtLeast(0) })
        }.onFailure { MikaLog.w("MikaTrigger", "could not record alarm fire", it) }
    }

    /** 30 分钟还没触发的测试计划清掉(连同账本里属于它的条目和残留通知),诊断里记「未触发」;发出的测试提醒过 30 分钟也收掉。 */
    private fun cleanupStaleTestReminders(
        context: Context, store: FileTriggerStore, occurrences: ReminderOccurrences, nowMs: Long,
    ) {
        val stale = store.all().filter { isStaleTestTrigger(it, nowMs) }
        stale.forEach { trigger ->
            val mine = occurrences.all().filter { it.triggerId == trigger.id }
            val delivered = mine.any { it.state == OccurrenceState.Delivered || it.state == OccurrenceState.Snoozed || it.state == OccurrenceState.Done }
            val failed = mine.any { it.state == OccurrenceState.Failed }
            // 只在确实没有送达/失败、且也从没记过任何测试结果码(如 notified/opened/failed/done)时才补「未触发」,不覆盖已有结果
            val recorded = runCatching { ReminderState.read(context).lastTestResult }.getOrNull()
            if (!delivered && !failed && recorded.isNullOrBlank()) {
                runCatching { ReminderState.markTestResult(context, ReminderState.TEST_RESULT_UNTRIGGERED) }
            }
            mine.forEach { occ ->
                runCatching { ReminderNotifier.cancel(context, occ) }
                runCatching { occurrences.remove(occ.key) }
            }
            runCatching { store.remove(trigger.id) }
        }
        // 一次性测试计划送达后已被退休,按 occurrence 的更新时间清掉 30 分钟前的测试提醒通知/账本(保留诊断结果码)
        val oldTestOccurrences = occurrences.all().filter {
            it.triggerId.startsWith(TEST_REMINDER_PREFIX) && it.state != OccurrenceState.Done &&
                it.updatedAtMs <= nowMs - TEST_REMINDER_TIMEOUT_MS
        }
        oldTestOccurrences.forEach { occ ->
            runCatching { ReminderNotifier.cancel(context, occ) }
            runCatching { occurrences.remove(occ.key) }
        }
    }

    /** 取消某个计划的未到点推迟(编辑文案/上下文变化时用):只删 Snoozed 条目,已送达的提醒不动。 */
    private fun cancelSnoozes(context: Context, triggerId: String) {
        val occurrences = ReminderOccurrences.default(context)
        runCatching { occurrences.cancelForTrigger(triggerId, System.currentTimeMillis()) }
            .onFailure { MikaLog.w("MikaTrigger", "could not cancel snoozes", it) }
    }

    /** 删除/暂停计划时撤掉它所有还可能被点的提醒通知,并清掉推迟。 */
    private fun cancelTriggerReminders(context: Context, triggerId: String) {
        val occurrences = ReminderOccurrences.default(context)
        occurrences.all()
            .filter { it.triggerId == triggerId && it.state in setOf(
                OccurrenceState.Delivered, OccurrenceState.Snoozed, OccurrenceState.Delivering, OccurrenceState.Unknown,
            ) }
            .forEach { occ -> runCatching { ReminderNotifier.cancel(context, occ) } }
        runCatching { occurrences.cancelForTrigger(triggerId, System.currentTimeMillis()) }
            .onFailure { MikaLog.w("MikaTrigger", "could not cancel reminder", it) }
    }

    /**
     * 任务计划到点但精确闹钟不可用:不启动任务服务(也不启动前台服务),发一条普通通知说明为什么没自动跑,
     * 带「去做」打开计划页由用户手动执行。只写计划标题(不含任务内容/对话正文)。
     */
    private fun notifyInexactTaskPlan(context: Context, trigger: TriggerDefinition, window: TriggerWindow) {
        if (!reminderNotificationsOn(context)) return
        runCatching {
            ReminderNotifier.ensureChannel(context)
            val notifications = context.getSystemService(NotificationManager::class.java)
            val title = tr(R.string.plans_inexact_notice_title)
            val body = tr(R.string.plans_inexact_notice_body)
            fun openPlan(code: Int): PendingIntent = PendingIntent.getActivity(context, code,
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(ReminderIntents.EXTRA_OPEN_ZONE, ReminderIntents.ZONE_WORK)
                    .putExtra(ReminderIntents.EXTRA_OPEN_REMINDER_TRIGGER_ID, trigger.id)
                    .putExtra(ReminderIntents.EXTRA_OPEN_REMINDER_ACTION, ACTION_INEXACT_NOTICE),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val content = openPlan(window.key.hashCode())
            val action = openPlan(window.key.hashCode() + 1)
            // 锁屏只露「Mika 提醒」,不显示计划与提醒内容
            val publicVersion = Notification.Builder(context, ReminderNotifier.CHANNEL_REMINDER)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(tr(R.string.reminder_public_title))
                .build()
            val notice = Notification.Builder(context, ReminderNotifier.CHANNEL_REMINDER)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(Notification.BigTextStyle().bigText(body))
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion)
                .setContentIntent(content)
                .setAutoCancel(true)
                .addAction(Notification.Action.Builder(null, tr(R.string.plans_inexact_action_open), action).build())
                .build()
            notifications.notify(TAG_PLAN_NOTICE, window.key.hashCode(), notice)
        }.onFailure { MikaLog.w("MikaTrigger", "could not post task plan notice", it) }
    }

    /** 结果待确认时告诉引擎不要把它覆盖成已派出(引擎的 catch 会按待确认收尾)。 */
    private class ReminderUnsettled : Exception()

    private fun reportStartFailure(context: Context, store: FileTriggerStore, trigger: TriggerDefinition,
        key: String, error: Exception, before: TriggerDefinition? = null) {
        val message = tr(R.string.trigger_not_started_body)
        MikaLog.w("MikaTrigger", "scheduled task could not start", error)
        if (store.mark(key, TriggerWindowState.Failed, tr(R.string.trigger_start_failed))) finishQueuedRuns(context, key)
        if (before != null) store.get(trigger.id)?.let { store.upsert(it.revertFire(before)) }
        val conversations = ConversationStore.shared(context)
        val runId = "schedule-failed:$key"
        if (conversations.turns(trigger.threadId).none { it.runId == runId }) {
            conversations.append(trigger.threadId, Turn(trigger.goal, message, "failed", runId = runId))
        }
        notifyLocal(context, trigger.threadId, key, tr(R.string.trigger_not_started), message)
    }

    private fun finishQueuedRuns(context: Context, key: String) {
        val runs = (context.applicationContext as MikaApp).runStore
        runs.all().filter { it.triggerWindowKey == key && it.neverStartedScheduled }.forEach { queued ->
            runCatching { runs.save(queued.copy(phase = RunPhase.Ended)) }
                .onFailure { error -> MikaLog.w("MikaTrigger", "could not close queued run", error) }
        }
    }

    private fun hasSavedResult(context: Context, key: String): Boolean =
        (context.applicationContext as MikaApp).runStore.all().any {
            it.triggerWindowKey == key && it.reply != null
        }

    private fun reportUncertain(context: Context, trigger: TriggerDefinition, key: String) {
        val message = tr(R.string.trigger_interrupted_body)
        val conversations = ConversationStore.shared(context)
        val runs = (context.applicationContext as MikaApp).runStore.all()
        writeUncertainTurn(runs, conversations, trigger.threadId, trigger.goal, message, key)
        notifyLocal(context, trigger.threadId, key, tr(R.string.trigger_unconfirmed), message)
    }

    /** 任务计划失败/待确认的本地提示(结果频道);提醒不走这里。 */
    private fun notifyLocal(context: Context, threadId: String, key: String, title: String, text: String): Boolean = runCatching {
        val notifications = context.getSystemService(NotificationManager::class.java)
        TaskService.ensureChannels(context)
        if (!resultNotificationsOn(context)) return false
        val open = PendingIntent.getActivity(context, key.hashCode(),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_CONVERSATION, threadId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        notifications.notify(key.hashCode(), Notification.Builder(context, TaskService.CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_notification).setContentTitle(title)
            .setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open).setAutoCancel(true).build())
    }.onFailure { MikaLog.w("MikaTrigger", "task notice failed", it) }.isSuccess

    /**
     * 布置下一次系统唤醒:取计划下一次到点与未到点推迟的较早者;精确闹钟可用时用 [AlarmManager.setExactAndAllowWhileIdle],
     * 权限被突然撤销(SecurityException)时降级为非精确并记录下来。
     */
    private fun arm(context: Context, atMs: Long?) {
        val snoozeAt = runCatching { ReminderOccurrences.default(context).nextSnoozeAt() }.getOrNull()
        val earliest = listOfNotNull(atMs, snoozeAt).minOrNull()
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = Intent(context, TriggerAlarmReceiver::class.java).setAction(ACTION)
        val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        alarms.cancel(pending)
        if (earliest == null) return
        if (canScheduleExactly(context)) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, earliest, pending)
            } catch (e: SecurityException) {
                // 精确闹钟权限可能刚被撤销:降级为非精确;到点仍会唤醒并发通知,任务计划改发「该做计划了」。
                MikaLog.w("MikaTrigger", "exact alarm revoked, falling back to inexact", e)
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, earliest, pending)
            }
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, earliest, pending)
        }
        runCatching { ReminderState.markArmed(context, System.currentTimeMillis()) }
    }

    private const val ACTION = "com.wangzan101.mika.task.TRIGGER_ALARM"
    private const val ACTION_INEXACT_NOTICE = "inexact_task_plan"
    private const val TAG_PLAN_NOTICE = "plan_notice"
    private const val PREFS = "triggers"
    private const val PROMPTED = "exact_alarm_prompted"
    private const val KEY_DEVICE_ZONE = "device_timezone"
}

/**
 * 纯函数:附今日日程时把基础提醒和日历行拼起来;不是 TodayAgenda、没有结果或拼装失败都回退基础提醒。
 * 日历正文只进通知正文,不进日志/诊断/账本。
 */
internal fun composeReminderText(
    base: String,
    reminderContext: ReminderContext,
    result: CalendarReadResult?,
    window: CalendarWindow?,
    nowMs: Long,
): String = if (reminderContext != ReminderContext.TodayAgenda || result == null || window == null) base
else runCatching { CalendarComposer.compose(base, result, window, nowMs) }.getOrDefault(base)

/**
 * 任务计划到点后的动作(纯判定,便于单测):精确闹钟可用就启动任务;不可用就只发「该做计划了」通知、
 * 不启动任何前台服务,并把这一次窗口记跳过。闹钟广播里不是精确闹钟可用时绝不后台拉任务服务。
 */
internal fun dispatchTaskPlan(canExact: Boolean, start: () -> Unit, notifyInexact: () -> Unit, markSkipped: () -> Unit) {
    if (canExact) start() else {
        notifyInexact()
        markSkipped()
    }
}

/** 编辑前后文案/上下文/「去做」行为是否变了:变了就取消未到点的推迟,避免按旧内容提醒。 */
internal fun reminderDeliveryChanged(before: TriggerDefinition, after: TriggerDefinition): Boolean =
    before.reminderText != after.reminderText || before.reminderContext != after.reminderContext ||
        before.reminderLaunch != after.reminderLaunch || before.reminderLinkGoal != after.reminderLinkGoal

/**
 * 30 分钟还没触发的测试计划(纯判定,便于单测):测试前缀,且到点时间已经比现在早至少 [TEST_REMINDER_TIMEOUT_MS]。
 * 到了就清掉并记「未触发」;普通计划永远不算。
 */
internal fun isStaleTestTrigger(trigger: TriggerDefinition, nowMs: Long): Boolean =
    trigger.id.startsWith(TEST_REMINDER_PREFIX) && trigger.nextAtMs <= nowMs - TEST_REMINDER_TIMEOUT_MS

/**
 * 备份恢复后某条 occurrence 要不要丢掉(纯判定,便于单测):必须是还没触发的推迟、恢复后的计划里已没有
 * 「开着且仍是提醒」的父计划;并且导入前它还有父计划(说明是恢复导致父计划没了/停了/变成任务计划)。
 * 导入前父计划就已不在的,是已退休一次性提醒上用户刚点的推迟,恢复不该误删。
 * [preImportTriggerIds] 为 null 表示拿不到导入前计划清单,按“全部孤儿都丢”处理(避免恢复后旧提醒乱发)。
 */
internal fun snoozeOrphanedByRestore(
    occurrence: ReminderOccurrence,
    liveTriggerIds: Set<String>,
    preImportTriggerIds: Set<String>?,
): Boolean = occurrence.state == OccurrenceState.Snoozed && occurrence.triggerId !in liveTriggerIds &&
    (preImportTriggerIds == null || occurrence.triggerId in preImportTriggerIds)

/** 测试提醒的定义(纯函数,便于单测):一次性、1 分钟后、用户来源、点「去做」只打开计划。 */
internal fun testReminderDefinition(
    nowMs: Long,
    withTodayAgenda: Boolean,
    goal: String,
    text: String,
): TriggerDefinition = TriggerDefinition(
    id = ReminderState.TEST_TRIGGER_ID,
    threadId = TEST_REMINDER_THREAD,
    goal = goal,
    nextAtMs = nowMs + TEST_REMINDER_DELAY_MS,
    reminderText = text,
    reminderContext = if (withTodayAgenda) ReminderContext.TodayAgenda else ReminderContext.None,
    reminderLaunch = ReminderLaunch.OpenPlan,
    reminderLinkGoal = null,
    source = TriggerSource.User,
)

/**
 * 提醒通知点「去做」时要不要启动关联任务(纯函数,便于单测):
 * 只有 RunLinkedTask + 非空 linkGoal + 未完成、且这一代次还没为「去做」启动过的 occurrence 才返回要启动的目标;
 * 测试提醒永远只打开计划,不启动任务。
 */
internal fun linkedTaskGoalToStart(occurrence: ReminderOccurrence?): String? {
    val occ = occurrence ?: return null
    if (occ.state == OccurrenceState.Done) return null
    if (occ.triggerId.startsWith(TEST_REMINDER_PREFIX)) return null
    if (occ.launch != ReminderLaunch.RunLinkedTask) return null
    val goal = occ.linkGoal?.takeIf { it.isNotBlank() } ?: return null
    // 目标对话必须是非空、非测试占位的普通对话 id;隐私区的对话(P4 落盘后)不应被提醒直接拉任务
    if (occ.threadId.isBlank() || occ.threadId == TEST_REMINDER_THREAD) return null
    if (occ.handledAction == "open" && occ.handledAtGeneration == occ.generation) return null
    return goal
}

/** 建立计划前频道可能还没创建。已有频道被单独关闭时,系统也会静默丢弃通知。 */
internal fun reminderNotificationsOn(context: Context): Boolean {
    if (!SystemPermissions.notificationsOn(context)) return false
    val manager = context.getSystemService(NotificationManager::class.java)
    val channel = manager.getNotificationChannel(ReminderNotifier.CHANNEL_REMINDER) ?: return true
    return channel.importance != NotificationManager.IMPORTANCE_NONE &&
        channel.group?.let { manager.getNotificationChannelGroup(it)?.isBlocked } != true
}

/** 任务计划失败/待确认的提示仍走结果频道,判断它自己的开关,不受提醒频道影响。 */
private fun resultNotificationsOn(context: Context): Boolean {
    if (!SystemPermissions.notificationsOn(context)) return false
    val manager = context.getSystemService(NotificationManager::class.java)
    val channel = manager.getNotificationChannel(TaskService.CHANNEL_RESULT) ?: return true
    return channel.importance != NotificationManager.IMPORTANCE_NONE &&
        channel.group?.let { manager.getNotificationChannelGroup(it)?.isBlocked } != true
}

/**
 * 派给任务服务之前留下的交接记录:排队、带时段编号,和排着队的定时运行一样算「还没开始」([neverStartedScheduled])。
 * 任务服务登记新运行时在同一次写入里替下它(见 [com.wangzan101.mika.core.run.RunStore.save]);
 * 进程在派发和登记之间被杀,恢复时据此按排队重新派发,不当成「结果待确认」。窗口记终态时由 finishQueuedRuns 收尾。
 */
internal fun triggerHandoff(key: String, threadId: String, goal: String, epoch: Long): StoredRun =
    StoredRun(RunId("trigger-handoff:$key"), threadId, goal, RunPhase.Queued, triggerWindowKey = key, epoch = epoch)

/**
 * 这个时段派出去的那次运行是不是还在排队、一次都没开始执行:是的话重启后重新派发,不当成结果不明。
 * 已经开跑、被善后标成中断的运行,或者账本里根本没有这次运行,都按原来的方式交代。
 */
internal fun neverStartedScheduledRun(runs: List<StoredRun>, windowKey: String): StoredRun? =
    runs.firstOrNull { it.triggerWindowKey == windowKey && it.neverStartedScheduled }

/**
 * 把定时运行「结果不明」写进对话,带上这次运行创建时的对话代次(见 [StoredRun.epoch]):
 * 对话在运行期间被删过时代次已经加一,这次补写会被 [ConversationStore.append] 丢弃,不把已删的对话写回来。
 * 账本里没有这次运行(旧版本留下的记录)时为 null,和以前一样照写;已经有这条提示的不重复写。
 */
internal fun writeUncertainTurn(
    runs: List<StoredRun>,
    conversations: ConversationStore,
    threadId: String,
    goal: String,
    message: String,
    key: String,
) {
    val runId = "schedule-uncertain:$key"
    if (conversations.turns(threadId).any { it.runId == runId }) return
    val epoch = runs.lastOrNull { it.triggerWindowKey == key }?.epoch
    conversations.append(threadId, Turn(goal, message, "unverified", runId = runId), runEpoch = epoch)
}

/** 准时闹钟权限的引导:没开时只主动提醒一次,之后在定时任务页一直写明。 */
object ExactAlarmGuide {
    val TITLE: String get() = tr(R.string.trigger_alarm_title)
    val BODY: String get() = tr(R.string.trigger_alarm_body)

    fun shouldPrompt(granted: Boolean, prompted: Boolean): Boolean = !granted && !prompted
}

/** 闹钟广播的 goAsync 期间系统替 App 撑着 CPU;派发到任务服务那一段由 [TriggerHandoffWake] 接着撑。 */
class TriggerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "com.wangzan101.mika.task.TRIGGER_ALARM") return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { TriggerRuntime.fire(context.applicationContext) }
            catch (e: Exception) { MikaLog.e("MikaTrigger", "alarm dispatch failed", e) }
            finally { pending.finish() }
        }
    }
}
