package com.wangzan101.mika.work.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.wangzan101.mika.R
import com.wangzan101.mika.cap.calendar.CalendarRepository
import com.wangzan101.mika.core.cap.calendar.CalendarAgenda
import com.wangzan101.mika.core.cap.calendar.CalendarInstance
import com.wangzan101.mika.core.cap.calendar.CalendarReadResult
import com.wangzan101.mika.i18n.ClockFormat
import com.wangzan101.mika.i18n.uiLocale
import com.wangzan101.mika.task.ui.PlanTimeFormat
import com.wangzan101.mika.ui.components.BarIconButton
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.EmptyNote
import com.wangzan101.mika.ui.components.ErrorNote
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.LoadingNote
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaSize
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle

/** 只读日历页这一屏的数据状态。 */
private sealed interface MonthState {
    data object Loading : MonthState
    data object PermissionMissing : MonthState
    data class Unavailable(val reason: String) : MonthState
    data class Ready(val days: List<Pair<LocalDate, List<CalendarInstance>>>, val total: Int, val truncated: Boolean) : MonthState
}

/**
 * 干事的只读日历:按月看日程(按日分组),可切上/下个月、回到今天、刷新。
 * 没有写日历的入口;未授权时只显示「允许读取日历」(用户点了才弹系统请求)或去系统设置。
 * 每件事可「问 Mika」或「设为提醒」,回调由 WorkScreen 接到对话区和提醒页。
 */
