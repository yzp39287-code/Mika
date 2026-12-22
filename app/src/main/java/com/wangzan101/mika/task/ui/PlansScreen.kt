package com.wangzan101.mika.task.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.wangzan101.mika.R
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.ui.draft
import com.wangzan101.mika.core.trigger.CONDITION_COOLDOWN
import com.wangzan101.mika.core.trigger.CONDITION_NOT_MET
import com.wangzan101.mika.core.trigger.CONDITION_PLAN_DISABLED
import com.wangzan101.mika.core.trigger.CONDITION_PLAN_EDITED
import com.wangzan101.mika.core.trigger.ConditionNotify
import com.wangzan101.mika.core.trigger.ReminderContext
import com.wangzan101.mika.core.trigger.ReminderLaunch
import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.core.trigger.TriggerSnapshot
import com.wangzan101.mika.core.trigger.TriggerWindow
import com.wangzan101.mika.core.trigger.TriggerWindowState
import com.wangzan101.mika.core.trigger.canToggle
import com.wangzan101.mika.core.trigger.toCopyPlanDraft
import com.wangzan101.mika.core.trigger.upcoming
import com.wangzan101.mika.i18n.ClockFormat
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.i18n.trPlural
import com.wangzan101.mika.i18n.uiLocale
import com.wangzan101.mika.settings.ui.models.refresh
import com.wangzan101.mika.task.INEXACT_ALARM_SKIPPED
import com.wangzan101.mika.task.OccurrenceState
import com.wangzan101.mika.task.ReminderOccurrences
import com.wangzan101.mika.task.TEST_REMINDER_PREFIX
import com.wangzan101.mika.task.TriggerRuntime
import com.wangzan101.mika.task.reminder.BatteryState
import com.wangzan101.mika.task.reminder.ExactAlarmState
import com.wangzan101.mika.task.reminder.ReadinessLevel
import com.wangzan101.mika.task.reminder.ReminderChannelState
import com.wangzan101.mika.task.reminder.ReminderNotifier
import com.wangzan101.mika.task.reminder.ReminderOemGuidance
import com.wangzan101.mika.task.reminder.ReminderReadiness
import com.wangzan101.mika.task.reminder.ReminderReadinessInput
import com.wangzan101.mika.ui.components.ActionSheet
import com.wangzan101.mika.ui.components.BarIconButton
import com.wangzan101.mika.ui.components.EmptyNote
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.NoticeBanner
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.SheetAction
import com.wangzan101.mika.ui.components.SubPage
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 提醒顶部告警用哪一句、点了打开应用通知总页还是提醒频道设置。 */
private enum class ReminderWarning(val messageRes: Int, val channelSettings: Boolean) {
    Notifications(R.string.reminder_notifications_blocked, false),
    ChannelOff(R.string.reminder_channel_off, true),
    ChannelSilent(R.string.reminder_channel_silent, true),
}

/** 读提醒就绪度;读不出来按「未知」处理(不误报就绪)。 */
private fun readReadiness(context: Context): ReminderReadiness =
    runCatching { ReminderReadiness.read(context) }
        .getOrElse { ReminderReadiness.compute(ReminderReadinessInput(unreadable = true)) }

private fun warningFor(readiness: ReminderReadiness): ReminderWarning? = when {
    !readiness.notificationPermission -> ReminderWarning.Notifications
    readiness.channel == ReminderChannelState.Off || readiness.channel == ReminderChannelState.GroupBlocked ->
        ReminderWarning.ChannelOff
    readiness.channel == ReminderChannelState.Silent -> ReminderWarning.ChannelSilent
    else -> null
}

/**
 * 提醒发不出去或可能不弹出时的顶部告警:只查通知总开关与新的提醒频道(task_reminder),不再看结果频道。
 * 点告警打开对应系统设置:通知总开关关→应用通知设置,频道被关/调低→提醒频道设置。编辑器和计划页共用。
 */
@Composable
internal fun ReminderNotificationWarning() {
    val context = LocalContext.current
    var warning by remember { mutableStateOf<ReminderWarning?>(null) }
    LifecycleResumeEffect(context) {
        warning = warningFor(readReadiness(context))
        onPauseOrDispose {}
    }
    warning?.let { w ->
        NoticeBanner(
            tr(w.messageRes),
            Modifier.padding(vertical = 8.dp).testTag("reminder-notifications-off").clickable {
                openReminderNotificationSettings(context, channel = w.channelSettings)
            },
            tone = TileTone.Warn,
        )
    }
}

/** 提醒就绪度的缺口项(纯判定,方便单测):通知总开关、提醒频道被关/调低、精确闹钟、后台受限、勿扰。 */
internal enum class ReminderGap { Notifications, ChannelOff, ChannelSilent, ExactAlarm, Battery, Dnd }

internal fun reminderGaps(readiness: ReminderReadiness): List<ReminderGap> = buildList {
    if (!readiness.notificationPermission) add(ReminderGap.Notifications)
    when (readiness.channel) {
        ReminderChannelState.Off, ReminderChannelState.GroupBlocked -> add(ReminderGap.ChannelOff)
        ReminderChannelState.Silent -> add(ReminderGap.ChannelSilent)
        else -> Unit
    }
    if (readiness.exactAlarm == ExactAlarmState.Denied) add(ReminderGap.ExactAlarm)
    if (readiness.battery == BatteryState.Restricted) add(ReminderGap.Battery)
    if (readiness.dndActive) add(ReminderGap.Dnd)
}

