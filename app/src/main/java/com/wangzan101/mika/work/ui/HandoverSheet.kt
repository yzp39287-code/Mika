package com.wangzan101.mika.work.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaSheet
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.MikaTextField
import com.wangzan101.mika.ui.components.NoticeBanner
import com.wangzan101.mika.ui.components.RadioRow
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.work.WorkThread

/** 「交给干事」要带过去的东西:对话里此刻输入的原话和附件路径(附件只带路径,不再读一遍内容)。 */
data class HandoverDraft(val text: String, val attachmentPaths: List<String> = emptyList())

/**
 * 「交给干事」确认面板:原话只读、可补一句说明,选目标 work 线程(新建或已有),可选「设为提醒」。
 * 确认后由调用方经 HandoverOps 派给干事;失败原因显示在面板里,不静默丢单。
 * 这是对话区把内容交给干事区的唯一入口,面板自己不做任何派单。
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun HandoverSheet(
    draft: HandoverDraft,
    threads: List<WorkThread>,
    onConfirm: (targetThreadId: String?, note: String, asReminder: Boolean) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
    error: String? = null,
) {
    val c = MikaTheme.colors
    var note by rememberSaveable { mutableStateOf("") }
    var target by rememberSaveable { mutableStateOf<String?>(null) }
    var asReminder by rememberSaveable { mutableStateOf(false) }
    // 交出去的过程中不让面板被拖走:请求还在跑,关掉面板就看不到结果/失败原因了
    val sheetState = androidx.compose.material3.rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { value -> value != androidx.compose.material3.SheetValue.Hidden || !busy },
    )
    // 刚打开时线程列表可能还没刷新出新建的那条;选中项不在了就回到「新建」,免得交给一个看不见的线程
    val selected = target?.takeIf { id -> threads.any { it.id == id } }
    val recent = threads.sortedByDescending { it.updatedAtMs }.take(5)
    MikaSheet(onDismissRequest = { if (!busy) onDismiss() }, sheetState = sheetState, modifier = modifier.testTag("handover-sheet")) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(bottom = 16.dp),
        ) {
            Text(stringResource(R.string.work_handover_title), style = MikaType.Title, color = c.ink)
            Text(
                stringResource(R.string.work_handover_intro),
                Modifier.padding(top = 4.dp),
                style = MikaType.Caption, color = c.ink3,
            )
            // 原话只读:让用户确认交过去的就是这句话,不在这里改成另一句;要补充写在下面
            Column(
                Modifier.fillMaxWidth().padding(top = 14.dp)
                    .clip(MikaShapes.Card).background(c.fill).padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Text(stringResource(R.string.work_handover_original), style = MikaType.Label, color = c.ink3)
                val words = draft.text.trim()
                Text(
                    words.ifEmpty { stringResource(R.string.work_handover_only_attachments) },
                    Modifier.padding(top = 4.dp),
                    style = MikaType.Body, color = if (words.isEmpty()) c.ink2 else c.ink,
                    maxLines = 6, overflow = TextOverflow.Ellipsis,
                )
                if (draft.attachmentPaths.isNotEmpty()) {
                    Text(
                        pluralStringResource(R.plurals.work_handover_attachments, draft.attachmentPaths.size, draft.attachmentPaths.size),
                        Modifier.padding(top = 6.dp),
                        style = MikaType.Caption, color = c.ink2,
                    )
                }
            }
            MikaTextField(
                value = note,
                onValueChange = { note = it },
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                enabled = !busy,
                placeholder = { Text(stringResource(R.string.work_handover_note), style = MikaType.Body, color = c.ink3) },
                maxLines = 3,
            )
            Text(
                stringResource(R.string.work_handover_target),
                Modifier.padding(top = 16.dp, bottom = 6.dp, start = 4.dp),
                style = MikaType.Label, color = c.ink3,
            )
            Column(
                Modifier.fillMaxWidth().clip(MikaShapes.Card).background(c.fill).selectableGroup(),
            ) {
                RadioRow(
                    title = stringResource(R.string.work_handover_target_new),
                    selected = selected == null,
                    onClick = { if (!busy) target = null },
                    first = true,
                    enabled = !busy,
                )
                recent.forEach { thread ->
                    RadioRow(
                        title = thread.title.ifBlank { stringResource(R.string.work_thread_untitled) },
                        selected = selected == thread.id,
                        onClick = { if (!busy) target = thread.id },
                        enabled = !busy,
                    )
                }
            }
            // 「设为提醒」:只排一条提醒,现在不开工;原话仍会进 work 线程,只是不立刻派单
            Row(
                Modifier.fillMaxWidth().padding(top = 12.dp)
                    .clip(MikaShapes.Card).background(c.fill)
                    .clickable(enabled = !busy) { asReminder = !asReminder }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.cal_set_reminder), style = MikaType.Body, color = c.ink)
                    Text(stringResource(R.string.work_handover_reminder_note), Modifier.padding(top = 2.dp), style = MikaType.Caption, color = c.ink3)
                }
                MikaSwitch(checked = asReminder, onCheckedChange = { if (!busy) asReminder = it }, enabled = !busy)
            }
            error?.takeIf { it.isNotBlank() }?.let { reason ->
                NoticeBanner(reason, Modifier.padding(top = 12.dp).testTag("handover-error"), tone = TileTone.Bad)
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MikaButton(
                    stringResource(R.string.cancel),
                    onClick = { if (!busy) onDismiss() },
                    modifier = Modifier.weight(1f),
                    kind = ButtonKind.Tonal,
                    enabled = !busy,
                )
                MikaButton(
                    stringResource(if (busy) R.string.work_handover_busy else R.string.work_handover_confirm),
                    onClick = { onConfirm(selected, note.trim(), asReminder) },
                    modifier = Modifier.weight(1f),
                    kind = ButtonKind.Primary,
                    // 只有附件、没写字也能交(数据层支持:标题退回文件名,附件照常交付)
                    enabled = !busy && (draft.text.isNotBlank() || draft.attachmentPaths.isNotEmpty()),
                )
            }
        }
    }
}
