package com.wangzan101.mika.task

import com.wangzan101.mika.core.trigger.ReminderContext
import com.wangzan101.mika.core.trigger.ReminderLaunch
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 单次提醒账本 `reminder-occurrences.json`:原子读写、幂等、重启纠正、推迟与清理。纯 JVM,不需要安卓运行时。 */
class ReminderOccurrencesTest {
    private val day = 24L * 60 * 60 * 1000

    private fun newFile(): File =
        Files.createTempDirectory("reminder-occurrences").resolve("reminder-occurrences.json").toFile()

    private fun sample(
        key: String,
        triggerId: String = key.substringBefore(':'),
        state: OccurrenceState = OccurrenceState.Delivered,
        generation: Int = 0,
        snoozeUntilMs: Long? = null,
        deliveredAtMs: Long? = null,
        handledAtMs: Long? = null,
        handledAction: String? = null,
        handledAtGeneration: Int? = null,
        updatedAtMs: Long = 1_000L,
        context: ReminderContext = ReminderContext.None,
        launch: ReminderLaunch = ReminderLaunch.OpenPlan,
        linkGoal: String? = null,
        baseReminderText: String = "该喝水了",
    ) = ReminderOccurrence(
        key = key, triggerId = triggerId, threadId = "thread-1", baseReminderText = baseReminderText,
        context = context, linkGoal = linkGoal, launch = launch, state = state, generation = generation,
        snoozeUntilMs = snoozeUntilMs, deliveredAtMs = deliveredAtMs, handledAtMs = handledAtMs,
        handledAction = handledAction, handledAtGeneration = handledAtGeneration, updatedAtMs = updatedAtMs,
    )

    @Test fun occurrencesRoundTripThroughAnAtomicReplacement() {
        val file = newFile()
        val store = ReminderOccurrences(file)
        val first = sample(
            "plan-a:1000", state = OccurrenceState.Delivered, generation = 2, deliveredAtMs = 1_000,
            updatedAtMs = 1_000, context = ReminderContext.TodayAgenda, launch = ReminderLaunch.RunLinkedTask,
            linkGoal = "把报告写完", handledAction = "snooze", handledAtMs = 900, handledAtGeneration = 1,
        )
        val second = sample("plan-b:2000", state = OccurrenceState.Snoozed, snoozeUntilMs = 5_000, updatedAtMs = 2_000)
        store.put(first)
        store.put(second)

        assertEquals(listOf(first, second), ReminderOccurrences(file).all())
        assertTrue(file.isFile)
        // 原子替换后不留临时文件。
        assertFalse(File(file.parentFile, file.name + ".tmp").exists())
        assertEquals(first, ReminderOccurrences(file).get(first.key))
    }

    @Test fun putReplacesByIdempotentKey() {
        val file = newFile()
        val store = ReminderOccurrences(file)
        val original = sample("plan-a:1000")
        store.put(original)
        val snoozed = original.copy(
            state = OccurrenceState.Snoozed, generation = 1, snoozeUntilMs = 16_000,
            handledAction = "snooze", handledAtMs = 1_000, handledAtGeneration = 0, updatedAtMs = 1_000,
        )
        store.put(snoozed)

        val reopened = ReminderOccurrences(file)
        assertEquals(1, reopened.all().size)
        assertEquals(snoozed, reopened.get(original.key))
    }

    @Test fun restartedDeliveryBecomesUnknownWithoutBeingRetried() {
        val file = newFile()
        ReminderOccurrences(file).put(
            sample("plan-a:1000", state = OccurrenceState.Delivering, updatedAtMs = 1_000, baseReminderText = "交水费"),
        )

        // 模拟进程在发通知途中被杀:新实例加载时把它记成 Unknown(不重复通知),并写回盘上。
        val loaded = ReminderOccurrences(file).get("plan-a:1000")
        assertNotNull(loaded)
        assertEquals(OccurrenceState.Unknown, loaded!!.state)
        assertEquals(1_000L, loaded.updatedAtMs)
        assertEquals("交水费", loaded.baseReminderText)
        assertTrue(file.readText().contains("Unknown"))
        assertTrue(file.readText().contains("交水费"))

        // 再读一次仍是 Unknown,不回退成 Delivering,也不会重新通知。
        assertEquals(OccurrenceState.Unknown, ReminderOccurrences(file).get("plan-a:1000")!!.state)
    }