internal fun reminderGapText(gap: ReminderGap): String = tr(when (gap) {
    ReminderGap.Notifications -> R.string.plans_readiness_gap_notifications
    ReminderGap.ChannelOff -> R.string.plans_readiness_gap_channel_off
    ReminderGap.ChannelSilent -> R.string.plans_readiness_gap_channel_silent
    ReminderGap.ExactAlarm -> R.string.plans_readiness_gap_exact
    ReminderGap.Battery -> R.string.plans_readiness_gap_battery
    ReminderGap.Dnd -> R.string.plans_readiness_gap_dnd
})

/** 缺口那一行点了会做什么(显示在标题下的副标题里)。 */
internal fun reminderGapAction(gap: ReminderGap): String = tr(when (gap) {
    ReminderGap.Notifications -> R.string.plans_resolve_notifications
    ReminderGap.ChannelOff, ReminderGap.ChannelSilent -> R.string.plans_resolve_channel
    ReminderGap.ExactAlarm -> R.string.plans_resolve_exact
    ReminderGap.Battery -> R.string.plans_resolve_battery
    ReminderGap.Dnd -> R.string.plans_resolve_dnd
})

private fun readinessTitle(level: ReadinessLevel): String = tr(when (level) {
    ReadinessLevel.Ready -> R.string.plans_readiness_ready
    ReadinessLevel.Degraded -> R.string.plans_readiness_degraded
    ReadinessLevel.Blocked -> R.string.plans_readiness_blocked
    ReadinessLevel.Unknown -> R.string.plans_readiness_unknown
})

private fun readinessTone(level: ReadinessLevel): TileTone = when (level) {
    ReadinessLevel.Ready -> TileTone.Ok
    ReadinessLevel.Degraded -> TileTone.Warn
    ReadinessLevel.Blocked -> TileTone.Bad
    ReadinessLevel.Unknown -> TileTone.Neutral
}

/**
 * 提醒就绪度卡片:一行整体状态与关键缺口(点开处理指引)、一行「发送 1 分钟测试提醒」、一行后台设置指引。
 * 全部是整行可点的列表项,不堆按钮;具体修复动作和 OEM 手动步骤放进指引弹窗。
 */
@Composable
private fun ReminderReadinessCard(
    readiness: ReminderReadiness,
    onOpenGuide: () -> Unit,
    onTest: () -> Unit,
) {
    val gaps = reminderGaps(readiness)
    val subtitle = if (gaps.isNotEmpty()) gaps.joinToString(" · ") { reminderGapText(it) }
    else if (readiness.overall == ReadinessLevel.Unknown) tr(R.string.plans_readiness_unknown_sub)
    else tr(R.string.plans_readiness_ok_sub)
    GroupCard {
        ListRow(
            icon = when (readiness.overall) {
                ReadinessLevel.Ready -> MikaIcons.Check
                ReadinessLevel.Blocked -> MikaIcons.Bell
                else -> MikaIcons.Info
            },
            title = readinessTitle(readiness.overall),
            subtitle = subtitle,
            first = true,
            tone = readinessTone(readiness.overall),
            onClick = onOpenGuide,
            modifier = Modifier.testTag("plans-readiness"),
        ) { RowChevron() }
        ListRow(
            icon = MikaIcons.Clock,
            title = tr(R.string.plans_test_reminder_title),
            subtitle = tr(R.string.plans_test_reminder_sub),
            onClick = onTest,
            modifier = Modifier.testTag("plans-test-reminder"),
        ) { RowChevron() }
        ListRow(
            icon = MikaIcons.Gear,
            title = tr(R.string.plans_guide_entry),
            subtitle = tr(R.string.plans_guide_entry_sub),
            onClick = onOpenGuide,
            modifier = Modifier.testTag("plans-guide-entry"),
        ) { RowChevron() }
    }
}

/**
 * 提醒处理指引:先列当前缺口(点了直接跳对应系统设置),再列厂商保活/频道/精确闹钟的手动检查步骤
 * (ReminderOemGuidance 只给标准设置页,不猜 OEM 组件),并带「带今日日程的测试」入口。
 */
@Composable
private fun ReminderGuideDialog(
    context: Context,
    readiness: ReminderReadiness,
    onDismiss: () -> Unit,
    onFixNotifications: () -> Unit,
    onTestWithAgenda: () -> Unit,
) {
    val gaps = reminderGaps(readiness)
    val steps = remember(context) { ReminderOemGuidance.steps(context) }
    val c = MikaTheme.colors
    MikaDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.plans_guide_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(tr(R.string.plans_guide_intro), style = MikaType.Hint, color = c.ink3)
                Spacer(Modifier.height(8.dp))
                gaps.forEachIndexed { index, gap ->
                    ListRow(
                        icon = null,
                        title = reminderGapText(gap),
                        subtitle = reminderGapAction(gap),
                        first = index == 0,
                        onClick = {
                            onDismiss()
                            resolveReminderGap(context, gap, onFixNotifications)
                        },
                        modifier = Modifier.testTag("plans-guide-gap-${gap.name.lowercase()}"),
                    ) { RowChevron() }
                }
                ListRow(
                    icon = MikaIcons.Clock,
                    title = tr(R.string.plans_test_reminder_with_agenda),
                    subtitle = tr(R.string.plans_test_reminder_with_agenda_sub),
                    first = gaps.isEmpty(),
                    onClick = {
                        onDismiss()
                        onTestWithAgenda()
                    },
                    modifier = Modifier.testTag("plans-guide-test-agenda"),
                ) { RowChevron() }
                Text(
                    tr(R.string.plans_guide_checks_title),
                    Modifier.padding(start = 16.dp, top = 12.dp, bottom = 2.dp),
                    style = MikaType.Label,
                    color = c.ink3,
                )
                steps.forEachIndexed { index, step ->
                    val intent = step.intent
                    ListRow(
                        icon = null,
                        title = stringResource(step.titleRes),
                        subtitle = stringResource(step.bodyRes),
                        first = false,
                        onClick = intent?.let { target ->
                            {
                                onDismiss()
                                openFirstSettings(context, target)
                            }
                        },
                        modifier = Modifier.testTag("plans-guide-step-${step.kind.name.lowercase()}"),
                    ) {
                        if (intent == null) Text(tr(R.string.plans_guide_manual), style = MikaType.Caption, color = c.ink3)
                        else Text(tr(R.string.plans_guide_open), style = MikaType.Caption, color = c.ink2)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr(R.string.plans_guide_close)) } },
    )
}

