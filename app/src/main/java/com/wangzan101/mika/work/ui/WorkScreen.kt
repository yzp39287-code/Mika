package com.wangzan101.mika.work.ui

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.wangzan101.mika.R
import com.wangzan101.mika.cap.calendar.CalendarRepository
import com.wangzan101.mika.cap.calendar.WorkTodayCard
import com.wangzan101.mika.core.cap.calendar.CalendarInstance
import com.wangzan101.mika.task.TriggerRuntime
import com.wangzan101.mika.task.ui.ReminderNotificationWarning
import com.wangzan101.mika.task.ui.formatPlanTime
import com.wangzan101.mika.ui.LocalAdaptiveLayout
import com.wangzan101.mika.ui.components.BarIconButton
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.EmptyNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.NoticeBanner
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaSize
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.work.HandoverResult
import com.wangzan101.mika.work.WorkCenter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 干事区首页(以及手机上的线程详情 / 只读日历):
 *
 * - 分区:今天([WorkTodayCard],只读日历)、在办 / 排队(任务中心的 runs)、即将到来的提醒
 *   (`TriggerRuntime.list` 的固定提醒)、最近完成(任务终态 + 最近有动静的干事对话)。
 * - 底部一条新任务输入:用户显式输入才建 work 线程并交给干事(只发生在干事区内,不写对话区)。
 * - 手机单栏:详情和日历在本组件内切(返回先关详情再交回外层);平板由 MainActivity 配 [WorkSidebar],
 *   本组件只画右侧内容,`state` 由外层持有决定看首页、哪个线程或日历。
 * - 不读隐私对话;不提供分享/导出。
 *
 * [onOpenPrivacy] 为 P4 的隐私入口预留(本阶段 Work 区不放锁入口,按计划只在对话页和设置里)。
 */
@Composable
fun WorkScreen(
    center: WorkCenter,
    onOpenPlans: () -> Unit,
    onOpenRun: (String) -> Unit,
    onAskMika: (String) -> Unit,
    onOpenPrivacy: () -> Unit = {},
    modifier: Modifier = Modifier,
    state: WorkUiState? = null,
    initialThreadId: String? = null,
) {
    val c = MikaTheme.colors
    val ui = state ?: rememberWorkUiState()
    // 外部指定要打开的线程(通知/交给干事之后):先打开再交回,之后由 [ui] 自己记住
    LaunchedEffect(initialThreadId) {
        val id = initialThreadId?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        ui.openThread(id)
    }
    // 手机上的内部子页(线程详情 / 日历):系统返回先关它;回到首页后由外层处理(Work 根返回切回对话区)
    BackHandler(enabled = ui.showingDetail) { ui.closeDetail() }
    Box(modifier.fillMaxSize().background(c.bg)) {
        val threadId = ui.threadId
        when {
            threadId != null -> {
                val run = rememberWorkRunRows(center).firstOrNull { it.threadId == threadId }
                WorkTaskDetail(
                    center = center,
                    threadId = threadId,
                    onBack = { ui.closeDetail() },
                    onOpenRun = onOpenRun,
                    onAskMika = onAskMika,
                    onOpenPlans = onOpenPlans,
                    run = run,
                )
            }
            ui.calendar -> CalendarScreen(
                calendar = center.calendar,
                onBack = { ui.closeDetail() },
                onAskMika = onAskMika,
                onSetReminder = onOpenPlans,
            )
            else -> WorkHome(
                center = center,
                ui = ui,
                onOpenPlans = onOpenPlans,
                onAskMika = onAskMika,
            )
        }
    }
}

/** 上次读到的固定提醒和今天的日程:重进干事首页时先显示上次的,IO 读完再换,避免分区闪空。 */
@Volatile
private var cachedReminders: List<com.wangzan101.mika.core.trigger.TriggerDefinition> = emptyList()

@Volatile
private var cachedToday: CalendarRepository.Today? = null

