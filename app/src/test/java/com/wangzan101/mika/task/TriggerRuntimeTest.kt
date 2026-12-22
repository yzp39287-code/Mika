package com.wangzan101.mika.task

import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.cap.calendar.CalendarAgenda
import com.wangzan101.mika.core.cap.calendar.CalendarInstance
import com.wangzan101.mika.core.cap.calendar.CalendarReadResult
import com.wangzan101.mika.core.run.RunId
import com.wangzan101.mika.core.run.RunPhase
import com.wangzan101.mika.core.run.StoredRun
import com.wangzan101.mika.core.trigger.MemoryTriggerStore
import com.wangzan101.mika.core.trigger.ReminderContext
import com.wangzan101.mika.core.trigger.ReminderLaunch
import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.core.trigger.TriggerEngine
import com.wangzan101.mika.core.trigger.TriggerSource
import com.wangzan101.mika.core.trigger.TriggerWindowState
import com.wangzan101.mika.task.reminder.ReminderOccurrencePolicy
import com.wangzan101.mika.task.reminder.ReminderState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.time.ZoneId

/**
 * 提醒运行时(P2b)里不依赖安卓 Context 的那部分:日历上下文拼装与回退、测试提醒定义、
 * 「去做」启动关联任务的幂等判定、编排变更才取消推迟、任务计划在精确/非精确闹钟下的分派,
 * 以及 occurrence 账本的幂等/推迟假设。
 * 真机/设备上的闹钟广播、通知频道、动作接收器由 androidTest / 手工验证覆盖(本机无 JDK/Gradle,未运行)。
 */
class TriggerRuntimeTest {
    @get:Rule val tmp = TemporaryFolder()

    // ---- 主线程探测:纯 JVM 单测未 mock Looper 也不能抛 not mocked;且可按需注入 ----

    @Test fun mainThreadProbeIsSafeInPlainJvmAndInjectable() {
        val original = TriggerRuntime.isMainThread
        try {
            // 不注入时:纯 JVM 单测里没有 android.os.Looper,探测本身不能抛异常
            runCatching { TriggerRuntime.isMainThread() }.getOrThrow()
            // 可注入:模拟“正在主线程”,供需要覆盖主线程分支的单测使用
            TriggerRuntime.isMainThread = { true }
            assertTrue(TriggerRuntime.isMainThread())
            TriggerRuntime.isMainThread = { false }
            assertFalse(TriggerRuntime.isMainThread())
        } finally {
            TriggerRuntime.isMainThread = original
        }
    }

    // ---- 日历上下文:只读、只列今天还没结束的;没权限/读不到/超时都回退基础提醒 ----

    @Test fun composeReminderTextUsesTodayAgendaAndFallsBackToBase() {
        val zone = ZoneId.of("Asia/Shanghai")
        val now = Instant.parse("2026-12-22T06:00:00Z").toEpochMilli() // 当地 14:00
        val window = CalendarAgenda.today(zone, now)
        val event = CalendarInstance(
            eventId = 1L, calendarId = 2L, beginMs = now + 10 * 60_000L, endMs = now + 70 * 60_000L,
            allDay = false, title = "周会", location = "会议室", description = "不该出现的描述", calendarDisplayName = "主日历",
        )
        val ok = CalendarReadResult.Ok(listOf(event), truncated = false)
        val composed = composeReminderText("喝水", ReminderContext.TodayAgenda, ok, window, now)
        assertTrue(composed.startsWith("喝水\n"))
        assertTrue(composed.contains("周会"))
        assertTrue(composed.contains("会议室"))
        assertFalse("日历描述不进入提醒正文", composed.contains("不该出现的描述"))
        // 没有「附上今日日程」、没权限、读不到、超时(null)都原样用基础提醒
        assertEquals("喝水", composeReminderText("喝水", ReminderContext.None, ok, window, now))
        assertEquals("喝水", composeReminderText("喝水", ReminderContext.TodayAgenda, CalendarReadResult.PermissionMissing, window, now))
        assertEquals("喝水", composeReminderText("喝水", ReminderContext.TodayAgenda, CalendarReadResult.Unavailable("no provider"), window, now))
        assertEquals("喝水", composeReminderText("喝水", ReminderContext.TodayAgenda, null, window, now))
    }

    // ---- 测试提醒:固定 id、1 分钟后、用户来源、只打开计划 ----