/** 点缺口直接去对应设置页:通知权限先请求/去设置;提醒频道/精确闹钟/电池/勿扰走系统标准页。 */
private fun resolveReminderGap(context: Context, gap: ReminderGap, onFixNotifications: () -> Unit) {
    when (gap) {
        ReminderGap.Notifications -> onFixNotifications()
        ReminderGap.ChannelOff, ReminderGap.ChannelSilent -> openReminderNotificationSettings(context, channel = true)
        ReminderGap.ExactAlarm -> openFirstSettings(
            context, TriggerRuntime.exactAlarmSettings(context), appDetailsSettings(context),
        )
        ReminderGap.Battery -> openFirstSettings(
            context,
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            appDetailsSettings(context),
        )
        ReminderGap.Dnd -> openFirstSettings(
            context,
            Intent(Settings.ACTION_SOUND_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            appNotificationSettings(context),
        )
    }
}

private fun appNotificationSettings(context: Context) =
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

private fun appDetailsSettings(context: Context) =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

/** 打开提醒专用频道的系统设置页;打不开退回应用通知总页。 */
private fun openReminderNotificationSettings(context: Context, channel: Boolean) {
    val app = appNotificationSettings(context)
    if (!channel) {
        openFirstSettings(context, app)
        return
    }
    val channelPage = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .putExtra(Settings.EXTRA_CHANNEL_ID, ReminderNotifier.CHANNEL_REMINDER)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    openFirstSettings(context, channelPage, app)
}

/** 依次试,第一个能打开的系统页就用。 */
private fun openFirstSettings(context: Context, vararg intents: Intent) {
    for (intent in intents) {
        try {
            context.startActivity(intent)
            return
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
    }
}

/** 已到点但还没送出的推迟:算作「推迟中」的 triggerId(纯读取,不改账本)。 */
private fun loadSnoozedTriggerIds(context: Context): Set<String> {
    val now = System.currentTimeMillis()
    return runCatching {
        ReminderOccurrences.default(context).all()
            .filter { it.state == OccurrenceState.Snoozed && (it.snoozeUntilMs ?: Long.MAX_VALUE) > now }
            .mapTo(mutableSetOf()) { it.triggerId }
    }.getOrDefault(emptySet())
}

/**
 * 已保存的定时任务:分「进行中」「已停用」两段,每条三行(做什么、什么时候与下次、上次结果),右边开关。
 * 顶部是提醒就绪度与测试/后台设置入口;点一行升起操作面板,可查看执行记录。右上角可手动新建；保存后让调度器重新布置系统闹钟。
 */
@Composable
fun PlansScreen(
    context: Context, onBack: () -> Unit, onOpenConversation: (String) -> Unit,
    /** 页底「熄屏时可能不准时」:跳到设置 › 手机操作的「熄屏和锁屏时」一组。 */
    onOpenScreenOff: () -> Unit = {},
) {
    BackHandler(onBack = onBack)
    var snapshot by remember { mutableStateOf(TriggerRuntime.snapshot(context)) }
    var readiness by remember { mutableStateOf(readReadiness(context)) }
    var snoozedIds by remember { mutableStateOf(loadSnoozedTriggerIds(context)) }
    var creating by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<TriggerDefinition?>(null) }
    var copying by remember { mutableStateOf<TriggerDefinition?>(null) }
    var deleting by remember { mutableStateOf<TriggerDefinition?>(null) }
    var acting by remember { mutableStateOf<TriggerDefinition?>(null) }
    var viewingHistory by remember { mutableStateOf<String?>(null) }
    var guideOpen by remember { mutableStateOf(false) }
    var testConfirm by remember { mutableStateOf(false) }
    var testConfirmAgenda by remember { mutableStateOf(false) }
    var pendingTestAgenda by remember { mutableStateOf(false) }
    var testAfterPermission by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val deviceAccess = remember(context) {
        (context.applicationContext as? com.wangzan101.mika.MikaApp)?.deviceAccess?.settings
    }
    fun reloadReminderState() {
        readiness = readReadiness(context)
        snoozedIds = loadSnoozedTriggerIds(context)
    }
    fun refresh() {
        snapshot = TriggerRuntime.snapshot(context)
        reloadReminderState()
    }
    // 从系统设置/通知动作回来时重读(就绪度、推迟状态、计划账本一起)
    LifecycleResumeEffect(Unit) {
        refresh()
        onPauseOrDispose {}
    }
    // 任务服务在后台写回执行状态。计划到点时重读，之后跟进「执行中」和「结果待确认」的窗口。
    LaunchedEffect(Unit) {
        val runs = PlanRunsInFlight()
        while (true) {
            delay(PLAN_POLL_MS)
            if (runs.check(snapshot, System.currentTimeMillis())) refresh()
        }
    }
    fun act(block: () -> Unit = {}): Boolean =
        runCatching { block(); refresh(); error = null }
            .onFailure { error = it.message ?: tr(R.string.op_failed) }
            .isSuccess

    // 真跑一次测试提醒:顺着真实闹钟/通知链路;成功/可能延迟分开提示,结果马上在列表里看得到。
    fun scheduleTest(withTodayAgenda: Boolean) {
        val scheduled = runCatching { TriggerRuntime.scheduleTestReminder(context, withTodayAgenda) }
            .onFailure { error = it.message ?: tr(R.string.op_failed) }
        if (scheduled.isSuccess) {
            error = null
            val latest = readReadiness(context)
            val mayBeLate = latest.exactAlarm == ExactAlarmState.Denied || latest.channel == ReminderChannelState.Silent ||
                latest.battery == BatteryState.Restricted || latest.dndActive
            Toast.makeText(
                context,
                tr(if (mayBeLate) R.string.plans_test_reminder_sent_late else R.string.plans_test_reminder_sent),
                Toast.LENGTH_SHORT,
            ).show()
            refresh()
        }
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        reloadReminderState()
        if (granted) {
            if (testAfterPermission) {
                testAfterPermission = false
                // 授权回来后再预检一次:提醒频道被关先修频道;精确闹钟未开仍弹「仍测试(可能延迟)」确认
                val latest = readReadiness(context)
                when {
                    latest.channel == ReminderChannelState.Off || latest.channel == ReminderChannelState.GroupBlocked -> {
                        Toast.makeText(context, tr(R.string.plans_test_reminder_need_channel), Toast.LENGTH_SHORT).show()
                        openReminderNotificationSettings(context, channel = true)
                    }
                    latest.exactAlarm == ExactAlarmState.Denied -> {
                        testConfirmAgenda = pendingTestAgenda
                        testConfirm = true
                    }
                    else -> scheduleTest(pendingTestAgenda)
                }
            }
        } else {
            if (testAfterPermission) {
                testAfterPermission = false
                Toast.makeText(context, tr(R.string.plans_test_reminder_need_notifications), Toast.LENGTH_SHORT).show()
            }
            openReminderNotificationSettings(context, channel = false)
        }
    }
    // 只请求/引导通知权限,不发测试;返回后由 LifecycleResumeEffect 刷新就绪度。
    fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            testAfterPermission = false
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else openReminderNotificationSettings(context, channel = false)
    }
    // 发测试前的预检:没通知权限先请求/去设置;提醒频道被关先修频道;精确闹钟未授权时弹确认「仍测试(可能延迟)」。
    fun beginTest(withTodayAgenda: Boolean) {
        val r = readReadiness(context)
        when {
            !r.notificationPermission -> {
                if (Build.VERSION.SDK_INT >= 33 &&
                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    pendingTestAgenda = withTodayAgenda
                    testAfterPermission = true
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    Toast.makeText(context, tr(R.string.plans_test_reminder_need_notifications), Toast.LENGTH_SHORT).show()
                    openReminderNotificationSettings(context, channel = false)
                }
            }
            r.channel == ReminderChannelState.Off || r.channel == ReminderChannelState.GroupBlocked -> {
                Toast.makeText(context, tr(R.string.plans_test_reminder_need_channel), Toast.LENGTH_SHORT).show()
                openReminderNotificationSettings(context, channel = true)
            }
            r.exactAlarm == ExactAlarmState.Denied -> {
                testConfirmAgenda = withTodayAgenda
                testConfirm = true
            }
            else -> scheduleTest(withTodayAgenda)
        }
    }

    // 开着的(含正在跑的)在上一张卡,关着的和跑完没成功的一次性任务在下一张;拨开关只在原地变,不跳走。分法见 [planSection]
    val nowMs = System.currentTimeMillis()
    val sorted = snapshot.triggers.sortedBy { it.nextAtMs }
    val on = sorted.filter { planSection(it, snapshot.windows, nowMs) == PlanSection.Running }
    val off = sorted.filter { planSection(it, snapshot.windows, nowMs) != PlanSection.Running }
    // 小应用数据来源的计划标「属于 <名字>」:名字按 miniappId 现查(改名后也对),查不到用 id
    val miniAppNames = remember(snapshot) { miniAppNames(context, snapshot.triggers) }
    val feedTitles = remember(snapshot) { feedPlanTitles(context, snapshot.triggers) }
    val hasTaskPlans = snapshot.triggers.any { it.reminderText == null }
    val canExact = remember(readiness) { TriggerRuntime.canScheduleExactly(context) }

    SubPage(
        tr(R.string.drawer_plans), onBack,
        right = {
            BarIconButton(MikaIcons.Plus, tr(R.string.plans_add), {
                creating = ConversationStore.shared(context).newConversation()
            })
        },
    ) {
        error?.let { Text(it, Modifier.padding(bottom = 8.dp), style = MikaType.Caption, color = MikaTheme.colors.bad) }
        if (snapshot.triggers.any { it.reminderText != null }) ReminderNotificationWarning()
        // 提醒就绪度 + 1 分钟测试 + 后台设置入口;没有计划时也给,第一次用就能验证通知/闹钟链路
        GroupLabel(tr(R.string.plans_reminder_title))
        ReminderReadinessCard(
            readiness,
            onOpenGuide = { guideOpen = true },
            onTest = { beginTest(false) },
        )
        Spacer(Modifier.height(12.dp))
        if (snapshot.triggers.isEmpty()) {
            EmptyNote(tr(R.string.plans_empty))
        }
        listOf(on, off).filter { it.isNotEmpty() }.forEachIndexed { k, plans ->
            if (k > 0) Spacer(Modifier.height(12.dp))
            GroupCard {
                plans.forEachIndexed { i, plan ->
                    val last = latestPlanWindow(snapshot.windows, plan.id)
                    // 过期的一次性计划不能拨开(见 [canTogglePlan]):用户应改用「复制一份」重排时间。
                    val canToggleHere = canTogglePlan(plan, snapshot.windows, nowMs)
                    PlanRow(plan, feedTitles[plan.id] ?: plan.reminderText ?: plan.goal, last, first = i == 0, canToggle = canToggleHere,
                        miniApp = plan.miniappId?.let { miniAppNames[it] ?: it },
                        todayAgenda = plan.reminderText != null && plan.reminderContext == ReminderContext.TodayAgenda,
                        snoozed = plan.id in snoozedIds,
                        isTest = plan.id.startsWith(TEST_REMINDER_PREFIX),
                        linked = plan.reminderText != null && plan.reminderLaunch == ReminderLaunch.RunLinkedTask,
                        onClick = { acting = plan }, onToggle = { on -> act { TriggerRuntime.setEnabled(context, plan.id, on) } })
                }
            }
        }
        // 未授予精确闹钟时任务计划不会自动启动,改为发通知;提醒也可能延迟。有任务计划且不可精确时写明。
        if (hasTaskPlans && !canExact) FooterNote(tr(R.string.plans_inexact_hint), color = MikaTheme.colors.warn)
        // 熄屏、锁屏时有要处理的(精确闹钟、电池、自动解锁)才放一行,点了去手机操作处理
        if (deviceAccess != null) ScreenOffSummaryRow(deviceAccess, onOpenScreenOff)
        if (snapshot.triggers.isNotEmpty()) FooterNote(tr(R.string.plans_footer))
    }

    if (guideOpen) {
        ReminderGuideDialog(
            context = context,
            readiness = readiness,
            onDismiss = { guideOpen = false },
            onFixNotifications = { requestNotifications() },
            onTestWithAgenda = { beginTest(true) },
        )
    }
    if (testConfirm) {
        MikaDialog(
            onDismissRequest = { testConfirm = false },
            title = { Text(tr(R.string.plans_test_reminder_exact_title)) },
            text = { Text(tr(R.string.plans_test_reminder_exact_body)) },
            confirmButton = {
                TextButton(onClick = {
                    val agenda = testConfirmAgenda
                    testConfirm = false
                    scheduleTest(agenda)
                }) { Text(tr(R.string.plans_test_reminder_send_anyway)) }
            },
            dismissButton = { TextButton(onClick = { testConfirm = false }) { Text(tr(R.string.plans_test_reminder_cancel)) } },
        )
    }

    acting?.let { plan ->
        ActionSheet(
            feedTitles[plan.id] ?: plan.reminderText ?: plan.goal,
            listOfNotNull(
                // 测试提醒没有来源对话,不提供「打开对话」
                if (plan.id.startsWith(TEST_REMINDER_PREFIX)) null else
                    SheetAction(tr(R.string.plans_open_chat)) { onOpenConversation(plan.threadId) },
                SheetAction(tr(R.string.plans_run_history)) {
                    if (act()) viewingHistory = plan.id
                },
                SheetAction(tr(R.string.plans_run_now)) {
                    acting = null
                    // 立即执行切到 IO:提醒带今日日程时要在后台查只读日历,不能卡主线程;任务计划起服务也照旧从可见页触发
                    scope.launch {
                        val run = withContext(Dispatchers.IO) {
                            runCatching { TriggerRuntime.runNow(context.applicationContext, plan.id) }
                        }
                        val failure = run.exceptionOrNull()
                        if (failure != null) {
                            error = failure.message ?: tr(R.string.op_failed)
                        } else {
                            error = null
                            Toast.makeText(context, tr(R.string.plans_started_toast), Toast.LENGTH_SHORT).show()
                            refresh()
                        }
                    }
                },
                SheetAction(tr(R.string.plans_edit_time)) { editing = plan },
                SheetAction(tr(R.string.plans_copy)) { copying = plan },
                SheetAction(tr(R.string.confirm_delete), destructive = true) { deleting = plan },
            ),
            onDismiss = { acting = null },
        )
    }

    viewingHistory?.let { id ->
        PlanRunHistoryDialog(snapshot, id, onDismiss = { viewingHistory = null })
    }

    creating?.let { threadId ->
        PlanEditorDialog(
            original = null,
            newThreadId = threadId,
            onDismiss = { creating = null },
            onSave = { plan ->
                if (act { TriggerRuntime.schedule(context, plan) }) creating = null
            },
            deviceAccess = deviceAccess,
        )
    }

    copying?.let { plan ->
        val draft = remember(plan.id) { plan.toCopyPlanDraft(System.currentTimeMillis()) }
        PlanEditorDialog(
            original = null,
            newThreadId = plan.threadId,
            onDismiss = { copying = null },
            onSave = { copy ->
                if (act { TriggerRuntime.schedule(context, copy) }) copying = null
            },
            initialDraft = draft,
            deviceAccess = deviceAccess,
        )
    }

    editing?.let { plan ->
        PlanEditorDialog(
            original = plan,
            newThreadId = plan.threadId,
            onDismiss = { editing = null },
            onSave = { updated ->
                if (act { TriggerRuntime.schedule(context, updated, original = plan) }) editing = null
            },
            deviceAccess = deviceAccess,
        )
    }
    deleting?.let { plan ->
        MikaDialog(onDismissRequest = { deleting = null }, title = { Text(tr(R.string.plans_delete_title)) },
            text = { Text(feedTitles[plan.id] ?: plan.goal) },
            confirmButton = { TextButton(onClick = { act { TriggerRuntime.remove(context, plan.id) }; deleting = null }) {
                Text(tr(R.string.confirm_delete), color = MikaTheme.colors.bad)
            } }, dismissButton = { TextButton(onClick = { deleting = null }) { Text(tr(R.string.cancel)) } })
    }
}