@Composable
private fun WorkHome(
    center: WorkCenter,
    ui: WorkUiState,
    onOpenPlans: () -> Unit,
    onAskMika: (String) -> Unit,
) {
    val c = MikaTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val use24Hour = DateFormat.is24HourFormat(context)
    val permanentSidebar = LocalAdaptiveLayout.current.hasNavigation
    var loadKey by remember { mutableIntStateOf(0) }
    // 重新进入页面(从 Plans / 设置回来)、回到前台、ConversationStore 有写入时重读线程和提醒
    LaunchedEffect(center) { loadKey++ }
    LifecycleResumeEffect(center) {
        loadKey++
        onPauseOrDispose { }
    }
    LaunchedEffect(center, context) {
        com.wangzan101.mika.chat.ConversationStore.shared(context).changes.collect { loadKey++ }
    }
    val threads = rememberWorkThreads(center, refresh = loadKey)
    // 固定提醒列表在 IO 上读;回到页面/回到前台/本地建了线程后重读
    val plans by produceState(
        initialValue = cachedReminders,
        center, context, loadKey,
    ) {
        val list = withContext(Dispatchers.IO) { runCatching { TriggerRuntime.list(context) }.getOrDefault(emptyList()) }
        cachedReminders = list
        value = list
    }
    val runs = rememberWorkRunRows(center)
    val home = remember(runs, threads, plans) { workHomeData(runs, threads, plans) }

    // 今天的日程(只读日历):进入页面和点刷新时重读
    var today by remember { mutableStateOf(cachedToday) }
    var calendarRefresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(calendarRefresh) {
        val loaded = runCatching { center.calendar.today(refresh = true) }
            .getOrElse { CalendarRepository.Today.Unavailable(it.message.orEmpty()) }
        cachedToday = loaded
        today = loaded
    }
    // 新任务:用户输入后建一个 work 线程并交给干事(只在干事区内;不写对话区)
    var draft by rememberSaveable { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var sendError by remember { mutableStateOf<String?>(null) }
    fun submit() {
        val body = draft.trim()
        if (body.isEmpty() || sending) return
        sending = true
        sendError = null
        scope.launch {
            val result = runCatching {
                val threadId = center.threads.create()
                center.send(threadId, body)
            }.getOrElse { HandoverResult.Failed(it.message ?: context.getString(R.string.op_failed)) }
            when (val outcome = workSendOutcome(result)) {
                is WorkSendOutcome.OpenThread -> {
                    draft = ""
                    sending = false
                    loadKey++
                    ui.openThread(outcome.threadId)
                }
                is WorkSendOutcome.Failed -> {
                    sending = false
                    sendError = outcome.reason.ifBlank { context.getString(R.string.op_failed) }
                }
            }
        }
    }
    fun eventQuestion(event: CalendarInstance): String =
        context.getString(R.string.work_ask_about, event.title.ifBlank { context.getString(R.string.cal_no_title) })

    Column(Modifier.fillMaxSize()) {
        // 顶栏:区名;手机上没有侧栏,就把日历和提醒两个入口放这里(平板上它们在 WorkSidebar 里)
        Row(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars)
                .height(MikaSize.TopBar).padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.zone_tab_work),
                Modifier.weight(1f),
                style = MikaType.Title, color = c.ink, maxLines = 1,
            )
            if (!permanentSidebar) {
                BarIconButton(
                    MikaIcons.Calendar, stringResource(R.string.work_open_calendar), { ui.openCalendar() },
                    tint = c.ink2, modifier = Modifier.testTag("work-open-calendar"),
                )
                BarIconButton(
                    MikaIcons.Bell, stringResource(R.string.work_open_plans), onOpenPlans,
                    tint = c.ink2, modifier = Modifier.testTag("work-open-plans"),
                )
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().testTag("work-home"),
            contentPadding = PaddingValues(top = 2.dp, bottom = 12.dp),
        ) {
            item(key = "today") {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    GroupLabel(stringResource(R.string.work_today))
                    WorkTodayCard(
                        state = today,
                        onRefresh = { calendarRefresh++ },
                        onAskMika = { event -> onAskMika(eventQuestion(event)) },
                        onSetReminder = { onOpenPlans() },
                        onOpenAll = { ui.openCalendar() },
                        onAskToday = { onAskMika(context.getString(R.string.work_ask_today)) },
                        onNewReminder = onOpenPlans,
                    )
                }
            }
            item(key = "runs") {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    GroupLabel(stringResource(R.string.work_active))
                    if (home.active.isEmpty() && home.queued.isEmpty()) {
                        EmptyNote(stringResource(R.string.work_empty_active), Modifier.testTag("work-empty-runs"))
                    } else {
                        if (home.active.isNotEmpty()) {
                            WorkTaskList(home.active, onOpenThread = ui::openThread)
                        }
                        if (home.queued.isNotEmpty()) {
                            GroupLabel(stringResource(R.string.work_queued))
                            WorkTaskList(home.queued, emptyText = stringResource(R.string.work_empty_queued), onOpenThread = ui::openThread)
                        }
                    }
                }
            }
            item(key = "reminders") {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    GroupLabel(stringResource(R.string.work_reminders))
                    // 通知被关、提醒频道被关/调低时给一句告警 + 点进系统设置;没有权限时提醒区照样能进 Plans 修
                    ReminderNotificationWarning()
                    GroupCard(Modifier.testTag("work-reminders")) {
                        home.reminders.forEachIndexed { i, plan ->
                            ListRow(
                                icon = MikaIcons.Bell,
                                title = plan.reminderText?.takeIf { it.isNotBlank() } ?: plan.goal,
                                subtitle = formatPlanTime(plan.nextAtMs, use24Hour),
                                first = i == 0,
                                onClick = onOpenPlans,
                                titleMaxLines = 1,
                                trailing = { RowChevron() },
                            )
                        }
                        if (home.reminders.isEmpty()) {
                            EmptyNote(stringResource(R.string.work_empty_reminders), Modifier.testTag("work-empty-reminders"))
                        }
                        ListRow(
                            icon = MikaIcons.Clock,
                            title = stringResource(R.string.work_open_plans),
                            first = home.reminders.isNotEmpty(),
                            onClick = onOpenPlans,
                            titleMaxLines = 1,
                            trailing = { RowChevron() },
                        )
                    }
                }
            }
            item(key = "done") {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    GroupLabel(stringResource(R.string.work_done))
                    if (home.done.isEmpty() && home.recentThreads.isEmpty()) {
                        EmptyNote(stringResource(R.string.work_empty_done), Modifier.testTag("work-empty-done"))
                    } else {
                        GroupCard(Modifier.testTag("work-done")) {
                            home.done.forEachIndexed { i, row ->
                                WorkRunRowView(row, onClick = { ui.openThread(row.threadId) }, first = i == 0)
                            }
                            home.recentThreads.forEachIndexed { i, thread ->
                                WorkThreadRow(
                                    thread,
                                    onClick = { ui.openThread(thread.id) },
                                    first = home.done.isEmpty() && i == 0,
                                    showTime = true,
                                )
                            }
                        }
                    }
                }
            }
            // 手机上侧栏不在屏幕里:线程比「最近完成」多时,在这里给完整的干事对话列表(平板上它在 WorkSidebar 里)
            if (!permanentSidebar && threads.size > home.recentThreads.size) {
                item(key = "threads") {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        GroupLabel(stringResource(R.string.work_threads))
                        GroupCard(Modifier.testTag("work-threads")) {
                            threads.forEachIndexed { i, thread ->
                                WorkThreadRow(thread, onClick = { ui.openThread(thread.id) }, first = i == 0)
                            }
                        }
                    }
                }
            }
        }
        // 新任务输入:在干事区内直接交给干事;失败留在原地面板/横幅,不静默丢单
        if (sendError != null) {
            NoticeBanner(
                stringResource(R.string.work_send_failed, sendError.orEmpty()),
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("work-new-error"),
            )
        }
        Row(
            Modifier.fillMaxWidth().background(c.bg)
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.weight(1f).clip(MikaShapes.Composer).background(c.surface)
                    .border(0.5.dp, c.edge, MikaShapes.Composer)
                    .padding(start = 14.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    if (draft.isEmpty()) {
                        Text(
                            stringResource(R.string.work_new_task_hint),
                            Modifier.padding(vertical = 12.dp),
                            style = MikaType.Body, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp).testTag("work-new-input"),
                        enabled = !sending,
                        textStyle = MikaType.Body.copy(color = c.ink),
                        cursorBrush = SolidColor(c.accent),
                        maxLines = 4,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { submit() }),
                    )
                }
            }
            MikaButton(
                stringResource(if (sending) R.string.work_thread_sending else R.string.chat_send),
                onClick = ::submit,
                kind = ButtonKind.Primary,
                size = ButtonSize.Small,
                enabled = draft.isNotBlank() && !sending,
                modifier = Modifier.testTag("work-new-send"),
            )
        }
    }
}
