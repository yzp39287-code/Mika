package com.wangzan101.mika.work.ui

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.wangzan101.mika.R
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.task.ui.formatPlanTime
import com.wangzan101.mika.ui.components.EmptyNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.work.WorkThread

/** 一条任务此刻在列表里的说法、图标和色调。 */
internal data class WorkRunLook(
    val label: String,
    val icon: ImageVector,
    val tone: TileTone,
)

@Composable
internal fun workRunLook(row: WorkRunRow): WorkRunLook {
    val state = row.state
    return when {
        state is TaskState.Failed -> WorkRunLook(stringResource(R.string.work_state_failed), MikaIcons.Exclaim, TileTone.Bad)
        state is TaskState.Cancelled -> WorkRunLook(stringResource(R.string.work_state_cancelled), MikaIcons.Stop, TileTone.Neutral)
        state is TaskState.Succeeded -> WorkRunLook(stringResource(R.string.work_state_done), MikaIcons.Check, TileTone.Ok)
        row.needsYou -> WorkRunLook(stringResource(R.string.work_state_waiting), MikaIcons.Bell, TileTone.Warn)
        row.group == WorkTaskGroup.Queued -> WorkRunLook(stringResource(R.string.work_queued), MikaIcons.Clock, TileTone.Neutral)
        // 等别的任务用完手机:还在干活,不算暂停
        state is TaskState.Held && state.reason.waitingSeat -> WorkRunLook(stringResource(R.string.work_active), MikaIcons.Spark, TileTone.Neutral)
        state is TaskState.Held -> WorkRunLook(stringResource(R.string.work_state_paused), MikaIcons.Clock, TileTone.Warn)
        else -> WorkRunLook(stringResource(R.string.work_active), MikaIcons.Spark, TileTone.Neutral)
    }
}

/** 任务区的一行:标题是任务目标,行尾小标签是此刻状态;点开进干事线程详情。 */
@Composable
fun WorkRunRowView(
    row: WorkRunRow,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    first: Boolean = false,
) {
    val look = workRunLook(row)
    ListRow(
        icon = look.icon,
        title = row.goal.ifBlank { stringResource(R.string.work_thread_untitled) },
        titleTag = look.label,
        tone = look.tone,
        first = first,
        onClick = onClick,
        modifier = modifier,
        titleMaxLines = 2,
        trailing = { RowChevron() },
    )
}

/**
 * 干事任务列表:一行一件,按传入的顺序(在办、排队、完成由 [WorkScreen] 调 [workHomeData] 分好后各传一份);
 * 空时显示一句统一的空状态。点击进 [WorkTaskDetail]。
 */
@Composable
fun WorkTaskList(
    runs: List<WorkRunRow>,
    modifier: Modifier = Modifier,
    emptyText: String = stringResource(R.string.work_empty_active),
    onOpenThread: (String) -> Unit = {},
) {
    if (runs.isEmpty()) {
        EmptyNote(emptyText, modifier)
        return
    }
    GroupCard(modifier) {
        runs.forEachIndexed { i, row ->
            WorkRunRowView(row, onClick = { onOpenThread(row.threadId) }, first = i == 0)
        }
    }
}

/** 干事对话的一行:标题 + 最近更新时间;没有任务时用来列线程,也用在侧栏和最近完成里。 */
@Composable
fun WorkThreadRow(
    thread: WorkThread,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    first: Boolean = false,
    showTime: Boolean = true,
    selected: Boolean = false,
) {
    val c = MikaTheme.colors
    val context = LocalContext.current
    val time = remember(thread.updatedAtMs) {
        if (thread.updatedAtMs > 0) formatPlanTime(thread.updatedAtMs, DateFormat.is24HourFormat(context)) else null
    }
    ListRow(
        icon = null,
        title = thread.title.ifBlank { stringResource(R.string.work_thread_untitled) },
        subtitle = time.takeIf { showTime },
        titleColor = if (selected) c.accent else Color.Unspecified,
        first = first,
        onClick = onClick,
        modifier = modifier,
        titleMaxLines = 1,
        trailing = { RowChevron() },
    )
}