@Composable
private fun PlanRunHistoryDialog(snapshot: TriggerSnapshot, planId: String, onDismiss: () -> Unit) {
    val windows = remember(snapshot, planId) { snapshot.recentWindows(planId, 10) }
    val is24Hour = systemUses24Hour()
    MikaDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.plans_run_history)) },
        text = {
            if (windows.isEmpty()) {
                Text(tr(R.string.plans_never_run))
            } else {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    windows.forEachIndexed { index, window ->
                        ListRow(
                            icon = null,
                            title = formatPlanTime(window.claimedAtMs, is24Hour),
                            subtitle = windowLabel(window),
                            first = index == 0,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(tr(R.string.ok_got_it)) } },
    )
}

@Composable
private fun PlanRow(plan: TriggerDefinition, title: String, last: TriggerWindow?, first: Boolean, canToggle: Boolean,
    miniApp: String?, todayAgenda: Boolean, snoozed: Boolean, isTest: Boolean, linked: Boolean,
    onClick: () -> Unit, onToggle: (Boolean) -> Unit) {
    val status = when (planRowStatus(plan, last)) {
        PlanRowStatus.Running -> tr(R.string.drawer_running)
        PlanRowStatus.RunningNow -> tr(R.string.plans_running_now)
        PlanRowStatus.Done -> tr(R.string.plans_done)
        PlanRowStatus.Checked -> tr(R.string.plans_checked)
        PlanRowStatus.Failed -> tr(R.string.step_failed)
        PlanRowStatus.ResultPending -> tr(R.string.plans_result_pending)
        PlanRowStatus.Paused -> tr(R.string.chat_paused)
    }
    val is24Hour = systemUses24Hour()
    val repeat = planRepeatText(plan, is24Hour)
    val subtitle = plan.conditionGoal?.let {
        tr(if (plan.notifyWhen == ConditionNotify.EachTimeMet) R.string.plans_condition_each else R.string.plans_condition, it, repeat)
    } ?: repeat
    // 提醒行在前面标出:测试 / 已附今日日程 / 推迟中 / 去做会启动关联任务;再接原来的条件或重复说明
    val badges = buildList {
        if (isTest) add(tr(R.string.plans_badge_test))
        if (todayAgenda) add(tr(R.string.plans_badge_today_agenda))
        if (snoozed) add(tr(R.string.plans_badge_snoozed))
        if (linked) add(tr(R.string.plans_badge_linked))
    }
    val shownSubtitle = listOfNotNull(
        miniApp?.let { tr(R.string.miniapp_plan_belongs, it) },
        badges.takeIf { it.isNotEmpty() }?.joinToString(tr(R.string.list_sep)),
        subtitle,
    ).joinToString(" · ")
    val c = MikaTheme.colors
    val detailColor = when {
        last?.state == TriggerWindowState.Delivered -> c.ok
        last?.state == TriggerWindowState.Failed -> c.bad
        !plan.enabled && last?.state == TriggerWindowState.Unknown -> c.warn
        else -> c.ink3
    }
    val detail = when {
        last != null -> lastResult(plan, last, is24Hour)
        !plan.enabled -> status
        else -> tr(R.string.plans_never_run)
    }
    ListRow(
        null, title, shownSubtitle, first = first, titleMaxLines = 2,
        detail = detail,
        detailColor = detailColor,
        onClick = onClick,
    ) { MikaSwitch(plan.enabled, onToggle, enabled = canToggle) }
}