    @Test fun testReminderDefinitionIsAOneMinuteUserReminder() {
        val def = testReminderDefinition(
            nowMs = 1_000_000L, withTodayAgenda = false,
            goal = "测试提醒：1 分钟后", text = "测试提醒：1 分钟后",
        )
        assertEquals(ReminderState.TEST_TRIGGER_ID, def.id)
        assertTrue(def.id.startsWith(TEST_REMINDER_PREFIX))
        assertEquals(1_000_000L + 60_000L, def.nextAtMs)
        assertEquals(TriggerSource.User, def.source)
        assertEquals(ReminderContext.None, def.reminderContext)
        assertEquals(ReminderLaunch.OpenPlan, def.reminderLaunch)
        assertNull(def.reminderLinkGoal)
        assertNull(def.intervalMs)
        assertEquals("测试提醒：1 分钟后", def.reminderText)
        assertEquals(TEST_REMINDER_DELAY_MS, 60_000L)

        val withAgenda = testReminderDefinition(1_000_000L, withTodayAgenda = true, goal = "g", text = "t")
        assertEquals(ReminderContext.TodayAgenda, withAgenda.reminderContext)
        assertEquals(ReminderLaunch.OpenPlan, withAgenda.reminderLaunch)
        assertNull(withAgenda.reminderLinkGoal)
    }

    // ---- 测试提醒:30 分钟未触发才算过期清理;普通计划不受影响 ----

    @Test fun testTriggerIsOnlyStaleAfterThirtyMinutesPastDue() {
        val test = TriggerDefinition(
            id = ReminderState.TEST_TRIGGER_ID, threadId = thread, goal = "测试提醒：1 分钟后",
            nextAtMs = 1_000_000L, reminderText = "测试提醒：1 分钟后",
        )
        val due = 1_000_000L
        assertEquals(TEST_REMINDER_TIMEOUT_MS, 30 * 60_000L)
        assertFalse(isStaleTestTrigger(test, due))
        assertFalse(isStaleTestTrigger(test, due + TEST_REMINDER_TIMEOUT_MS - 1))
        // 到点 30 分钟还没触发:清理(诊断记「未触发」)
        assertTrue(isStaleTestTrigger(test, due + TEST_REMINDER_TIMEOUT_MS))
        assertTrue(isStaleTestTrigger(test, due + TEST_REMINDER_TIMEOUT_MS + 1))
        // 不是测试前缀的普通计划永远不算
        val normal = test.copy(id = "normal-reminder")
        assertFalse(isStaleTestTrigger(normal, due + TEST_REMINDER_TIMEOUT_MS * 10))
    }

    // ---- 「去做」:只有 RunLinkedTask + 非空绑定任务、未完成、且这一代次还没启动过才启动 ----

    @Test fun linkedTaskStartOnlyForRunLinkedTaskAndOncePerGeneration() {
        val base = ReminderOccurrence(
            key = "plan:100", triggerId = "plan", threadId = thread, baseReminderText = "提醒一下",
            context = ReminderContext.None, linkGoal = "整理今天的待办", launch = ReminderLaunch.RunLinkedTask,
            state = OccurrenceState.Delivered, generation = 0, updatedAtMs = 100,
        )
        assertEquals("整理今天的待办", linkedTaskGoalToStart(base))
        assertNull(linkedTaskGoalToStart(null))
        // 只打开计划 / 没绑定任务 / 已完成 / 测试提醒 都不启动任务
        assertNull(linkedTaskGoalToStart(base.copy(launch = ReminderLaunch.OpenPlan)))
        assertNull(linkedTaskGoalToStart(base.copy(linkGoal = null)))
        assertNull(linkedTaskGoalToStart(base.copy(linkGoal = "   ")))
        assertNull(linkedTaskGoalToStart(base.copy(state = OccurrenceState.Done)))
        assertNull(linkedTaskGoalToStart(base.copy(triggerId = ReminderState.TEST_TRIGGER_ID)))
        // 目标对话 id 必须是非空普通对话:空串/测试占位不算
        assertNull(linkedTaskGoalToStart(base.copy(threadId = "  ")))
        assertNull(linkedTaskGoalToStart(base.copy(threadId = TEST_REMINDER_THREAD)))

        // 同一 occurrence 同一代次已经点过「去做」:再点只打开已有运行,不重复启动
        val opened = ReminderOccurrencePolicy.open(base, 200)!!
        assertEquals("open", opened.handledAction)
        assertNull(linkedTaskGoalToStart(opened))
        // 另一条 occurrence 不受影响
        assertEquals("整理今天的待办", linkedTaskGoalToStart(base.copy(key = "plan:160")))
        // 推迟后 generation+1,再到点重新提醒时「去做」可以再次启动(新代次)
        val snoozed = ReminderOccurrencePolicy.snooze(base, 300, 0)!!
        val redelivered = snoozed.copy(state = OccurrenceState.Delivered, updatedAtMs = 400)
        assertEquals("整理今天的待办", linkedTaskGoalToStart(redelivered))
        // 推迟之后「已完成」优先:done 之后不启动
        val done = ReminderOccurrencePolicy.done(snoozed, 500, 0)!!
        assertNull(linkedTaskGoalToStart(done))
    }

