package com.wangzan101.mika.work.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.work.WorkCenter

/**
 * 干事区的宽屏左栏(手机不显示;手机用 WorkScreen 单栏,底部双区 Tab 切换区)。
 * 顶上由调用方塞 [zoneBar](对话/干事区切换,和 Chat 的侧栏同一个 [com.wangzan101.mika.ui.zone.ZoneSwitch]);
 * 下面是干事区的入口(今天 / 提醒与计划 / 日历 / 问 Mika)和干事对话线程列表。
 * 选中项用强调色标出;点线程由调用方切到对应详情,点入口由调用方切到对应页(不在这里动导航栈)。
 */
@Composable
fun WorkSidebar(
    center: WorkCenter,
    selectedThreadId: String?,
    onSelectThread: (String) -> Unit,
    onOpenPlans: () -> Unit,
    onOpenCalendar: () -> Unit,
    onAskMika: (String) -> Unit,
    modifier: Modifier = Modifier,
    zoneBar: (@Composable () -> Unit)? = null,
    selectedToday: Boolean = selectedThreadId == null,
    calendarSelected: Boolean = false,
    onOpenToday: () -> Unit = {},
) {
    val c = MikaTheme.colors
    val context = LocalContext.current
    val threads = rememberWorkThreads(center)
    Column(
        modifier.fillMaxHeight().background(c.bg)
            .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.navigationBars)),
    ) {
        zoneBar?.invoke()
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
        ) {
            GroupCard(Modifier.padding(horizontal = 12.dp)) {
                SidebarEntry(MikaIcons.Sun, stringResource(R.string.work_today), selected = selectedToday, first = true, onClick = onOpenToday)
                SidebarEntry(MikaIcons.Clock, stringResource(R.string.work_open_plans), onClick = onOpenPlans)
                SidebarEntry(MikaIcons.Calendar, stringResource(R.string.work_open_calendar), selected = calendarSelected, onClick = onOpenCalendar)
                SidebarEntry(
                    MikaIcons.Message, stringResource(R.string.work_ask_mika),
                    onClick = { onAskMika(context.getString(R.string.work_ask_generic)) },
                )
            }
            GroupLabel(stringResource(R.string.work_threads), Modifier.padding(start = 12.dp))
            if (threads.isEmpty()) {
                Text(
                    stringResource(R.string.work_empty_threads),
                    Modifier.padding(start = 28.dp, end = 16.dp, top = 2.dp, bottom = 12.dp),
                    style = MikaType.Caption, color = c.ink3,
                )
            } else {
                GroupCard(Modifier.padding(horizontal = 12.dp)) {
                    threads.forEachIndexed { i, thread ->
                        WorkThreadRow(
                            thread,
                            onClick = { onSelectThread(thread.id) },
                            first = i == 0,
                            selected = thread.id == selectedThreadId,
                        )
                    }
                }
            }
        }
    }
}

/** 侧栏入口的一行:图标 + 标题;选中用强调色(和线程选中同一套)。 */
@Composable
private fun SidebarEntry(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    first: Boolean = false,
    selected: Boolean = false,
) {
    val c = MikaTheme.colors
    ListRow(
        icon = icon,
        title = title,
        first = first,
        titleColor = if (selected) c.accent else Color.Unspecified,
        onClick = onClick,
        titleMaxLines = 1,
        trailing = { RowChevron() },
    )
}