/** 计划页的三段:运行中、已停止、已完成。 */
internal enum class PlanSection { Running, Stopped, Completed }

/** 副标题里的状态:运行中、执行中、已完成、已检查、失败、结果待确认、已暂停。 */
internal enum class PlanRowStatus { Running, RunningNow, Done, Checked, Failed, ResultPending, Paused }

/** 这一次已经派出、还没定下来:一次性计划被认领时 enabled 会被置 false,但这不算跑完。 */
private val RUN_IN_FLIGHT = setOf(TriggerWindowState.Claimed, TriggerWindowState.Dispatched, TriggerWindowState.ActionDispatched)

/**
 * 计划归哪一段。最近一次仍在途就算运行中，哪怕 enabled 已是 false（一次性计划到点被认领时就是这样）。
 * 已完成:单次计划(没有间隔、没有日历时间)关着、这次没在跑且时刻已过——跑完送达后调度器会把它删掉;
 * 已停止:其余关着的,包括用户手动暂停、还没到点的单次计划(它还能再打开)。
 */
internal fun planSection(plan: TriggerDefinition, windows: List<TriggerWindow>, nowMs: Long): PlanSection = when {
    plan.enabled || latestPlanWindow(windows, plan.id)?.state in RUN_IN_FLIGHT -> PlanSection.Running
    plan.intervalMs == null && plan.calendarTime == null && plan.nextAtMs <= nowMs -> PlanSection.Completed
    else -> PlanSection.Stopped
}

