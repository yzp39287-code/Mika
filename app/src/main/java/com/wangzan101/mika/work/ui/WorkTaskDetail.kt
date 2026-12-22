package com.wangzan101.mika.work.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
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
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.ui.components.BarIconButton
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.EmptyNote
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.NoticeBanner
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

/** 最近显示几轮;只看 work 线程自己的记录,不碰隐私对话(隐私编号不进 ConversationStore)。 */
private const val RECENT_TURNS = 3

/** 隐私对话的编号前缀(P4):即便误传进来也不读它的内容。 */
private const val PRIVACY_PREFIX = "pv_"

/**
 * 一个干事线程/任务的详情:标题、此刻状态、最近几轮摘要和操作(停止 / 继续 / 查看过程 / 问 Mika / 设为提醒),
 * 底部可以在同一个线程里接着说一句(经 [WorkCenter.send],不绕过任务/账本)。
 * 不展示隐私内容;不提供分享/导出。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkTaskDetail(
    center: WorkCenter,
    threadId: String,
    onBack: () -> Unit,
    onOpenRun: (String) -> Unit,
    onAskMika: (String) -> Unit,
    onOpenPlans: () -> Unit,
    modifier: Modifier = Modifier,
    run: WorkRunRow? = null,
) {
    val c = MikaTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { ConversationStore.shared(context) }
    var revision by remember { mutableIntStateOf(0) }
    var text by rememberSaveable(threadId) { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var sendError by remember { mutableStateOf<String?>(null) }
    // 线程名也在 IO 上取(还没有标题时 Title 会退回首句,要读对话文件)
    val loadedTitle by produceState(initialValue = "", threadId, revision) {
        value = withContext(Dispatchers.IO) { runCatching { center.threads.title(threadId) }.getOrDefault("") }
    }
    // 标题读完前先用任务目标顶一下,不闪「新的干事对话」
    val title = loadedTitle.ifBlank { run?.goal?.takeIf { it.isNotBlank() } ?: stringResource(R.string.work_thread_untitled) }
    // 线程里别处写进新轮次、或回到前台时重读最近几轮
    LaunchedEffect(store, threadId) {
        store.changes.collect { id -> if (id == threadId) revision++ }
    }
    LifecycleResumeEffect(threadId) {
        revision++
        onPauseOrDispose { }
    }
    val turns by produceState(initialValue = emptyList<Turn>(), threadId, revision) {
        value = withContext(Dispatchers.IO) {
            if (threadId.startsWith(PRIVACY_PREFIX)) emptyList()
            else runCatching { store.turns(threadId) }.getOrDefault(emptyList<Turn>())
        }
    }
    fun send() {
        val body = text.trim()
        if (body.isEmpty() || sending) return
        sending = true
        sendError = null
        scope.launch {
            val result = runCatching { center.send(threadId, body) }.getOrElse {
                HandoverResult.Failed(it.message ?: context.getString(R.string.op_failed))
            }
            when (val outcome = workSendOutcome(result)) {
                is WorkSendOutcome.OpenThread -> {
                    text = ""
                    sending = false
                    revision++
                }
                is WorkSendOutcome.Failed -> {
                    sending = false
                    sendError = outcome.reason.ifBlank { context.getString(R.string.op_failed) }
                }
            }
        }
    }
    val recent = remember(turns) { turns.takeLast(RECENT_TURNS).reversed() }
    val look = run?.let { workRunLook(it) }
    Box(modifier.fillMaxSize().background(c.bg)) {
        Column(Modifier.fillMaxSize()) {
            // 顶栏:返回 + 线程标题
            Row(
                Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars)
                    .height(MikaSize.TopBar).padding(start = 4.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BarIconButton(MikaIcons.Back, stringResource(R.string.back), onBack)
                Text(
                    title,
                    Modifier.weight(1f).padding(start = 2.dp),
                    style = MikaType.Title, color = c.ink,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
            ) {
                item(key = "status") {
                    // 状态卡:此刻是什么状态、任务目标(和线程标题不同时)、以及能做的事;按钮一律小号平铺,不堆叠
                    Column(
                        Modifier.fillMaxWidth().clip(MikaShapes.Card).background(c.surface)
                            .border(0.5.dp, c.edge, MikaShapes.Card).padding(16.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(look?.icon ?: MikaIcons.Clock, null, Modifier.size(18.dp), tint = c.ink2)
                            Text(
                                look?.label ?: stringResource(R.string.work_state_idle),
                                style = MikaType.BodyStrong, color = c.ink,
                            )
                        }
                        run?.goal?.takeIf { it.isNotBlank() && it != title }?.let { goal ->
                            Text(
                                goal, Modifier.padding(top = 6.dp),
                                style = MikaType.Caption, color = c.ink2,
                                maxLines = 3, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        FlowRow(
                            Modifier.fillMaxWidth().padding(top = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (run != null && run.canStop) {
                                MikaButton(
                                    stringResource(R.string.chat_stop),
                                    onClick = { runCatching { center.cancel(threadId) } },
                                    size = ButtonSize.Small, kind = ButtonKind.Tonal,
                                )
                            }
                            if (run != null && run.canResume) {
                                MikaButton(
                                    stringResource(R.string.chat_continue),
                                    onClick = { runCatching { center.resume(threadId) } },
                                    size = ButtonSize.Small, kind = ButtonKind.Tonal,
                                )
                            }
                            run?.runId?.let { runId ->
                                MikaButton(
                                    stringResource(R.string.chat_view_process),
                                    onClick = { onOpenRun(runId) },
                                    size = ButtonSize.Small, kind = ButtonKind.Tonal,
                                )
                            }
                            MikaButton(
                                stringResource(R.string.cal_ask_mika),
                                onClick = { onAskMika(context.getString(R.string.work_ask_about, title)) },
                                size = ButtonSize.Small, kind = ButtonKind.Tonal,
                            )
                            MikaButton(
                                stringResource(R.string.cal_set_reminder),
                                onClick = onOpenPlans,
                                size = ButtonSize.Small, kind = ButtonKind.Tonal,
                            )
                        }
                    }
                }
                item(key = "recent-label") {
                    GroupLabel(stringResource(R.string.work_recent_rounds), Modifier.padding(start = 0.dp))
                }
                if (recent.isEmpty()) {
                    item(key = "empty") {
                        EmptyNote(
                            stringResource(if (sending) R.string.work_thread_sending else R.string.work_thread_empty),
                            Modifier.testTag("work-detail-empty"),
                        )
                    }
                } else {
                    itemsIndexed(recent, key = { index, turn -> "$index:${turn.atMs ?: 0}:${turn.runId.orEmpty()}" }) { _, turn ->
                        TurnRow(turn)
                    }
                }
            }
            // 底部接着说:和线程里的同一件事继续(经 WorkCenter.send),不新开任务、不写别的区
            if (sendError != null) {
                NoticeBanner(
                    stringResource(R.string.work_send_failed, sendError.orEmpty()),
                    Modifier.padding(horizontal = 16.dp, vertical = 6.dp).testTag("work-detail-error"),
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
                    Modifier.weight(1f).clip(MikaShapes.Composer).background(c.fill)
                        .padding(start = 14.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) {
                        if (text.isEmpty()) {
                            Text(
                                stringResource(R.string.work_reply_hint),
                                Modifier.padding(vertical = 12.dp),
                                style = MikaType.Body, color = c.ink3,
                            )
                        }
                        BasicTextField(
                            value = text,
                            onValueChange = { text = it },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp).testTag("work-reply-input"),
                            enabled = !sending,
                            textStyle = MikaType.Body.copy(color = c.ink),
                            cursorBrush = SolidColor(c.accent),
                            maxLines = 4,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { send() }),
                        )
                    }
                }
                MikaButton(
                    stringResource(R.string.chat_send),
                    onClick = ::send,
                    kind = ButtonKind.Primary,
                    size = ButtonSize.Small,
                    enabled = text.isNotBlank() && !sending,
                    modifier = Modifier.testTag("work-reply-send"),
                )
            }
        }
    }
}

/** 一轮摘要:用户说的和 Mika 的回复/交代,各最多几行;完整过程去运行记录看。 */
@Composable
private fun TurnRow(turn: Turn) {
    val c = MikaTheme.colors
    val reply = turn.outcome.ifBlank { turn.note.orEmpty() }
    Column(
        Modifier.fillMaxWidth().padding(bottom = 8.dp)
            .clip(MikaShapes.Card).background(c.surface)
            .border(0.5.dp, c.edge, MikaShapes.Card)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        if (turn.userText.isNotBlank()) {
            Text(turn.userText, style = MikaType.Body, color = c.ink, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        if (reply.isNotBlank()) {
            Text(
                reply,
                Modifier.padding(top = if (turn.userText.isBlank()) 0.dp else 6.dp),
                style = MikaType.Body, color = c.ink2,
                maxLines = 5, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