    @Test fun corruptLedgerIsQuarantinedAndTreatedAsEmpty() {
        val file = newFile()
        file.writeText("not json at all")
        val store = ReminderOccurrences(file)

        assertTrue(store.all().isEmpty())
        assertEquals(1, file.corruptCopies().size)
        assertTrue(store.all().isEmpty())

        // 坏文件隔离后账本还能继续用。
        val fresh = sample("plan-a:1000")
        store.put(fresh)
        assertEquals(listOf(fresh), ReminderOccurrences(file).all())
    }

    @Test fun unknownEnumValuesFallBackToDefaultsWithoutQuarantine() {
        val file = newFile()
        val value = sample(
            "plan-a:1000", state = OccurrenceState.Delivered, context = ReminderContext.TodayAgenda,
            launch = ReminderLaunch.RunLinkedTask, linkGoal = "整理报告",
        )
        ReminderOccurrences(file).put(value)
        // 模拟更新版本写入了这个版本不认识的枚举值:不认识的状态收成默认(Delivering→加载纠正为 Unknown),
        // 上下文/启动方式回落默认,不把整本账隔离掉。
        file.writeText(
            file.readText()
                .replace("\"Delivered\"", "\"FutureState\"")
                .replace("\"TodayAgenda\"", "\"FutureContext\"")
                .replace("\"RunLinkedTask\"", "\"FutureLaunch\""),
        )

        val loaded = ReminderOccurrences(file).get(value.key)!!
        assertEquals(ReminderContext.None, loaded.context)
        assertEquals(ReminderLaunch.OpenPlan, loaded.launch)
        assertEquals("整理报告", loaded.linkGoal)
        assertEquals(OccurrenceState.Unknown, loaded.state)
        assertTrue(file.corruptCopies().isEmpty())
    }

    @Test fun dueSnoozesOnlyReturnsDueSnoozedOccurrencesInOrder() {
        val file = newFile()
        val store = ReminderOccurrences(file)
        store.put(sample("a:1", state = OccurrenceState.Snoozed, snoozeUntilMs = 10_000, updatedAtMs = 1))
        store.put(sample("b:1", state = OccurrenceState.Snoozed, snoozeUntilMs = 9_000, updatedAtMs = 2))
        store.put(sample("c:1", state = OccurrenceState.Snoozed, snoozeUntilMs = 10_001, updatedAtMs = 3))
        store.put(sample("d:1", state = OccurrenceState.Delivered, snoozeUntilMs = 1, updatedAtMs = 4))
        store.put(sample("e:1", state = OccurrenceState.Snoozed, snoozeUntilMs = null, updatedAtMs = 5))

        assertEquals(listOf("b:1", "a:1"), store.dueSnoozes(10_000).map { it.key })
        assertTrue(store.dueSnoozes(8_999).isEmpty())
        assertEquals(listOf("b:1", "a:1", "c:1"), store.dueSnoozes(20_000).map { it.key })
    }

    @Test fun nextSnoozeAtIsTheEarliestPendingSnooze() {
        val file = newFile()
        val store = ReminderOccurrences(file)
        assertNull(store.nextSnoozeAt())

        store.put(sample("a:1", state = OccurrenceState.Snoozed, snoozeUntilMs = 10_000))
        store.put(sample("b:1", state = OccurrenceState.Snoozed, snoozeUntilMs = 4_000))
        store.put(sample("c:1", state = OccurrenceState.Snoozed, snoozeUntilMs = null))
        store.put(sample("d:1", state = OccurrenceState.Delivered, snoozeUntilMs = 1))

        assertEquals(4_000L, store.nextSnoozeAt())
    }