/** 行状态:开着的写运行中;关着但[last]这一次还在跑写执行中,不能写成已暂停;其余看上次结果。 */
internal fun planRowStatus(plan: TriggerDefinition, last: TriggerWindow?): PlanRowStatus = when {
    plan.enabled -> PlanRowStatus.Running
    last != null && last.state in RUN_IN_FLIGHT -> PlanRowStatus.RunningNow
    last?.state == TriggerWindowState.Delivered -> PlanRowStatus.Done
    last?.state == TriggerWindowState.Skipped -> PlanRowStatus.Checked
    last?.state == TriggerWindowState.Failed -> PlanRowStatus.Failed
    last?.state == TriggerWindowState.Unknown -> PlanRowStatus.ResultPending
    else -> PlanRowStatus.Paused
}

/** 最近窗口的比较:先按认领时间,再按到期时间,和 [TriggerSnapshot.recentWindows] 的排序一致。 */
private val LATEST_WINDOW_ORDER: Comparator<TriggerWindow> =
    compareBy<TriggerWindow> { it.claimedAtMs }.thenBy { it.dueAtMs }

/**
 * 计划最近的一次窗口:优先在途窗口,其余按认领时间、再按到期时间取最新(和 [TriggerSnapshot.recentWindows] 一致)。
 * 在途窗口正常就是最近认领的一次(一次没收尾不会认领新的一次),手动执行结束得早、原时段之后才被认领时也会选它;
 * 但一条比最近记录还早的未收尾记录不能盖住之后才结束的窗口,否则分段、行状态和轮询会互相矛盾。
 * 不能按到期时间选:原时段的到期时间更早,会选到已结束的手动执行窗口。
 */
