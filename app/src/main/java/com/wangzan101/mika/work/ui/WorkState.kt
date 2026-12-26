package com.wangzan101.mika.work.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.wangzan101.mika.chat.ConversationStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.cap.calendar.CalendarInstance
import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.work.HandoverResult
import com.wangzan101.mika.work.WorkCenter
import com.wangzan101.mika.work.WorkThread
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

/** 干事首页里任务的三个去向:在办、排队、最近完成。 */
enum class WorkTaskGroup { Active, Queued, Done }

/**
 * 一条任务归到哪一组:排队看任务中心给的排队标记(或状态里的排队原因),终态算完成,其余都算在办。
 * 还没拿到状态的 Idle 按在办(马上会进 Preparing/Queued,不闪一下「完成」)。
 */
fun workTaskGroup(state: TaskState, queued: Boolean): WorkTaskGroup = when {
    queued || (state is TaskState.Held && state.reason.queued) -> WorkTaskGroup.Queued
    state is TaskState.Succeeded || state is TaskState.Failed || state is TaskState.Cancelled -> WorkTaskGroup.Done
    else -> WorkTaskGroup.Active
}

/** 一条任务在界面上的样子;从 TaskRun 取出来,不持有它,方便单测分组、排序和动作。 */
data class WorkRunRow(
    val threadId: String,
    val runKey: String,
    val goal: String,
    val state: TaskState,
    val queued: Boolean,
    val runId: String?,
) {
    val group: WorkTaskGroup get() = workTaskGroup(state, queued)
    /** 在办或排队时能停;已完成的不再给停止。 */
    val canStop: Boolean get() = group != WorkTaskGroup.Done
    /** 被挪走、等条件时能继续。 */
    val canResume: Boolean get() = state is TaskState.Held && state.reason.resumable
    /** 等你回答、确认或接管。 */
    val needsYou: Boolean
        get() = state is TaskState.WaitingTakeover || state is TaskState.WaitingInput || state is TaskState.WaitingConfirmation
}

/** 即将到来的提醒:只看开着的固定提醒,按下次时间从近到远,最多 [limit] 条。 */
fun upcomingReminders(plans: List<TriggerDefinition>, limit: Int = 3): List<TriggerDefinition> =
    plans.asSequence()
        .filter { !it.reminderText.isNullOrBlank() && it.enabled }
        .sortedBy { it.nextAtMs }
        .take(limit)
        .toList()

/** 干事首页要显示的东西:在办、排队、最近完成(还在任务中心的终态)、最近有动静的干事对话、即将到来的提醒。 */
data class WorkHomeData(
    val active: List<WorkRunRow>,
    val queued: List<WorkRunRow>,
    val done: List<WorkRunRow>,
    val recentThreads: List<WorkThread>,
    val reminders: List<TriggerDefinition>,
)

/**
 * 从任务中心的 runs 和 work 线程列表算出首页各分区。
 * 有在办/排队/终态任务的线程不放进 [WorkHomeData.recentThreads](任务本身已经在上面列了);
 * 最近完成先看在任务中心里的终态任务,线程列表只补那些没有任务的最近对话。
 */
fun workHomeData(
    runs: List<WorkRunRow>,
    threads: List<WorkThread>,
    plans: List<TriggerDefinition>,
    recentLimit: Int = 3,
    reminderLimit: Int = 3,
): WorkHomeData {
    val busy = runs.filter { it.group != WorkTaskGroup.Done }.map { it.threadId }.toSet()
    val doneIds = runs.filter { it.group == WorkTaskGroup.Done }.map { it.threadId }.toSet()
    val recent = threads.asSequence()
        .filter { it.id !in busy && it.id !in doneIds }
        .sortedByDescending { it.updatedAtMs }
        .take(recentLimit)
        .toList()
    return WorkHomeData(
        active = runs.filter { it.group == WorkTaskGroup.Active },
        queued = runs.filter { it.group == WorkTaskGroup.Queued },
        done = runs.filter { it.group == WorkTaskGroup.Done },
        recentThreads = recent,
        reminders = upcomingReminders(plans, reminderLimit),
    )
}

/** 一次「交给干事」/干事里发消息的结果落到界面上的动作:打开哪个 work 线程,或失败原因。 */
sealed interface WorkSendOutcome {
    data class OpenThread(val threadId: String, val reminder: Boolean = false, val duplicate: Boolean = false) : WorkSendOutcome
    data class Failed(val reason: String) : WorkSendOutcome
}

/** 把核心结果映射成界面动作:派出去/查重/设为提醒都打开对应 work 线程,失败留给面板或提示。 */
fun workSendOutcome(result: HandoverResult): WorkSendOutcome = when (result) {
    is HandoverResult.Dispatched -> WorkSendOutcome.OpenThread(result.workThreadId)
    is HandoverResult.Duplicate -> WorkSendOutcome.OpenThread(result.workThreadId, duplicate = true)
    is HandoverResult.ReminderScheduled -> WorkSendOutcome.OpenThread(result.workThreadId, reminder = true)
    is HandoverResult.Failed -> WorkSendOutcome.Failed(result.reason)
}

