package com.wangzan101.mika.work.ui

import androidx.compose.runtime.saveable.SaverScope
import com.wangzan101.mika.core.agent.FailKind
import com.wangzan101.mika.core.agent.GateReason
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.cap.calendar.CalendarInstance
import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.work.HandoverResult
import com.wangzan101.mika.work.WorkThread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * 干事区的纯逻辑:任务分组(在办/排队/完成)、首页数据分区(在办/排队/最近完成/最近线程/提醒排序)、
 * 「交给干事」结果到界面动作的映射、只读日历的按日分组和月份窗口、界面状态切换。不依赖 Compose 运行时。
 */
class WorkStateTest {
    private fun row(
        threadId: String,
        state: TaskState,
        queued: Boolean = false,
        runId: String? = null,
        goal: String = threadId,
    ) = WorkRunRow(threadId = threadId, runKey = "key-$threadId", goal = goal, state = state, queued = queued, runId = runId)

    private fun plan(
        id: String,
        nextAtMs: Long,
        reminder: String? = "提醒 $id",
        enabled: Boolean = true,
        goal: String = "goal-$id",
    ) = TriggerDefinition(id = id, threadId = "t-$id", goal = goal, nextAtMs = nextAtMs, enabled = enabled, reminderText = reminder)

    @Test fun taskGroupsCoverActiveQueuedAndDone() {
        // 在办:干活中、刚建好、等条件(可继续)、等你回答/确认/接管
        assertEquals(WorkTaskGroup.Active, workTaskGroup(TaskState.Running(1, "做第 1 步"), queued = false))
        assertEquals(WorkTaskGroup.Active, workTaskGroup(TaskState.Idle, queued = false))
        assertEquals(WorkTaskGroup.Active, workTaskGroup(TaskState.Held(GateReason("moved", resumable = true)), queued = false))
        assertEquals(WorkTaskGroup.Active, workTaskGroup(TaskState.WaitingInput("问一下"), queued = false))
        assertEquals(WorkTaskGroup.Active, workTaskGroup(TaskState.WaitingTakeover("r", "m"), queued = false))
        // 排队:任务中心标了排队,或状态里是排队原因(位置前面的任务还没开跑)
        assertEquals(WorkTaskGroup.Queued, workTaskGroup(TaskState.Held(GateReason.queued("前面还有 1 件")), queued = false))
        assertEquals(WorkTaskGroup.Queued, workTaskGroup(TaskState.Running(1, "x"), queued = true))
        // 完成:三种终态
        assertEquals(WorkTaskGroup.Done, workTaskGroup(TaskState.Succeeded("办好了"), queued = false))
        assertEquals(WorkTaskGroup.Done, workTaskGroup(TaskState.Failed("没办成", FailKind.GaveUp), queued = false))
        assertEquals(WorkTaskGroup.Done, workTaskGroup(TaskState.Cancelled, queued = false))
    }

    @Test fun runRowActionsFollowState() {
        val running = row("a", TaskState.Running(1, "x"))
        assertEquals(WorkTaskGroup.Active, running.group)
        assertTrue(running.canStop)
        assertFalse(running.canResume)
        assertFalse(running.needsYou)

        val moved = row("b", TaskState.Held(GateReason("moved", resumable = true)))
        assertTrue(moved.canStop)
        assertTrue(moved.canResume)
        assertFalse(moved.needsYou)

        val queued = row("c", TaskState.Held(GateReason.queued("排队")), queued = true)
        assertEquals(WorkTaskGroup.Queued, queued.group)
        assertTrue(queued.canStop)
        assertFalse(queued.canResume)

        val waiting = row("d", TaskState.WaitingInput("要选一个"))
        assertTrue(waiting.needsYou)
        assertTrue(waiting.canStop)

        val done = row("e", TaskState.Succeeded("好了"), runId = "run-1")
        assertEquals(WorkTaskGroup.Done, done.group)
        assertFalse(done.canStop)
        assertFalse(done.canResume)
        assertEquals("run-1", done.runId)
    }

    @Test fun upcomingRemindersOnlyEnabledSortedAndLimited() {
        val plans = listOf(
            plan("late", 300),
            plan("mid", 200),
            plan("early", 100),
            plan("off", 50, enabled = false),
            plan("task", 10, reminder = null),
            plan("blank", 5, reminder = "  "),
        )
        assertEquals(listOf("early", "mid", "late"), upcomingReminders(plans, limit = 5).map { it.id })
        assertEquals(listOf("early", "mid"), upcomingReminders(plans, limit = 2).map { it.id })
        assertTrue(upcomingReminders(emptyList()).isEmpty())
        // 默认只取最近 3 条
        val many = (1..6).map { plan("p$it", it * 100L) }
        assertEquals(listOf("p1", "p2", "p3"), upcomingReminders(many).map { it.id })
    }

    @Test fun homeDataSplitsSectionsAndSkipsThreadsWithRuns() {
        val runs = listOf(
            row("active", TaskState.Running(1, "做")),
            row("queued", TaskState.Held(GateReason.queued("排队"))),
            row("done", TaskState.Succeeded("好了"), runId = "run-done"),
        )
        val threads = listOf(
            WorkThread("active", "在办线程", 1000),
            WorkThread("queued", "排队线程", 900),
            WorkThread("done", "刚完成线程", 800),
            WorkThread("d", "最近 D", 700),
            WorkThread("e", "最近 E", 600),
            WorkThread("f", "最近 F", 500),
            WorkThread("older", "更早", 400),
        )
        val reminders = listOf(plan("r2", 200), plan("r1", 100), plan("r3", 300), plan("r4", 400))
        val home = workHomeData(runs, threads, reminders, recentLimit = 3, reminderLimit = 3)
        // 在办 / 排队 / 完成 各归各位,顺序保持任务中心给的顺序
        assertEquals(listOf("active"), home.active.map { it.threadId })
        assertEquals(listOf("queued"), home.queued.map { it.threadId })
        assertEquals(listOf("done"), home.done.map { it.threadId })
        // 有任务(在办/排队/终态)的线程不重复出现在「最近完成」的线程里;线程按更新时间倒序,最多 recentLimit 条
        assertEquals(listOf("d", "e", "f"), home.recentThreads.map { it.id })
        // 提醒按下次时间从近到远,最多 reminderLimit 条
        assertEquals(listOf("r1", "r2", "r3"), home.reminders.map { it.id })
    }