internal fun latestPlanWindow(windows: List<TriggerWindow>, planId: String): TriggerWindow? {
    val mine = windows.filter { it.triggerId == planId }
    val latest = mine.maxWithOrNull(LATEST_WINDOW_ORDER) ?: return null
    return mine.filter { it.state in RUN_IN_FLIGHT && it.claimedAtMs >= latest.claimedAtMs }
        .maxWithOrNull(LATEST_WINDOW_ORDER) ?: latest
}

/**
 * 开关能不能拨。已停用、一次性(没有间隔和日历时间)且 nextAt 已过的计划一律不能重新打开:
 * 它可能因为手动执行还在「运行中」,或上次失败/跳过留在「已完成」;打开会按过期的 nextAt 重排闹钟而误触发。
 * 其余交给 [canToggle],循环计划和未到点计划保持原行为。
 */
internal fun canTogglePlan(plan: TriggerDefinition, windows: List<TriggerWindow>, nowMs: Long): Boolean =
    if (!plan.enabled && plan.intervalMs == null && plan.calendarTime == null && plan.nextAtMs <= nowMs) false
    else plan.canToggle(windows)

/** 列表里的时间:今天、明天直接写,其余日期用界面语言的中等格式;钟点跟系统的 12/24 小时制。 */
internal fun formatPlanTime(ms: Long, use24Hour: Boolean): String {
    val zdt = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    val date = PlanTimeFormat.formatFriendlyDate(zdt.toLocalDate(), java.time.LocalDate.now(zdt.zone), tr(R.string.plans_today), tr(R.string.plans_tomorrow), uiLocale())
    return "$date ${ClockFormat.formatTime(zdt.toLocalTime(), use24Hour, uiLocale())}"
}

/** 列表里用到的小应用 id → 名字;没有小应用的计划时不去读登记,读不出来就都用 id。 */
private fun miniAppNames(context: Context, plans: List<TriggerDefinition>): Map<String, String> {
    if (plans.none { it.miniappId != null }) return emptyMap()
    return runCatching { com.wangzan101.mika.miniapp.MiniApps.get(context).store.list().associate { it.id to it.name } }
        .getOrDefault(emptyMap())
}

/**
 * 数据来源排的计划 id → 给人看的标题（数据来源自己的名字，见 [com.wangzan101.mika.core.miniapp.Feeds.planTitle]）；
 * 计划的 goal 是给无人在场的 Run 的，带着固定收尾和小应用 id。没有这类计划时不读清单，读不出来的就不在表里、照旧显示 goal。
 */
private fun feedPlanTitles(context: Context, plans: List<TriggerDefinition>): Map<String, String> {
    val feedPlans = plans.filter { it.miniappId != null && it.miniappFeed != null }
    if (feedPlans.isEmpty()) return emptyMap()
    val store = runCatching { com.wangzan101.mika.miniapp.MiniApps.get(context).store }.getOrNull() ?: return emptyMap()
    val manifests = feedPlans.mapNotNull { it.miniappId }.distinct().associateWith { id -> runCatching { store.manifest(id) }.getOrNull() }
    return feedPlans.mapNotNull { plan ->
        com.wangzan101.mika.core.miniapp.Feeds.planTitle(plan, manifests[plan.miniappId])?.let { plan.id to it }
    }.toMap()
}

/**
 * 什么时候跑,用人话写:「每天 08:00」「周一、周三 08:00」「每 30 分钟」「12月15日 09:00」。
 * 时区和手机不同时才在后面写上;一次性的写日期和时刻,不再另写「下次」。
 */
