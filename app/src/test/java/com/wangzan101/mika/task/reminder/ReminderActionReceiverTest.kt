package com.wangzan101.mika.task.reminder

import com.wangzan101.mika.core.trigger.ReminderContext
import com.wangzan101.mika.core.trigger.ReminderLaunch
import com.wangzan101.mika.task.OccurrenceState
import com.wangzan101.mika.task.ReminderOccurrence
import com.wangzan101.mika.task.ReminderOccurrences
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 提醒动作的状态机([ReminderOccurrencePolicy])与账本里的令牌幂等(接收器只做薄壳:解析 key/generation、
 * 调 policy、落盘、撤通知、rearm)。纯 JVM:不构造 Android Intent/Context。
 */
class ReminderActionReceiverTest {
    private fun tempFile(): File =
        Files.createTempDirectory("reminder-action").resolve("reminder-occurrences.json").toFile()

    private fun occurrence(
        key: String = "plan-a:1000",
        triggerId: String = "plan-a",
        state: OccurrenceState = OccurrenceState.Delivered,
        generation: Int = 0,
        snoozeUntilMs: Long? = null,
        baseReminderText: String = "开会前准备材料",
        context: ReminderContext = ReminderContext.TodayAgenda,
        linkGoal: String? = "把报告写完",
        launch: ReminderLaunch = ReminderLaunch.RunLinkedTask,
        deliveredAtMs: Long? = 1_000,
        handledAtMs: Long? = null,
        handledAction: String? = null,
        handledAtGeneration: Int? = null,
        updatedAtMs: Long = 1_000,
    ) = ReminderOccurrence(
        key = key, triggerId = triggerId, threadId = "thread-a", baseReminderText = baseReminderText,
        context = context, linkGoal = linkGoal, launch = launch, state = state, generation = generation,
        snoozeUntilMs = snoozeUntilMs, deliveredAtMs = deliveredAtMs, handledAtMs = handledAtMs,
        handledAction = handledAction, handledAtGeneration = handledAtGeneration, updatedAtMs = updatedAtMs,
    )

    // ── 推迟 ──

    @Test fun snoozeMovesDeliveredOccurrenceToTheNextGenerationAndKeepsTheSnapshot() {
        val now = 100_000L
        val before = occurrence()
        val after = ReminderOccurrencePolicy.snooze(before, now, generation = 0)!!

        assertEquals(OccurrenceState.Snoozed, after.state)
        assertEquals(1, after.generation)
        assertEquals(now + ReminderOccurrencePolicy.SNOOZE_MS, after.snoozeUntilMs)
        assertEquals(15 * 60_000L, ReminderOccurrencePolicy.SNOOZE_MS)
        assertEquals(ReminderOccurrencePolicy.ACTION_SNOOZE, after.handledAction)
        assertEquals(now, after.handledAtMs)
        assertEquals(0, after.handledAtGeneration)
        assertEquals(now, after.updatedAtMs)
        // 新 generation 还没投递过,清掉旧投递时间。
        assertNull(after.deliveredAtMs)

        // 快照与父计划相关的字段原样保留:推迟只动这一次 occurrence 的状态,不改提醒内容/上下文/绑定任务/归属。
        assertEquals(before.key, after.key)
        assertEquals(before.triggerId, after.triggerId)
        assertEquals(before.threadId, after.threadId)
        assertEquals(before.baseReminderText, after.baseReminderText)
        assertEquals(before.context, after.context)
        assertEquals(before.linkGoal, after.linkGoal)
        assertEquals(before.launch, after.launch)
    }

    @Test fun snoozeFromSnoozedRestartsTheFifteenMinutesFromNow() {
        val now = 200_000L
        val before = occurrence(state = OccurrenceState.Snoozed, generation = 1, snoozeUntilMs = 150_000)
        val after = ReminderOccurrencePolicy.snooze(before, now, generation = 1)!!

        assertEquals(OccurrenceState.Snoozed, after.state)
        assertEquals(2, after.generation)
        assertEquals(now + ReminderOccurrencePolicy.SNOOZE_MS, after.snoozeUntilMs)
        assertEquals(1, after.handledAtGeneration)
    }

    @Test fun snoozeWithAnOldOrFutureTokenIsIgnored() {
        val now = 100_000L
        val snoozedGen1 = occurrence(state = OccurrenceState.Snoozed, generation = 1, snoozeUntilMs = 50_000)
        // 旧令牌:上一代通知上的按钮。
        assertNull(ReminderOccurrencePolicy.snooze(snoozedGen1, now, generation = 0))
        // 还没发出去的未来代号,同样不认。
        assertNull(ReminderOccurrencePolicy.snooze(snoozedGen1, now, generation = 2))
        assertNull(ReminderOccurrencePolicy.snooze(occurrence(generation = 0), now, generation = 1))
        // 当前代才接受。
        assertEquals(OccurrenceState.Snoozed, ReminderOccurrencePolicy.snooze(snoozedGen1, now, generation = 1)!!.state)
    }