/**
 * 干事区的界面状态:正在看哪个 work 线程(详情)、是否在看只读日历。
 * 由 MainActivity 用 [rememberWorkUiState] 持有并传给 WorkScreen;从通知/交给干事进来时也是改它。
 * 手机/平板共用:平板上它决定右侧详情,手机上它决定 WorkScreen 内部显示首页还是子页。
 */
@Stable
class WorkUiState(threadId: String? = null, calendar: Boolean = false) {
    var threadId by mutableStateOf(threadId)
    var calendar by mutableStateOf(calendar)

    /** 正在看详情或日历:手机底部 Tab 要隐藏,侧栏里「今天」不再选中。 */
    val showingDetail: Boolean get() = threadId != null || calendar

    fun openThread(id: String) {
        threadId = id
        calendar = false
    }

    fun openCalendar() {
        threadId = null
        calendar = true
    }

    fun openToday() {
        threadId = null
        calendar = false
    }

    /** 关掉线程详情或日历,回到「今天」首页。 */
    fun closeDetail() = openToday()

    companion object {
        private const val CALENDAR_MARK = "calendar"

        val Saver: Saver<WorkUiState, ArrayList<String>> = Saver(
            save = { state -> ArrayList(listOfNotNull(state.threadId, CALENDAR_MARK.takeIf { state.calendar })) },
            restore = { saved ->
                if (CALENDAR_MARK in saved) WorkUiState(calendar = true) else WorkUiState(threadId = saved.firstOrNull())
            },
        )
    }
}

@Composable
fun rememberWorkUiState(): WorkUiState = rememberSaveable(saver = WorkUiState.Saver) { WorkUiState() }

/** 最近一次读到的干事线程(切区/重进页面时先用这份,IO 读完再换掉,避免「还没有干事对话」闪一下)。 */
@Volatile
private var cachedWorkThreads: List<WorkThread> = emptyList()

/**
 * work 对话线程列表:进入页面、ConversationStore 有写入(新线程/新一轮/改标题)时在 IO 上重读。
 * 读的是 WorkCenter.threads(只含 work 区);[refresh] 由调用方在本地新建线程后自增。
 */
@Composable
internal fun rememberWorkThreads(center: WorkCenter, refresh: Int = 0): List<WorkThread> {
    val context = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    // 每次重新进入组合(例如从 Plans 返回)也重读一次
    LaunchedEffect(center) { revision++ }
    LaunchedEffect(center, context) {
        ConversationStore.shared(context).changes.collect { revision++ }
    }
    val loaded by produceState(initialValue = cachedWorkThreads, center, revision, refresh) {
        val list = withContext(Dispatchers.IO) {
            runCatching { center.threads.list() }.getOrDefault(emptyList())
        }
        cachedWorkThreads = list
        value = list
    }
    return loaded
}

/** 任务中心此刻的任务(在跑/排队/刚收尾的终态),收集成界面行;分组见 [workTaskGroup]。 */
@Composable
internal fun rememberWorkRunRows(center: WorkCenter): List<WorkRunRow> {
    val runs by center.app.taskState.runs.collectAsState()
    return runs.map { run ->
        val state by run.state.collectAsState()
        val runId by run.runId.collectAsState()
        WorkRunRow(
            threadId = run.conversationId,
            runKey = run.key,
            goal = run.shownGoal,
            state = state,
            queued = (state as? TaskState.Held)?.reason?.queued == true,
            runId = runId,
        )
    }
}

/** 只读日历里一件日程落在哪一天:全天事件按 UTC 日期(存储约定),计时事件按本地时区。 */
fun calendarEventDate(event: CalendarInstance, zone: ZoneId): LocalDate =
    if (event.allDay) Instant.ofEpochMilli(event.beginMs).atZone(ZoneOffset.UTC).toLocalDate()
    else Instant.ofEpochMilli(event.beginMs).atZone(zone).toLocalDate()

/** 把一页日历结果按本地日期分组(日期升序、组内保持传入顺序);界面按日画小标题。 */
fun calendarDayGroups(events: List<CalendarInstance>, zone: ZoneId): List<Pair<LocalDate, List<CalendarInstance>>> =
    events.groupBy { calendarEventDate(it, zone) }.toSortedMap().map { (day, items) -> day to items }

/** 月份查询窗口:本月 1 日到本月最后一天(ISO 日期,交给 [com.wangzan101.mika.cap.calendar.CalendarRepository.range])。 */
fun monthRange(month: YearMonth): Pair<String, String> = month.atDay(1).toString() to month.atEndOfMonth().toString()