internal fun planRepeatText(plan: TriggerDefinition, use24Hour: Boolean): String {
    val zone = plan.calendarZone.takeIf { plan.calendarTime != null && it != ZoneId.systemDefault().id }?.let { " ($it)" }.orEmpty()
    return when {
        plan.calendarTime != null -> {
            val days = if (plan.calendarDays.isEmpty()) tr(R.string.plans_every_day) else plan.calendarDays.joinToString(tr(R.string.list_sep)) {
                if (it in 1..7) java.time.DayOfWeek.of(it).getDisplayName(java.time.format.TextStyle.SHORT, uiLocale()) else "?"
            }
            "$days ${plan.calendarClocks().joinToString(tr(R.string.list_sep))}$zone"
        }
        plan.intervalMs != null -> trPlural(R.plurals.plans_every_minutes, (plan.intervalMs!! / 60_000).toInt())
        // 实际会跑的时刻:被「只在这段时间运行」推后的照推后的写,已到点的写现在
        else -> tr(R.string.plans_once_at, formatPlanTime(upcoming(plan, System.currentTimeMillis(), 1).firstOrNull() ?: plan.nextAtMs, use24Hour))
    }
}

/** 上次结果:时间、结果;那次检查记下了值时一起显示(检查失败、结果未知的那一次没有值,不拿更早的充数)。 */
private fun lastResult(plan: TriggerDefinition, w: TriggerWindow, use24Hour: Boolean): String {
    val value = plan.lastValue?.takeIf { w.state in setOf(TriggerWindowState.Skipped, TriggerWindowState.ActionDispatched, TriggerWindowState.Delivered) }
    return if (value != null) tr(R.string.plans_last_value, formatPlanTime(w.dueAtMs, use24Hour), windowLabel(w), value)
    else tr(R.string.plans_last, formatPlanTime(w.dueAtMs, use24Hour), windowLabel(w))
}

private fun windowLabel(w: TriggerWindow): String = when (w.state) {
    TriggerWindowState.Delivered -> tr(R.string.plans_delivered)
    TriggerWindowState.Skipped -> when (w.reason) {
        CONDITION_NOT_MET -> tr(R.string.plans_not_met)
        CONDITION_COOLDOWN -> tr(R.string.plans_cooldown)
        CONDITION_PLAN_EDITED -> tr(R.string.trace_cancelled)
        CONDITION_PLAN_DISABLED -> tr(R.string.trace_cancelled)
        // 任务计划到点但精确闹钟不可用:没自动启动,改发了「该做计划了」通知
        INEXACT_ALARM_SKIPPED -> tr(R.string.plans_inexact_alarm_skipped)
        else -> tr(R.string.plans_unchanged)
    }
    TriggerWindowState.Failed -> failedReason(w)?.let { tr(R.string.plans_failed_reason, it) } ?: tr(R.string.step_failed)
    TriggerWindowState.Unknown -> tr(R.string.plans_result_pending)
    TriggerWindowState.Claimed, TriggerWindowState.Dispatched, TriggerWindowState.ActionDispatched -> tr(R.string.plans_running_now)
}

/** 没成功的那一次记下的原因（设计稿 §17：计划页显示失败原因），压成一行；没记、只有空白或不是失败时为 null，照旧只写「没成功」。 */
internal fun failedReason(w: TriggerWindow): String? =
    w.reason?.takeIf { w.state == TriggerWindowState.Failed }?.trim()?.replace(Regex("\\s*\\n\\s*"), " ")?.ifBlank { null }

/**
 * 已启用计划到点且进入可执行窗口时重读。计划的最近一次（和列表的「上次」同一次）还没有定下来时也接着重读。
 * 只有送达、跳过、失败不会再变（和 `TriggerStore.mark` 一样）。
 * 「结果待确认」有两种：任务服务在结果存下后先停了，判完结局几秒内就改成送达或失败，要接着重读；
 * 派发前进程重启、派发出错记的那种永远定不下来。分不出是哪种，就从页面头一次看到它待确认算起，最多再重读 [pendingMaxMs]，过了当它定下了。
 */
internal class PlanRunsInFlight(private val pendingMaxMs: Long = PENDING_POLL_MAX_MS) {
    private val pendingSince = mutableMapOf<String, Long>()

    fun check(snapshot: TriggerSnapshot, nowMs: Long): Boolean {
        val latest = snapshot.windows.groupBy { it.triggerId }.mapNotNull { (planId, ws) -> latestPlanWindow(ws, planId) }
        val pending = latest.filter { it.state == TriggerWindowState.Unknown }.map { it.key }.toSet()
        pendingSince.keys.retainAll(pending)
        return latest.any { w ->
            when (w.state) {
                in SETTLED -> false
                TriggerWindowState.Unknown -> nowMs - pendingSince.getOrPut(w.key) { nowMs } < pendingMaxMs
                else -> true
            }
        } || snapshot.triggers.any { it.enabled && it.nextAtMs <= nowMs && it.executionAtOrAfter(nowMs) <= nowMs }
    }
}

private val SETTLED = setOf(TriggerWindowState.Delivered, TriggerWindowState.Skipped, TriggerWindowState.Failed)

/** 「结果待确认」最多跟着重读这么久：判结局（可能要再问一次模型）一般远用不了这么久。 */
private const val PENDING_POLL_MAX_MS = 3 * 60_000L

/** 有计划在跑时重读的间隔。 */
private const val PLAN_POLL_MS = 2_000L