@Composable
fun CalendarScreen(
    calendar: CalendarRepository,
    onBack: () -> Unit,
    onAskMika: (String) -> Unit,
    onSetReminder: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = MikaTheme.colors
    val context = LocalContext.current
    val activity = context as? Activity
    val locale = uiLocale()
    val use24Hour = DateFormat.is24HourFormat(context)
    var monthKey by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }
    val month = remember(monthKey) { runCatching { YearMonth.parse(monthKey) }.getOrDefault(YearMonth.now()) }
    var revision by remember { mutableIntStateOf(0) }
    var asked by rememberSaveable { mutableStateOf(false) }
    var state by remember { mutableStateOf<MonthState>(MonthState.Loading) }
    // 当前显示的日历结果是哪个月份的;换月份时先清成加载态
    var shownMonth by remember { mutableStateOf(monthKey) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        asked = true
        revision++
        if (granted) calendar.invalidate()
    }
    // 从系统设置回来(刚授权或撤销)重读
    LifecycleResumeEffect(calendar) {
        revision++
        onPauseOrDispose { }
    }
    LaunchedEffect(monthKey, revision) {
        // 换月份先把上一月的日程撤掉,别把旧事件挂在新月份名下;只是刷新/回到前台时保留旧结果,免闪
        if (shownMonth != monthKey) {
            shownMonth = monthKey
            state = MonthState.Loading
        }
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val (from, to) = monthRange(month)
        state = runCatching {
            val (window, result) = calendar.range(from, to, limit = CalendarAgenda.MAX_LIMIT, includeDetails = true, nowMs = now)
            when (result) {
                CalendarReadResult.PermissionMissing -> MonthState.PermissionMissing
                is CalendarReadResult.Unavailable -> MonthState.Unavailable(result.reason)
                is CalendarReadResult.Ok -> {
                    val view = CalendarAgenda.select(result.events, window, null, CalendarAgenda.MAX_LIMIT, includeDetails = true)
                    MonthState.Ready(calendarDayGroups(view.events, zone), view.total, view.truncated || result.truncated)
                }
            }
        }.getOrElse { MonthState.Unavailable(it.message.orEmpty()) }
    }
    val deniedForGood = asked && activity != null &&
        !activity.shouldShowRequestPermissionRationale(Manifest.permission.READ_CALENDAR)
    val monthText = remember(month, locale) {
        val pattern = if (locale.language == "zh") "y年M月" else "MMMM y"
        DateTimeFormatter.ofPattern(pattern, locale).format(month)
    }
    val today = LocalDate.now()
    val todayLabel = stringResource(R.string.work_today)
    val tomorrowLabel = stringResource(R.string.work_tomorrow)
    val askMonth = stringResource(R.string.work_ask_month)
    fun eventQuestion(event: CalendarInstance): String {
        val title = event.title.ifBlank { context.getString(R.string.cal_no_title) }
        return context.getString(R.string.work_ask_about, title)
    }
    Box(modifier.fillMaxSize().background(c.bg)) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars)
                    .height(MikaSize.TopBar).padding(start = 4.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BarIconButton(MikaIcons.Back, stringResource(R.string.back), onBack)
                Text(
                    stringResource(R.string.work_open_calendar),
                    Modifier.weight(1f).padding(start = 2.dp),
                    style = MikaType.Title, color = c.ink, maxLines = 1,
                )
                if (month != YearMonth.now()) {
                    BarIconButton(
                        MikaIcons.Calendar, stringResource(R.string.work_today),
                        { monthKey = YearMonth.now().toString() }, tint = c.ink2,
                    )
                }
                BarIconButton(MikaIcons.Refresh, stringResource(R.string.cal_refresh), { calendar.invalidate(); revision++ }, tint = c.ink2)
            }
            // 月份切换:上一月 / 月份 / 下一月;中间文字用标题字号,和左右按钮对齐成一行
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BarIconButton(MikaIcons.Back, stringResource(R.string.work_calendar_prev), { monthKey = month.minusMonths(1).toString() }, tint = c.ink2)
                Text(
                    monthText,
                    Modifier.weight(1f),
                    style = MikaType.BodyStrong, color = c.ink, textAlign = TextAlign.Center, maxLines = 1,
                )
                BarIconButton(MikaIcons.Forward, stringResource(R.string.work_calendar_next), { monthKey = month.plusMonths(1).toString() }, tint = c.ink2)
            }
            LazyColumn(
                Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).testTag("work-calendar"),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            ) {
                when (val s = state) {
                    MonthState.Loading -> item(key = "loading") { LoadingNote(stringResource(R.string.cal_loading)) }
                    MonthState.PermissionMissing -> item(key = "permission") {
                        PermissionBlock(
                            deniedForGood = deniedForGood,
                            onAllow = { request.launch(Manifest.permission.READ_CALENDAR) },
                            onOpenSettings = { openCalendarSettings(context) },
                        )
                    }
                    is MonthState.Unavailable -> item(key = "unavailable") {
                        ErrorNote(stringResource(R.string.cal_unavailable), onRetry = { calendar.invalidate(); revision++ })
                    }
                    is MonthState.Ready -> {
                        if (s.days.isEmpty()) {
                            item(key = "empty") {
                                Column(Modifier.fillMaxWidth()) {
                                    EmptyNote(stringResource(R.string.work_calendar_empty))
                                    Row(
                                        Modifier.fillMaxWidth().padding(bottom = 8.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        MikaButton(askMonth, { onAskMika(askMonth) }, kind = ButtonKind.Tonal, size = ButtonSize.Small)
                                        Box(Modifier.width(8.dp))
                                        MikaButton(stringResource(R.string.cal_new_reminder), onSetReminder, kind = ButtonKind.Tonal, size = ButtonSize.Small)
                                    }
                                }
                            }
                        } else {
                            if (s.truncated) {
                                item(key = "truncated") { FooterNote(stringResource(R.string.work_calendar_truncated, s.total), Modifier.padding(start = 0.dp, end = 0.dp)) }
                            }
                            s.days.forEach { (day, events) ->
                                item(key = "day:${day}") {
                                    val label = remember(day, today, locale, todayLabel, tomorrowLabel) {
                                        val friendly = PlanTimeFormat.formatFriendlyDate(day, today, todayLabel, tomorrowLabel, locale)
                                        val weekday = day.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
                                        "$friendly · $weekday"
                                    }
                                    GroupLabel(label, Modifier.padding(start = 0.dp))
                                }
                                item(key = "events:${day}") {
                                    GroupCard(Modifier.padding(bottom = 8.dp)) {
                                        events.forEachIndexed { i, event ->
                                            CalendarEventRow(
                                                event = event,
                                                zone = ZoneId.systemDefault(),
                                                first = i == 0,
                                                use24Hour = use24Hour,
                                                onAskMika = { onAskMika(eventQuestion(it)) },
                                                onSetReminder = { onSetReminder() },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionBlock(deniedForGood: Boolean, onAllow: () -> Unit, onOpenSettings: () -> Unit) {
    val c = MikaTheme.colors
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(top = 8.dp, bottom = 16.dp)
            .clip(MikaShapes.Card).border(0.5.dp, c.edge, MikaShapes.Card).padding(16.dp),
    ) {
        Text(stringResource(R.string.cal_allow_title), style = MikaType.BodyStrong, color = c.ink)
        Text(
            stringResource(if (deniedForGood) R.string.cal_denied_note else R.string.cal_allow_note),
            Modifier.padding(top = 4.dp), style = MikaType.Caption, color = c.ink3,
        )
        Box(Modifier.padding(top = 12.dp)) {
            if (deniedForGood) {
                MikaButton(stringResource(R.string.cal_open_settings), onOpenSettings, kind = ButtonKind.Tonal, size = ButtonSize.Small)
            } else {
                MikaButton(stringResource(R.string.cal_allow_action), onAllow, kind = ButtonKind.Primary, size = ButtonSize.Small)
            }
        }
    }
}

@Composable
private fun CalendarEventRow(
    event: CalendarInstance,
    zone: ZoneId,
    first: Boolean,
    use24Hour: Boolean,
    onAskMika: (CalendarInstance) -> Unit,
    onSetReminder: (CalendarInstance) -> Unit,
) {
    val c = MikaTheme.colors
    val locale = uiLocale()
    var open by rememberSaveable(event.eventId, event.beginMs) { mutableStateOf(false) }
    val timeText = if (event.allDay) stringResource(R.string.cal_today_all_day) else {
        val start = Instant.ofEpochMilli(event.beginMs).atZone(zone)
        val end = Instant.ofEpochMilli(event.endMs).atZone(zone)
        val startText = ClockFormat.formatTime(start.toLocalTime(), use24Hour, locale)
        val endText = ClockFormat.formatTime(end.toLocalTime(), use24Hour, locale)
        if (event.endMs > event.beginMs && start.toLocalDate() == end.toLocalDate()) "$startText – $endText" else startText
    }
    if (!first) Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(0.5.dp).background(c.hair))
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }
                .heightIn(min = 48.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(timeText, Modifier.width(96.dp), style = MikaType.Caption, color = c.ink2, maxLines = 1)
            Text(
                event.title.ifBlank { stringResource(R.string.cal_no_title) },
                Modifier.weight(1f).padding(vertical = 12.dp),
                style = MikaType.Body, color = c.ink,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        if (open) {
            Column(Modifier.fillMaxWidth().padding(start = 112.dp, end = 16.dp, bottom = 10.dp)) {
                event.location?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        stringResource(R.string.cal_location) + " " + it,
                        style = MikaType.Caption, color = c.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                CalendarAgenda.clean(event.description, 200)?.let {
                    Text(it, Modifier.padding(top = 2.dp), style = MikaType.Caption, color = c.ink2, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    CalendarTextAction(stringResource(R.string.cal_ask_mika)) { onAskMika(event) }
                    CalendarTextAction(stringResource(R.string.cal_set_reminder)) { onSetReminder(event) }
                }
            }
        }
    }
}

/** 事件展开后的文字按钮:不叠底色,和 [WorkTodayCard] 里的卡片文字按钮同一手感。 */
@Composable
private fun CalendarTextAction(text: String, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 48.dp).clip(MikaShapes.Button).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MikaType.Caption.copy(fontWeight = FontWeight.SemiBold), color = MikaTheme.colors.ink2, maxLines = 1)
    }
}

private fun openCalendarSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
