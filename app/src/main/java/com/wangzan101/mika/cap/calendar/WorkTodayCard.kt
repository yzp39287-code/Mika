package com.wangzan101.mika.cap.calendar

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.wangzan101.mika.R
import com.wangzan101.mika.core.cap.calendar.CalendarAgenda
import com.wangzan101.mika.core.cap.calendar.CalendarInstance
import com.wangzan101.mika.core.cap.calendar.CalendarItemState
import com.wangzan101.mika.core.cap.calendar.CalendarTodayCard
import com.wangzan101.mika.core.cap.calendar.CalendarTodayItem
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaSize
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/**
 * 干事「今天」卡片(P3 挂载):显示日期/星期、全天与计时事件、下一件高亮、「共 N 件事」和已过/进行中。
 *
 * 只读:卡片上没有任何写日历的入口。未授权时显示「允许读取日历」(只有用户点它才弹系统请求框),
 * 拒绝过且系统不再询问时改成「去系统设置」;授权或从系统设置回来后自动重读。不反复弹。
 * 颜色、字号、圆角、间距一律取 [MikaTheme] 的现有词表,不写死色值;浅色深色同一套结构。
 *
 * [state] 为 null 表示正在读;事件点击展开详情(标题、时间、地点),备注要点一次「查看备注」才显示且截断。
 * 「问 Mika」「设为提醒」只留回调,由上层(P3)接线,这里不碰对话和提醒。
 */
@Composable
fun WorkTodayCard(
    state: CalendarRepository.Today?,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    onAskMika: (CalendarInstance) -> Unit = {},
    onSetReminder: (CalendarInstance) -> Unit = {},
    onOpenAll: () -> Unit = {},
    onAskToday: () -> Unit = {},
    onNewReminder: () -> Unit = {},
) {
    val c = MikaTheme.colors
    val context = LocalContext.current
    val activity = context as? Activity
    var asked by rememberSaveable { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        asked = true
        if (granted) onRefresh()
    }
    // 从系统设置回来也重读一次:用户可能刚在那里打开或撤销
    LifecycleResumeEffect(Unit) {
        onRefresh()
        onPauseOrDispose { }
    }
    val deniedForGood = asked && activity != null &&
        !activity.shouldShowRequestPermissionRationale(Manifest.permission.READ_CALENDAR)

    Column(
        modifier
            .fillMaxWidth()
            .clip(MikaShapes.Card)
            .background(c.surface, MikaShapes.Card)
            .border(0.5.dp, c.edge, MikaShapes.Card),
    ) {
        val card = (state as? CalendarRepository.Today.Ready)?.card
        CardHeader(card)
        Hairline()
        when (state) {
            null -> OneLine(stringResource(R.string.cal_loading))
            CalendarRepository.Today.PermissionMissing -> PermissionBlock(
                deniedForGood = deniedForGood,
                onAllow = { request.launch(Manifest.permission.READ_CALENDAR) },
                onOpenSettings = { openAppSettings(context) },
            )
            is CalendarRepository.Today.Unavailable -> Column {
                OneLine(stringResource(R.string.cal_unavailable))
                CardActions(listOf(stringResource(R.string.cal_refresh) to onRefresh))
            }
            is CalendarRepository.Today.Ready -> if (state.card.total == 0) {
                EmptyBlock(
                    text = stringResource(if (state.noCalendars) R.string.cal_no_calendars else R.string.cal_today_empty),
                    onAskToday = onAskToday,
                    onNewReminder = onNewReminder,
                )
            } else {
                state.card.items.forEachIndexed { i, item ->
                    EventRow(item, first = i == 0, onAskMika = onAskMika, onSetReminder = onSetReminder)
                }
                CardActions(
                    buildList {
                        if (state.card.hasMore) add(stringResource(R.string.cal_view_all) to onOpenAll)
                        add(stringResource(R.string.cal_refresh) to onRefresh)
                    },
                )
            }
        }
    }
}

@Composable
private fun CardHeader(card: CalendarTodayCard?) {
    val c = MikaTheme.colors
    val locale = Locale.getDefault()
    val date = card?.date
    val dateText = remember(date, locale) {
        date?.let { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(it) }.orEmpty()
    }
    val weekday = remember(date, locale) {
        date?.dayOfWeek?.getDisplayName(TextStyle.FULL, locale).orEmpty()
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = MikaSize.RowMin).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(MikaIcons.Calendar, null, Modifier.size(MikaSize.SmallIcon), tint = c.ink2)
        Spacer(Modifier.width(8.dp))
        Text(
            listOf(dateText, weekday).filter { it.isNotEmpty() }.joinToString(" · ")
                .ifEmpty { stringResource(R.string.cal_today_title) },
            Modifier.weight(1f),
            style = MikaType.BodyStrong, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (card != null && card.total > 0) {
            Text(
                pluralStringResource(R.plurals.cal_today_count, card.total, card.total),
                style = MikaType.Caption, color = c.ink3, maxLines = 1,
            )
        }
    }
}

@Composable
private fun Hairline(start: androidx.compose.ui.unit.Dp = 0.dp) {
    Box(Modifier.fillMaxWidth().padding(start = start).height(0.5.dp).background(MikaTheme.colors.hair))
}

@Composable
private fun OneLine(text: String) {
    Text(
        text, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 18.dp),
        style = MikaType.Caption, color = MikaTheme.colors.ink3,
    )
}