    // ---- 只有文案/上下文/「去做」行为变了才取消未到点的推迟 ----

    @Test fun reminderDeliveryChangedOnlyWhenTextContextOrLaunchChanges() {
        val base = TriggerDefinition(
            "p", thread, "提醒", 100L,
            reminderText = "喝水", reminderContext = ReminderContext.None, reminderLaunch = ReminderLaunch.OpenPlan,
        )
        // 只改目标/时间/重复:提醒内容不变,推迟继续有效
        assertFalse(reminderDeliveryChanged(base, base.copy(goal = "改个目标")))
        assertFalse(reminderDeliveryChanged(base, base.copy(nextAtMs = 200L)))
        assertTrue(reminderDeliveryChanged(base, base.copy(reminderText = "喝咖啡")))
        assertTrue(reminderDeliveryChanged(base, base.copy(reminderContext = ReminderContext.TodayAgenda)))
        assertTrue(reminderDeliveryChanged(base, base.copy(reminderLaunch = ReminderLaunch.RunLinkedTask, reminderLinkGoal = "整理待办")))
        assertTrue(reminderDeliveryChanged(base, base.copy(reminderLaunch = ReminderLaunch.RunLinkedTask, reminderLinkGoal = "别的任务")))
        // 提醒切成任务计划(反过来也一样):旧推迟必须取消
        val task = TriggerDefinition("p", thread, "任务", 100L)
        assertTrue(reminderDeliveryChanged(base, task))
        assertFalse(reminderDeliveryChanged(task, task.copy(goal = "改任务目标")))
    }

    // ---- 任务计划:精确闹钟可用才自动启动;不可用只发通知 + 窗口记 Skipped,不启动任务服务 ----

    @Test fun inexactTaskPlanIsMarkedSkippedAndNotRetriedOrOverwritten() {
        val store = MemoryTriggerStore()
        val plan = TriggerDefinition("t", thread, "任务", 100L)
        store.upsert(plan)
        var started = 0
        var notified = 0
        val engine = TriggerEngine(store, {}) { _, window ->
            dispatchTaskPlan(
                canExact = false,
                start = { started++ },
                notifyInexact = { notified++ },
                markSkipped = { store.mark(window.key, TriggerWindowState.Skipped, INEXACT_ALARM_SKIPPED) },
            )
        }
        engine.fire(100L)
        val window = store.windows().single()
        assertEquals(TriggerWindowState.Skipped, window.state)
        assertEquals(INEXACT_ALARM_SKIPPED, window.reason)
        assertEquals(0, started)
        assertEquals(1, notified)
        // 一次性计划:关掉、留在已完成,不会被下一次闹钟重复派发/重复通知
        assertFalse(store.get("t")!!.enabled)
        engine.fire(200L)
        assertEquals(0, started)
        assertEquals(1, notified)
        assertEquals(1, store.windows().size)
    }

    @Test fun inexactRepeatingTaskPlanContinuesToNextSlotWithoutStartingTheTask() {
        val store = MemoryTriggerStore()
        val plan = TriggerDefinition("r", thread, "重复任务", 100L, intervalMs = 60_000L)
        store.upsert(plan)
        var started = 0
        var notified = 0
        val engine = TriggerEngine(store, {}) { _, window ->
            dispatchTaskPlan(
                canExact = false,
                start = { started++ },
                notifyInexact = { notified++ },
                markSkipped = { store.mark(window.key, TriggerWindowState.Skipped, INEXACT_ALARM_SKIPPED) },
            )
        }
        engine.fire(100L)
        val window = store.windows().single()
        assertEquals(TriggerWindowState.Skipped, window.state)
        assertEquals(0, started)
        assertEquals(1, notified)
        // 重复计划照常递进到下一次,仍然开着
        assertEquals(60_100L, store.get("r")!!.nextAtMs)
        assertTrue(store.get("r")!!.enabled)
    }