    @Test fun snoozeIsIgnoredAfterDone() {
        val done = occurrence(state = OccurrenceState.Done, generation = 0, handledAction = "done", handledAtMs = 50_000)
        assertNull(ReminderOccurrencePolicy.snooze(done, 100_000, generation = 0))
        assertNull(ReminderOccurrencePolicy.snooze(done.copy(generation = 2), 100_000, generation = 2))
    }

    @Test fun doneAfterSnoozeStillIgnoredBySnooze() {
        // 推迟 → (到点前)完成 → 旧通知/新通知上再点推迟:都不该把 Done 改回 Snoozed。
        val snoozed = occurrence(state = OccurrenceState.Snoozed, generation = 1, snoozeUntilMs = 500_000)
        val done = ReminderOccurrencePolicy.done(snoozed, 200_000, generation = 1)!!
        assertEquals(OccurrenceState.Done, done.state)
        assertNull(ReminderOccurrencePolicy.snooze(done, 300_000, generation = 1))
        assertNull(ReminderOccurrencePolicy.snooze(done, 300_000, generation = 0))
    }

    // ── 已完成 ──

    @Test fun doneClosesTheOccurrenceAndClearsThePendingSnooze() {
        val now = 100_000L
        val before = occurrence(state = OccurrenceState.Snoozed, generation = 2, snoozeUntilMs = 300_000, updatedAtMs = 50_000)
        val after = ReminderOccurrencePolicy.done(before, now, generation = 2)!!

        assertEquals(OccurrenceState.Done, after.state)
        assertNull(after.snoozeUntilMs)
        assertEquals(ReminderOccurrencePolicy.ACTION_DONE, after.handledAction)
        assertEquals(now, after.handledAtMs)
        assertEquals(2, after.handledAtGeneration)
        // occurrence 自己的 generation 不变(只记录这次令牌的代号)。
        assertEquals(2, after.generation)
        assertEquals(now, after.updatedAtMs)
        assertEquals("开会前准备材料", after.baseReminderText)
    }

    @Test fun doneAcceptsAnOlderGenerationTokenBecauseDoneWins() {
        val now = 100_000L
        val snoozedGen2 = occurrence(state = OccurrenceState.Snoozed, generation = 2, snoozeUntilMs = 300_000)
        // 旧通知(gen 0 / gen 1)上的「已完成」在推迟之后才点到:仍然认,直接把这次提醒关掉。
        for (token in listOf(0, 1, 2)) {
            val after = ReminderOccurrencePolicy.done(snoozedGen2, now, generation = token)!!
            assertEquals(OccurrenceState.Done, after.state)
            assertNull(after.snoozeUntilMs)
            assertEquals(token, after.handledAtGeneration)
            assertEquals(2, after.generation)
        }
    }

    @Test fun doneRejectsAFutureOrNegativeGenerationToken() {
        val before = occurrence(state = OccurrenceState.Delivered, generation = 1)
        assertNull(ReminderOccurrencePolicy.done(before, 100_000, generation = 2))
        assertNull(ReminderOccurrencePolicy.done(before, 100_000, generation = -1))
    }

    @Test fun doneIsIdempotentOnceAlreadyDone() {
        val done = occurrence(state = OccurrenceState.Done, generation = 1, handledAction = "done", handledAtMs = 50_000)
        assertNull(ReminderOccurrencePolicy.done(done, 100_000, generation = 1))
        assertNull(ReminderOccurrencePolicy.done(done, 100_000, generation = 0))
        // 已 Done 时甚至旧代令牌也无需再改;重复回放不产生新状态。
        assertNull(ReminderOccurrencePolicy.done(done, 100_000, generation = 2))
    }

    // ── 去做(打开) ──

    @Test fun openRecordsHandledActionWithoutChangingState() {
        val now = 100_000L
        val before = occurrence(state = OccurrenceState.Delivered, generation = 1)
        val after = ReminderOccurrencePolicy.open(before, now, generation = 1)!!

        assertEquals(OccurrenceState.Delivered, after.state)
        assertEquals(ReminderOccurrencePolicy.ACTION_OPEN, after.handledAction)
        assertEquals(now, after.handledAtMs)
        assertEquals(1, after.handledAtGeneration)
        assertEquals(now, after.updatedAtMs)
        assertEquals(before.baseReminderText, after.baseReminderText)
        assertEquals(before.linkGoal, after.linkGoal)

        // 重复点开:状态仍不变,只是再次记下时间。
        val again = ReminderOccurrencePolicy.open(after, now + 5_000, generation = 1)!!
        assertEquals(OccurrenceState.Delivered, again.state)
        assertEquals(ReminderOccurrencePolicy.ACTION_OPEN, again.handledAction)
        assertEquals(now + 5_000, again.handledAtMs)
    }