@Composable
private fun PermissionBlock(deniedForGood: Boolean, onAllow: () -> Unit, onOpenSettings: () -> Unit) {
    val c = MikaTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp)) {
        Text(stringResource(R.string.cal_allow_title), style = MikaType.BodyStrong, color = c.ink)
        Text(
            stringResource(if (deniedForGood) R.string.cal_denied_note else R.string.cal_allow_note),
            Modifier.padding(top = 4.dp), style = MikaType.Caption, color = c.ink3,
        )
        Spacer(Modifier.height(12.dp))
        if (deniedForGood) CardTextButton(stringResource(R.string.cal_open_settings), onOpenSettings)
        else CardPrimaryButton(stringResource(R.string.cal_allow_action), onAllow)
    }
}

@Composable
private fun EmptyBlock(text: String, onAskToday: () -> Unit, onNewReminder: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        OneLine(text)
        CardActions(
            listOf(
                stringResource(R.string.cal_ask_today) to onAskToday,
                stringResource(R.string.cal_new_reminder) to onNewReminder,
            ),
        )
    }
}

@Composable
private fun EventRow(
    item: CalendarTodayItem,
    first: Boolean,
    onAskMika: (CalendarInstance) -> Unit,
    onSetReminder: (CalendarInstance) -> Unit,
) {
    val c = MikaTheme.colors
    var open by rememberSaveable(item.instance.eventId, item.instance.beginMs) { mutableStateOf(false) }
    var notes by rememberSaveable(item.instance.eventId, item.instance.beginMs) { mutableStateOf(false) }
    if (!first) Hairline(start = TIME_COLUMN + 16.dp)
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth()
                .clickable(role = Role.Button) { open = !open }
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.width(TIME_COLUMN)) {
                Text(
                    if (item.allDay) stringResource(R.string.cal_today_all_day) else item.startLabel,
                    style = MikaType.Value, color = c.ink2, maxLines = 1,
                )
                item.endLabel?.takeIf { !item.allDay }?.let {
                    Text(it, style = MikaType.Hint, color = c.ink3, maxLines = 1)
                }
            }
            Text(
                item.title.ifBlank { stringResource(R.string.cal_no_title) },
                Modifier.weight(1f).padding(vertical = 12.dp),
                style = MikaType.Body,
                color = if (item.state == CalendarItemState.PAST) c.ink3 else c.ink,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            item.state.label()?.let { (text, tone) ->
                Text(
                    text, Modifier.padding(start = 8.dp),
                    style = MikaType.Micro, color = when (tone) {
                        StateTone.Accent -> c.accent
                        StateTone.Ok -> c.ok
                        StateTone.Plain -> c.ink3
                    },
                    maxLines = 1,
                )
            }
        }
        AnimatedVisibility(visible = open, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Column(Modifier.fillMaxWidth().padding(start = 16.dp + TIME_COLUMN, end = 16.dp, bottom = 12.dp)) {
                val range = listOfNotNull(
                    item.startLabel.takeIf { !item.allDay },
                    item.endLabel?.takeIf { !item.allDay },
                ).joinToString(" – ")
                if (range.isNotEmpty()) Text(range, style = MikaType.Caption, color = c.ink2)
                item.location?.let {
                    Text(
                        stringResource(R.string.cal_location) + " " + it,
                        Modifier.padding(top = 2.dp), style = MikaType.Caption, color = c.ink2, maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val description = CalendarAgenda.clean(item.instance.description, NOTES_PREVIEW)
                if (description != null) {
                    CardTextButton(
                        stringResource(if (notes) R.string.cal_hide_notes else R.string.cal_show_notes),
                        { notes = !notes },
                        Modifier.padding(top = 2.dp),
                    )
                    if (notes) Text(description, style = MikaType.Caption, color = c.ink2)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    CardTextButton(stringResource(R.string.cal_ask_mika), { onAskMika(item.instance) })
                    CardTextButton(stringResource(R.string.cal_set_reminder), { onSetReminder(item.instance) })
                }
            }
        }
    }
}

private enum class StateTone { Plain, Accent, Ok }

@Composable
private fun CalendarItemState.label(): Pair<String, StateTone>? = when (this) {
    CalendarItemState.PAST -> stringResource(R.string.cal_state_past) to StateTone.Plain
    CalendarItemState.NOW -> stringResource(R.string.cal_state_now) to StateTone.Ok
    CalendarItemState.NEXT -> stringResource(R.string.cal_state_next) to StateTone.Accent
    CalendarItemState.ALL_DAY, CalendarItemState.UPCOMING -> null
}

/** 卡片底部的一排文字按钮:不叠底色、不堆按钮,最多两个。 */
@Composable
private fun CardActions(actions: List<Pair<String, () -> Unit>>) {
    if (actions.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        actions.forEach { (text, onClick) -> CardTextButton(text, onClick) }
    }
}

@Composable
private fun CardTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = MikaTheme.colors
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(MikaShapes.Button)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MikaType.Caption.copy(fontWeight = FontWeight.SemiBold), color = c.ink2, maxLines = 1)
    }
}

@Composable
private fun CardPrimaryButton(text: String, onClick: () -> Unit) {
    val c = MikaTheme.colors
    Box(
        Modifier.heightIn(min = 48.dp)
            .clip(MikaShapes.Button)
            .background(c.ink, MikaShapes.Button)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MikaType.BodyStrong, color = c.surface, maxLines = 1)
    }
}

private fun openAppSettings(context: android.content.Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

/** 时间列宽:标题左缘对齐,中英文混排时也不抖。 */
private val TIME_COLUMN = 76.dp

/** 备注只给前这么多字,免得一张卡片被一条长备注撑开。 */
private const val NOTES_PREVIEW = 200