    @Test fun exactAlarmTaskPlanStartsTaskWithoutExtraNotice() {
        val store = MemoryTriggerStore()
        store.upsert(TriggerDefinition("t", thread, "任务", 100L))
        var started = 0
        var notified = 0
        val engine = TriggerEngine(store, {}) { _, _ ->
            dispatchTaskPlan(
                canExact = true,
                start = { started++ },
                notifyInexact = { notified++ },
                markSkipped = { error("exact path must not mark skipped") },
            )
        }
        engine.fire(100L)
        assertEquals(1, started)
        assertEquals(0, notified)
        // 派发后引擎照旧记 Dispatched(不是 Skipped)
        assertEquals(TriggerWindowState.Dispatched, store.windows().single().state)
    }

    // ---- 备份恢复:只丢“恢复导致父计划没了/停了”的旧推迟;导入前就退休的一次性提醒推迟不能误删 ----

    @Test fun restoreOnlyDropsSnoozesWhosePlanDisappearedInTheRestore() {
        val snoozed = ReminderOccurrence(
            key = "p:100", triggerId = "p", threadId = thread, baseReminderText = "喝水",
            state = OccurrenceState.Snoozed, generation = 1, snoozeUntilMs = 999L, updatedAtMs = 100,
        )
        val delivered = snoozed.copy(state = OccurrenceState.Delivered)
        // 恢复后父计划还在且开着:保留推迟
        assertFalse(snoozeOrphanedByRestore(snoozed, liveTriggerIds = setOf("p"), preImportTriggerIds = setOf("p", "q")))
        // 导入前父计划在、恢复后没了(或停用/变成任务计划,不在 live):丢弃
        assertTrue(snoozeOrphanedByRestore(snoozed, liveTriggerIds = emptySet(), preImportTriggerIds = setOf("p")))
        // 导入前父计划就已经不在(已退休一次性提醒上的推迟):保留,恢复不能误删
        assertFalse(snoozeOrphanedByRestore(snoozed, liveTriggerIds = emptySet(), preImportTriggerIds = setOf("q")))
        // 拿不到导入前计划清单:保守地按孤儿全丢,避免恢复后按旧账本发旧提醒
        assertTrue(snoozeOrphanedByRestore(snoozed, liveTriggerIds = emptySet(), preImportTriggerIds = null))
        // 非 Snoozed 的账本条目(已送达/已完成等)不在这里动
        assertFalse(snoozeOrphanedByRestore(delivered, liveTriggerIds = emptySet(), preImportTriggerIds = setOf("p")))
        // 只看本条的 triggerId:别的计划还在不影响它被判定为恢复孤儿
        assertTrue(snoozeOrphanedByRestore(snoozed, liveTriggerIds = setOf("other"), preImportTriggerIds = setOf("p", "other")))
    }

    // ---- occurrence 账本:Delivering 重启变 Unknown;取消推迟只删 Snoozed、不动已送达/已推迟快照 ----

    @Test fun occurrenceLedgerKeepsSnapshotForSnoozeAndRestartNeverRedelivers() {
        val file = tmp.newFolder().resolve("reminder-occurrences.json")
        val occurrences = ReminderOccurrences(file)
        val delivering = ReminderOccurrence(
            key = "p:100", triggerId = "p", threadId = thread, baseReminderText = "喝水",
            context = ReminderContext.TodayAgenda, state = OccurrenceState.Delivering, updatedAtMs = 100,
        )
        occurrences.put(delivering)
        // 进程重启(新实例从盘上读):残留的 Delivering 变成 Unknown,不重复通知
        assertEquals(OccurrenceState.Unknown, ReminderOccurrences(file).get("p:100")!!.state)

        // 送达后推迟:state=Snoozed,generation+1,原文/上下文快照保留,父计划不参与
        val delivered = delivering.copy(state = OccurrenceState.Delivered, deliveredAtMs = 100, updatedAtMs = 100)
        occurrences.put(delivered)
        val snoozed = ReminderOccurrencePolicy.snooze(delivered, 200, 0)!!
        occurrences.put(snoozed)
        assertEquals(1, occurrences.dueSnoozes(200 + ReminderOccurrencePolicy.SNOOZE_MS).single().generation)
        assertEquals(snoozed.snoozeUntilMs, occurrences.nextSnoozeAt())
        // 取消推迟只删 Snoozed;已送达的另一条保留
        occurrences.put(delivered.copy(key = "p:40", updatedAtMs = 100))
        occurrences.cancelForTrigger("p", 300)
        assertNull(occurrences.get("p:100"))
        assertNotNull(occurrences.get("p:40"))
        assertTrue(occurrences.dueSnoozes(Long.MAX_VALUE).isEmpty())
    }