    @Test fun homeDataEmpty() {
        val home = workHomeData(emptyList(), emptyList(), emptyList())
        assertTrue(home.active.isEmpty())
        assertTrue(home.queued.isEmpty())
        assertTrue(home.done.isEmpty())
        assertTrue(home.recentThreads.isEmpty())
        assertTrue(home.reminders.isEmpty())
    }

    @Test fun handedOverOutcomesMapToUiActions() {
        assertEquals(
            WorkSendOutcome.OpenThread("w1"),
            workSendOutcome(HandoverResult.Dispatched("w1")),
        )
        assertEquals(
            WorkSendOutcome.OpenThread("w1", duplicate = true),
            workSendOutcome(HandoverResult.Duplicate("w1")),
        )
        val reminder = workSendOutcome(HandoverResult.ReminderScheduled("w2", "trigger-1")) as WorkSendOutcome.OpenThread
        assertEquals("w2", reminder.threadId)
        assertTrue(reminder.reminder)
        assertFalse(reminder.duplicate)
        assertEquals(WorkSendOutcome.Failed("没配模型"), workSendOutcome(HandoverResult.Failed("没配模型")))
    }

    @Test fun calendarGroupsEventsByLocalDayWithAllDayInUtc() {
        val zone = ZoneId.of("Asia/Shanghai")
        fun timed(id: Long, iso: String) = CalendarInstance(
            eventId = id, calendarId = 1L,
            beginMs = Instant.parse(iso).toEpochMilli(), endMs = Instant.parse(iso).toEpochMilli() + 3_600_000L,
            allDay = false, title = "event-$id", location = null, description = null, calendarDisplayName = null,
        )
        val events = listOf(
            timed(1, "2026-12-23T02:00:00Z"), // 上海 12-23 10:00
            timed(2, "2026-12-24T01:00:00Z"), // 上海 12-24 09:00
            timed(3, "2026-12-22T15:30:00Z"), // 上海 12-22 23:30
            // 全天事件按 UTC 日期:12-23 00:00Z 是上海 12-23 08:00,但仍归 12-23
            CalendarInstance(
                eventId = 4, calendarId = 1L,
                beginMs = Instant.parse("2026-12-23T00:00:00Z").toEpochMilli(),
                endMs = Instant.parse("2026-12-24T00:00:00Z").toEpochMilli(),
                allDay = true, title = "all-day", location = null, description = null, calendarDisplayName = null,
            ),
        )
        val groups = calendarDayGroups(events, zone)
        assertEquals(listOf(LocalDate.of(2026, 12, 22), LocalDate.of(2026, 12, 23), LocalDate.of(2026, 12, 24)), groups.map { it.first })
        assertEquals(listOf(3L), groups[0].second.map { it.eventId })
        assertEquals(listOf(1L, 4L), groups[1].second.map { it.eventId })
        assertEquals(listOf(2L), groups[2].second.map { it.eventId })
        assertTrue(calendarDayGroups(emptyList(), zone).isEmpty())
    }

    @Test fun monthRangeCoversWholeMonth() {
        assertEquals("2026-02-01" to "2026-02-28", monthRange(YearMonth.of(2026, 2)))
        assertEquals("2024-02-01" to "2024-02-29", monthRange(YearMonth.of(2024, 2)))
        assertEquals("2026-12-01" to "2026-12-31", monthRange(YearMonth.of(2026, 12)))
    }

    @Test fun workUiStateTracksThreadCalendarAndToday() {
        val state = WorkUiState()
        assertNull(state.threadId)
        assertFalse(state.calendar)
        assertFalse(state.showingDetail)

        state.openThread("thread-1")
        assertEquals("thread-1", state.threadId)
        assertFalse(state.calendar)
        assertTrue(state.showingDetail)

        state.openCalendar()
        assertNull(state.threadId)
        assertTrue(state.calendar)
        assertTrue(state.showingDetail)

        state.openThread("thread-2")
        assertEquals("thread-2", state.threadId)
        assertFalse("开线程详情会关掉日历", state.calendar)

        state.openToday()
        assertNull(state.threadId)
        assertFalse(state.calendar)
        assertFalse(state.showingDetail)

        state.openCalendar()
        state.closeDetail()
        assertFalse(state.showingDetail)
    }

    @Test fun workUiStateSurvivesSaveRestore() {
        val scope = object : SaverScope {
            override fun canBeSaved(value: Any): Boolean = true
        }
        val saver = WorkUiState.Saver
        val threadState = WorkUiState(threadId = "thread-9")
        val savedThread = with(saver) { with(scope) { save(threadState) } }
        val restoredThread = saver.restore(checkNotNull(savedThread))
        assertEquals("thread-9", restoredThread?.threadId)
        assertEquals(false, restoredThread?.calendar)

        val calendarState = WorkUiState(calendar = true)
        val savedCalendar = with(saver) { with(scope) { save(calendarState) } }
        val restoredCalendar = saver.restore(checkNotNull(savedCalendar))
        assertTrue(restoredCalendar?.calendar == true)
        assertNull(restoredCalendar?.threadId)
    }
}