    @Test fun pruneDropsExpiredTerminalEntriesButKeepsFreshOnesAndPendingSnoozes() {
        val now = 100 * day
        val file = newFile()
        val store = ReminderOccurrences(file)
        store.put(sample("old-done:1", state = OccurrenceState.Done, updatedAtMs = now - 8 * day))
        store.put(sample("fresh-done:1", state = OccurrenceState.Done, updatedAtMs = now - 6 * day))
        store.put(sample("old-delivered:1", state = OccurrenceState.Delivered, updatedAtMs = now - 8 * day))
        store.put(sample("old-unknown:1", state = OccurrenceState.Unknown, updatedAtMs = now - 8 * day))
        store.put(sample("fresh-failed:1", state = OccurrenceState.Failed, updatedAtMs = now - day))
        store.put(
            sample("old-snoozed:1", state = OccurrenceState.Snoozed, snoozeUntilMs = now - 8 * day, updatedAtMs = now - 8 * day),
        )
        store.put(sample("just-expired:1", state = OccurrenceState.Done, updatedAtMs = now - 7 * day - 1))

        store.prune(now)

        val kept = ReminderOccurrences(file).all().map { it.key }.toSet()
        assertEquals(setOf("fresh-done:1", "fresh-failed:1", "old-snoozed:1"), kept)
        // 保留期内的 Done 幂等键还在:迟到的「已完成」广播仍能识别。
        assertNotNull(ReminderOccurrences(file).get("fresh-done:1"))
        assertNull(ReminderOccurrences(file).get("old-done:1"))
    }

    @Test fun pruneKeepsOnlyTheNewestTerminalEntriesPerTrigger() {
        val now = 100 * day
        val file = newFile()
        val store = ReminderOccurrences(file)
        for (i in 0 until 205) {
            store.put(sample("bulk:$i", triggerId = "bulk", state = OccurrenceState.Done, updatedAtMs = now - i))
        }
        store.put(sample("other:1", triggerId = "other", state = OccurrenceState.Done, updatedAtMs = now))

        store.prune(now)

        val kept = ReminderOccurrences(file).all().filter { it.triggerId == "bulk" }
        assertEquals(ReminderOccurrences.MAX_TERMINAL_PER_TRIGGER, kept.size)
        assertNotNull(ReminderOccurrences(file).get("bulk:199"))
        assertNull(ReminderOccurrences(file).get("bulk:200"))
        assertNull(ReminderOccurrences(file).get("bulk:204"))
        assertNotNull(ReminderOccurrences(file).get("other:1"))
    }

    @Test fun cancelForTriggerRemovesOnlyUntriggeredSnoozesOfThatTrigger() {
        val now = 10_000L
        val file = newFile()
        val store = ReminderOccurrences(file)
        store.put(sample("p1:1", triggerId = "p1", state = OccurrenceState.Snoozed, snoozeUntilMs = now - 1))
        store.put(sample("p1:2", triggerId = "p1", state = OccurrenceState.Delivered))
        store.put(sample("p1:3", triggerId = "p1", state = OccurrenceState.Done))
        store.put(sample("p1:4", triggerId = "p1", state = OccurrenceState.Snoozed, snoozeUntilMs = now + 60_000))
        store.put(sample("p2:1", triggerId = "p2", state = OccurrenceState.Snoozed, snoozeUntilMs = now + 60_000))

        store.cancelForTrigger("p1", now)

        val kept = ReminderOccurrences(file).all().map { it.key }.toSet()
        assertEquals(setOf("p1:2", "p1:3", "p2:1"), kept)
        assertEquals(listOf("p2:1"), store.dueSnoozes(Long.MAX_VALUE).map { it.key })
    }

    @Test fun updateIsAnAtomicReadModifyWrite() {
        val file = newFile()
        val store = ReminderOccurrences(file)
        val original = sample("plan-a:1000", state = OccurrenceState.Delivered)
        store.put(original)

        val done = store.update(original.key) {
            it.copy(state = OccurrenceState.Done, handledAction = "done", handledAtMs = 5_000, updatedAtMs = 5_000)
        }
        assertNotNull(done)
        assertEquals(OccurrenceState.Done, done!!.state)
        assertEquals(done, ReminderOccurrences(file).get(original.key))

        // 不存在的 key、transform 决定忽略:都不写盘、不改已有条目。
        assertNull(store.update("missing:1") { it.copy(state = OccurrenceState.Done) })
        assertNull(store.update(original.key) { null })
        assertEquals(done, ReminderOccurrences(file).get(original.key))
    }

    @Test fun removeDeletesOnlyThatOccurrence() {
        val file = newFile()
        val store = ReminderOccurrences(file)
        store.put(sample("a:1"))
        store.put(sample("b:1"))
        store.remove("a:1")
        assertNull(store.get("a:1"))
        assertEquals(listOf("b:1"), ReminderOccurrences(file).all().map { it.key })
        store.remove("missing")
        assertEquals(listOf("b:1"), ReminderOccurrences(file).all().map { it.key })
    }
}