    @Test fun openIgnoresDoneOccurrencesAndFutureTokens() {
        val done = occurrence(state = OccurrenceState.Done, generation = 0, handledAction = "done")
        assertNull(ReminderOccurrencePolicy.open(done, 100_000, generation = 0))
        val deliveredGen1 = occurrence(state = OccurrenceState.Delivered, generation = 1)
        assertNull(ReminderOccurrencePolicy.open(deliveredGen1, 100_000, generation = 2))
        // 旧通知(旧代令牌)点开仍可打开;状态不变。
        assertEquals(OccurrenceState.Delivered, ReminderOccurrencePolicy.open(deliveredGen1, 100_000, generation = 0)!!.state)
    }

    // ── 接收器薄壳依赖的账本行为 ──

    @Test fun replayedBroadcastTokensAreIdempotentInTheLedger() {
        val file = tempFile()
        val store = ReminderOccurrences(file)
        val now = 100_000L
        store.put(occurrence())
        store.put(occurrence(key = "other:2000", triggerId = "other", state = OccurrenceState.Delivered))

        // 第一次「推迟 15 分钟」:先落盘。
        val snoozed = store.update("plan-a:1000") { ReminderOccurrencePolicy.snooze(it, now, generation = 0) }
        assertEquals(1, snoozed!!.generation)
        assertEquals(now + ReminderOccurrencePolicy.SNOOZE_MS, snoozed.snoozeUntilMs)

        // 同一条推迟广播重放:令牌 generation=0 已不是当前代,忽略,不把推迟时间重新往后推。
        val replay = store.update("plan-a:1000") { ReminderOccurrencePolicy.snooze(it, now + 5_000, generation = 0) }
        assertNull(replay)
        assertEquals(now + ReminderOccurrencePolicy.SNOOZE_MS, ReminderOccurrences(file).get("plan-a:1000")!!.snoozeUntilMs)

        // 到点前 dueSnoozes 不包含它,到点那一刻才包含。
        assertTrue(store.dueSnoozes(now + ReminderOccurrencePolicy.SNOOZE_MS - 1).isEmpty())
        assertEquals(listOf("plan-a:1000"), store.dueSnoozes(now + ReminderOccurrencePolicy.SNOOZE_MS).map { it.key })

        // 到点前点了「已完成」(旧代令牌 gen 0 仍接受):Done,清掉延迟唤醒,不动别的 occurrence。
        val done = store.update("plan-a:1000") { ReminderOccurrencePolicy.done(it, now + 10_000, generation = 0) }
        assertEquals(OccurrenceState.Done, done!!.state)
        assertNull(done.snoozeUntilMs)
        assertEquals(0, done.handledAtGeneration)
        assertNull(store.nextSnoozeAt())
        assertTrue(store.dueSnoozes(now + ReminderOccurrencePolicy.SNOOZE_MS).isEmpty())
        assertEquals(OccurrenceState.Delivered, store.get("other:2000")!!.state)
        assertFalse(store.all().any { it.triggerId == "other" && it.state == OccurrenceState.Done })

        // Done 之后再点推迟或完成都忽略;新实例读回仍是 Done。
        assertNull(store.update("plan-a:1000") { ReminderOccurrencePolicy.snooze(it, now + 20_000, generation = 1) })
        assertNull(store.update("plan-a:1000") { ReminderOccurrencePolicy.done(it, now + 20_000, generation = 1) })
        assertEquals(OccurrenceState.Done, ReminderOccurrences(file).get("plan-a:1000")!!.state)
    }

    @Test fun unknownKeyIsIgnoredWithoutCreatingAnEntry() {
        val file = tempFile()
        val store = ReminderOccurrences(file)
        store.put(occurrence())
        assertNull(store.update("missing:1") { ReminderOccurrencePolicy.snooze(it, 100_000, generation = 0) })
        assertNull(store.update("missing:1") { ReminderOccurrencePolicy.done(it, 100_000, generation = 0) })
        assertEquals(listOf("plan-a:1000"), store.all().map { it.key })
    }

    @Test fun snoozeSurvivesRestartAndDoneStaysDone() {
        val file = tempFile()
        val now = 100_000L
        ReminderOccurrences(file).apply {
            put(occurrence())
            update("plan-a:1000") { ReminderOccurrencePolicy.snooze(it, now, generation = 0) }
        }
        // 进程重启后账本仍记得 Snoozed 的新代与推迟时间。
        val reopened = ReminderOccurrences(file).get("plan-a:1000")!!
        assertEquals(OccurrenceState.Snoozed, reopened.state)
        assertEquals(1, reopened.generation)
        assertEquals(now + ReminderOccurrencePolicy.SNOOZE_MS, reopened.snoozeUntilMs)
        assertEquals(listOf("plan-a:1000"), ReminderOccurrences(file).dueSnoozes(now + ReminderOccurrencePolicy.SNOOZE_MS).map { it.key })
    }
}