    // ---- 以下沿用原有定时任务恢复测试 ----

    private val key = "plan:2026-12-05T08:00"
    private val thread = "thread-plan"
    private val message = "这次运行中断了，结果不明。"
    private val runId = "schedule-uncertain:$key"

    private fun storedRun(threadId: String, epoch: Long) = StoredRun(
        RunId("run-$threadId"), threadId, "看天气", RunPhase.Interrupted, triggerWindowKey = key, epoch = epoch,
    )

    @Test fun uncertainTurnCarriesTheRunEpochSoADeletedConversationStaysDeleted() {
        val dir = tmp.newFolder()
        val beforeRestart = ConversationStore(dir)
        beforeRestart.append(thread, Turn("看天气", "晴", "succeeded"))
        val epoch = beforeRestart.epoch(thread)
        beforeRestart.delete(thread)

        // 进程重启后恢复:新开的一份 ConversationStore,进程内没有 deleted 墓碑,只剩盘上的代次;
        // 运行在删除前创建,账本里记的是删前的代次,这次补写作废
        val restarted = ConversationStore(dir)
        writeUncertainTurn(listOf(storedRun(thread, epoch)), restarted, thread, "看天气", message, key)

        assertFalse(restarted.exists(thread))
        assertTrue(restarted.turns(thread).isEmpty())
        assertTrue(restarted.list().isEmpty())
        assertEquals(epoch + 1, restarted.epoch(thread))

        // 对照:没删过、代次一致时照常写入
        val liveThread = "thread-live"
        beforeRestart.append(liveThread, Turn("看天气", "晴", "succeeded"))
        val liveEpoch = beforeRestart.epoch(liveThread)
        writeUncertainTurn(listOf(storedRun(liveThread, liveEpoch)), restarted, liveThread, "看天气", message, key)

        val written = restarted.turns(liveThread).single { it.runId == runId }
        assertEquals("unverified", written.status)
        assertEquals(message, written.outcome)
        assertEquals("看天气", written.userText)
    }

    // 重启恢复时:这个时段派出去的那次任务还排着队、一次都没开始执行 → 重新派发,不当成结果不明
    @Test fun onlyARunStillQueuedBeforeItStartedIsRestarted() {
        val queued = StoredRun(RunId("run-queued"), thread, "看天气", RunPhase.Queued, triggerWindowKey = key)
        assertEquals(queued.id, neverStartedScheduledRun(listOf(queued), key)?.id)

        // 开跑过的、善后已标中断的照旧按结果不明交代;别的计划、账本里没有记录的也一样
        assertNull(neverStartedScheduledRun(listOf(queued.copy(phase = RunPhase.Running)), key))
        assertNull(neverStartedScheduledRun(listOf(queued.copy(phase = RunPhase.Interrupted)), key))
        assertNull(neverStartedScheduledRun(listOf(queued.copy(triggerWindowKey = "plan:other")), key))
        assertNull(neverStartedScheduledRun(emptyList(), key))
    }

    // 派发到任务服务登记之间进程被杀:交接记录已在盘上,恢复时按排队重派(不报结果待确认);
    // 首次派发、条件计划的动作派发、重启后重派都是同一条记录,任务服务登记新运行时同一次写盘替下它
    @Test fun handoffSurvivesAKillBeforeRegistrationAndIsReplacedWhenTheRunRegisters() {
        val file = tmp.newFolder().resolve("runs.json")
        FileRunStateStore(file).save(triggerHandoff(key, thread, "看天气", epoch = 3))

        val afterKill = FileRunStateStore(file)
        val pending = neverStartedScheduledRun(afterKill.all(), key)
        assertEquals(RunId("trigger-handoff:$key"), pending?.id)
        assertEquals(3L, pending?.epoch)

        val center = TaskRegistry({ ParallelLimit(2, null) }, { it }, { "run:$it" }, store = afterKill) { c, _ -> c }
        center.tryStart(thread, "看天气", queueInConversation = true, triggerWindowKey = key)

        val reopened = FileRunStateStore(file).all()
        assertEquals(listOf(RunId("run:$thread")), reopened.filter { it.triggerWindowKey == key }.map { it.id })
        assertNull(neverStartedScheduledRun(reopened, key))
    }
}
