package com.wangzan101.mika.ui

import com.wangzan101.mika.diag.MikaLog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.lifecycleScope
import com.wangzan101.mika.BuildConfig
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.about.Diagnostics
import com.wangzan101.mika.about.DiagnosticsCollector
import com.wangzan101.mika.about.MikaLinks
import com.wangzan101.mika.about.QrImage
import com.wangzan101.mika.about.ReleaseInfo
import com.wangzan101.mika.about.StarPromptPolicy
import com.wangzan101.mika.about.StarPromptState
import com.wangzan101.mika.browser.UserBrowser
import com.wangzan101.mika.calls.CallStandbyRecoveryJob
import com.wangzan101.mika.calls.activeVoiceProfile
import com.wangzan101.mika.cap.phone.PhoneServices
import com.wangzan101.mika.cap.sandbox.AttachmentFailure
import com.wangzan101.mika.cap.phone.setup.DeveloperSettings
import com.wangzan101.mika.cap.phone.setup.PairingNotifier
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.CurrentChat
import com.wangzan101.mika.chat.SharedDraft
import com.wangzan101.mika.chat.SharedDraftImporter
import com.wangzan101.mika.task.ConfirmationNotifier
import com.wangzan101.mika.core.learn.replay.restored
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.i18n.AppLanguage
import com.wangzan101.mika.memory.MemoryRuntime
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.settings.Prerequisites
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.SystemStatusMonitor
import com.wangzan101.mika.privacy.PrivacyChatActivity
import com.wangzan101.mika.privacy.PrivacyId
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.task.OccurrenceState
import com.wangzan101.mika.task.ReminderOccurrences
import com.wangzan101.mika.task.TEST_REMINDER_PREFIX
import com.wangzan101.mika.task.linkedTaskGoalToStart
import com.wangzan101.mika.task.reminder.ReminderOccurrencePolicy
import com.wangzan101.mika.task.reminder.ReminderState
import com.wangzan101.mika.ui.components.KeyboardDismissArea
import com.wangzan101.mika.ui.components.SubPage
import com.wangzan101.mika.ui.components.glassSource
import com.wangzan101.mika.ui.components.rememberGlassBackdrop
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.zone.DualZoneShell
import com.wangzan101.mika.ui.zone.Zone
import com.wangzan101.mika.ui.zone.ZonePolicy
import com.wangzan101.mika.ui.zone.ZoneSwitch
import com.wangzan101.mika.ui.zone.zonePageKey
import com.wangzan101.mika.work.HandoverRequest
import com.wangzan101.mika.work.HandoverResult
import com.wangzan101.mika.work.WorkCenter
import com.wangzan101.mika.work.ui.HandoverDraft
import com.wangzan101.mika.work.ui.HandoverSheet
import com.wangzan101.mika.work.ui.WorkScreen
import com.wangzan101.mika.work.ui.WorkSendOutcome
import com.wangzan101.mika.work.ui.WorkSidebar
import com.wangzan101.mika.work.ui.rememberWorkUiState
import com.wangzan101.mika.work.ui.workSendOutcome
import com.wangzan101.mika.ui.theme.animationsOff
import com.wangzan101.mika.ui.theme.appearanceDark
import com.wangzan101.mika.ui.theme.systemBarsFor
import com.wangzan101.mika.voicecall.ui.VoiceCallDeps
import com.wangzan101.mika.task.screenConversations
import com.wangzan101.mika.voicecall.ui.VoiceCallBar
import com.wangzan101.mika.voicecall.ui.VoiceCallHost
import com.wangzan101.mika.voicecall.ui.VoiceCallScreen
import com.wangzan101.mika.voicecall.ui.liveCall
import com.wangzan101.mika.voicecall.ui.rememberVoiceCallController
import com.wangzan101.mika.voicecall.VoiceCallService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wangzan101.mika.about.ui.AboutCopy
import com.wangzan101.mika.about.ui.AboutScreen
import com.wangzan101.mika.about.ui.LicensesScreen
import com.wangzan101.mika.about.ui.StarPromptDialog
import com.wangzan101.mika.about.ui.UpdateMirrorsScreen
import com.wangzan101.mika.about.ui.UpdateReadyCapsule
import com.wangzan101.mika.about.ui.UpdateSheet
import com.wangzan101.mika.backup.BackupRestoreGate
import com.wangzan101.mika.backup.ui.BackupRestoredDialog
import com.wangzan101.mika.browser.ui.BrowserScreen
import com.wangzan101.mika.calls.ui.CallModeScreen
import com.wangzan101.mika.calls.ui.CallSettingsScreen
import com.wangzan101.mika.chat.ui.AttachFiles
import com.wangzan101.mika.chat.ui.ChatScreen
import com.wangzan101.mika.chat.ui.ChatWithDrawer
import com.wangzan101.mika.chat.ui.ShareContent
import com.wangzan101.mika.chat.ui.SourceScreen
import com.wangzan101.mika.chat.ui.SourceViewModel
import com.wangzan101.mika.chat.ui.draft
import com.wangzan101.mika.chat.ui.isShareIntent
import com.wangzan101.mika.chat.ui.readShare
import com.wangzan101.mika.chat.ui.shareCanRead
import com.wangzan101.mika.files.ui.FileLibraryScreen
import com.wangzan101.mika.memory.ui.MemoryDataScreen
import com.wangzan101.mika.memory.ui.rememberMemoryViewModel
import com.wangzan101.mika.memory.ui.MemoryPart
import com.wangzan101.mika.settings.ui.Fix
import com.wangzan101.mika.settings.ui.PersonaScreen
import com.wangzan101.mika.settings.ui.PhoneSetupScreen
import com.wangzan101.mika.settings.ui.SettingsPage
import com.wangzan101.mika.settings.ui.SettingsModelRoute
import com.wangzan101.mika.settings.ui.SettingsScreen
import com.wangzan101.mika.settings.ui.UsageScreen
import com.wangzan101.mika.settings.ui.models.ImageModelScreen
import com.wangzan101.mika.settings.ui.models.VideoModelScreen
import com.wangzan101.mika.settings.ui.models.ModelSetupScreen
import com.wangzan101.mika.settings.ui.models.ModelsScreen
import com.wangzan101.mika.settings.ui.models.refresh
import com.wangzan101.mika.setup.ui.Onboarding
import com.wangzan101.mika.setup.ui.OnboardingState
import com.wangzan101.mika.setup.ui.OnboardingStep
import com.wangzan101.mika.setup.ui.WelcomeScreen
import com.wangzan101.mika.task.ui.PlansScreen
import com.wangzan101.mika.task.ui.RunTimelineScreen
import com.wangzan101.mika.task.ui.RunTimelineViewModel
import com.wangzan101.mika.task.ui.TaskPlaybackScreen
import com.wangzan101.mika.task.ui.TaskReportScreen
import com.wangzan101.mika.task.ui.TaskReportViewModel
import com.wangzan101.mika.teach.ui.TeachScreen
import com.wangzan101.mika.voice.ui.RealtimeVoiceScreen
import com.wangzan101.mika.voice.ui.SpeechModelScreen
import com.wangzan101.mika.voice.ui.VoiceCatalogScreen
import com.wangzan101.mika.voice.ui.VoiceModelScreen
import com.wangzan101.mika.voice.ui.VoiceServicesScreen

class MainActivity : ComponentActivity() {
    private lateinit var monitor: SystemStatusMonitor
        private set
    private var requestedConversation by mutableStateOf<String?>(null)
    private var requestedCalls by mutableStateOf(false)
    private var requestedCallHistoryId by mutableStateOf<String?>(null)
    private var voiceCallSignal by mutableIntStateOf(0)
    private var requestedCallStandby by mutableStateOf(false)
    private var openTeach by mutableStateOf(false)
    private var requestedSharedDraft by mutableStateOf<SharedDraftRequest?>(null)
    /** 通知「去做」或「该做计划了」带进来的入口;界面可见后消费一次,路由到计划页并按需在可见 Activity 里启动关联任务。 */
    private var requestedReminder by mutableStateOf<ReminderOpenRequest?>(null)
    private var shareJob: Job? = null
    private var shareSerial = 0L
    private var shareInCurrent = false
    private var shareHandled = false
    private var verifiedShareUris: List<String> = emptyList()

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // 用户选过「不再询问」时系统不再弹窗,只能去设置里打开
        if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) openNotificationSettings()
        monitor.refresh()
    }

    // 安卓 12 及以前套上 App 里选的语言;13 起系统自己套
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            (application as MikaApp).chat.cancelPendingSharedDraft()
        }
        requestedConversation = intent.getStringExtra(EXTRA_OPEN_CONVERSATION)?.takeUnless { PrivacyId.isPrivacyId(it) }
        requestedCalls = intent.getBooleanExtra(EXTRA_OPEN_CALLS, false)
        requestedCallHistoryId = intent.getStringExtra(EXTRA_CALL_HISTORY_ID)
        takeVoiceCall(intent)
        takeCallStandby(intent)
        takeTeach(intent)
        takeReminderOpen(intent)
        restoreReminderOpen(savedInstanceState)
        shareInCurrent = savedInstanceState?.getBoolean(STATE_SHARE_IN_CURRENT, false) ?: false
        shareHandled = savedInstanceState?.getBoolean(STATE_SHARE_HANDLED, false) ?: false
        verifiedShareUris = savedInstanceState?.getStringArrayList(STATE_VERIFIED_SHARE_URIS).orEmpty()
        // 已处理完的分享在旋转/重建时不重复触发;真正的冷启动分享或尚未完成的后台分享继续收下。
        if (!shareHandled && (savedInstanceState == null || isShareIntent(intent))) {
            receiveShare(intent, inCurrentConversation = shareInCurrent)
        }
        if (!shareHandled) takeDraftText(intent)
        monitor = SystemStatusMonitor(this, PhoneServices.of(this).shellControl)
        val store = ProviderStore.get(this)
        setContent {
            // 外观按设置来,改了当场换;系统栏图标的深浅跟着界面
            val dark = appearanceDark()
            LaunchedEffect(dark) { systemBarsFor(dark) }
            MikaTheme(dark = dark, reduceMotion = animationsOff(this)) {
                // 在输入框外面点一下或拖动就收起键盘,全 App 统一
                KeyboardDismissArea(Modifier.fillMaxSize()) {
                    MikaRoot(
                        store, monitor, ::perform, requestedConversation, { requestedConversation = null },
                        requestedCalls, requestedCallHistoryId, { requestedCalls = false; requestedCallHistoryId = null },
                        voiceCallSignal,
                        requestedSharedDraft,
                        onSharedDraftOpened = { accepted, draft ->
                            requestedSharedDraft = null
                            shareHandled = true
                            // 处理完后换掉 intent,避免后续旋转屏幕再次把这次分享当成新分享或重复弹失败提示。
                            setIntent(Intent(this@MainActivity, MainActivity::class.java))
                            if (!accepted) {
                                (application as MikaApp).sharedDrafts.discard(draft.attachments)
                                Toast.makeText(this@MainActivity, R.string.share_draft_failed, Toast.LENGTH_SHORT).show()
                            }
                        },
                        openTeach = openTeach,
                        onTeachOpened = { openTeach = false },
                        requestedCallStandby = requestedCallStandby,
                        onCallStandbyOpened = { requestedCallStandby = false },
                        requestedReminder = requestedReminder,
                        onReminderOpened = { requestedReminder = null },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (Build.VERSION.SDK_INT >= 35) {
            setIntent(intent, runCatching { currentCaller }.getOrNull())
        } else {
            setIntent(intent)
        }
        val app = application as MikaApp
        shareJob?.cancel()
        // 隐私对话编号(pv_)绝不进全局对话区/干事区:入口就忽略,不打开、不取消草稿
        requestedConversation = intent.getStringExtra(EXTRA_OPEN_CONVERSATION)?.takeUnless { PrivacyId.isPrivacyId(it) }
        requestedCalls = intent.getBooleanExtra(EXTRA_OPEN_CALLS, false)
        requestedCallHistoryId = intent.getStringExtra(EXTRA_CALL_HISTORY_ID)
        if (requestedConversation != null || intent.getBooleanExtra(EXTRA_OPEN_TEACH, false)) {
            app.chat.cancelPendingSharedDraft()
        }
        takeVoiceCall(intent)
        takeCallStandby(intent)
        takeTeach(intent)
        takeReminderOpen(intent)
        requestedSharedDraft?.let { app.sharedDrafts.discard(it.draft.attachments) }
        requestedSharedDraft = null
        // 界面已在后台存活时收到分享:放入当前打开的会话,而不是新建会话。
        shareInCurrent = true
        shareHandled = false
        verifiedShareUris = emptyList()
        receiveShare(intent, inCurrentConversation = true)
        takeDraftText(intent)
    }

    /** 别处（小应用的「问 Mika」）要开一个新对话并预填输入框：和分享来的文字走同一条路，处理完同样换掉 intent。 */
    private fun takeDraftText(intent: Intent) {
        val text = intent.getStringExtra(EXTRA_DRAFT_TEXT)?.takeIf { it.isNotBlank() } ?: return
        requestedSharedDraft = SharedDraftRequest(SharedDraft("", text), ++shareSerial, inCurrentConversation = false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_SHARE_IN_CURRENT, shareInCurrent)
        outState.putBoolean(STATE_SHARE_HANDLED, shareHandled)
        if (!shareHandled && verifiedShareUris.isNotEmpty()) {
            outState.putStringArrayList(STATE_VERIFIED_SHARE_URIS, ArrayList(verifiedShareUris))
        }
        // 还没消费完的提醒入口存下来:冷启动后还没来得及 ON_RESUME 就旋转时不丢;消费后 requestedReminder 已清空,不会再存
        requestedReminder?.let { req ->
            outState.putBundle(STATE_REMINDER_OPEN, Bundle().apply {
                putString(STATE_REMINDER_OPEN_KEY, req.key)
                putInt(STATE_REMINDER_OPEN_GENERATION, req.generation)
                putString(STATE_REMINDER_OPEN_TRIGGER_ID, req.triggerId)
                putString(STATE_REMINDER_OPEN_ACTION, req.action)
            })
        }
    }

    private fun rejectShare() {
        shareHandled = true
        setIntent(Intent(this, MainActivity::class.java))
        Toast.makeText(this, R.string.share_draft_failed, Toast.LENGTH_SHORT).show()
    }

    private fun receiveShare(intent: Intent, inCurrentConversation: Boolean) {
        val content = readShare(intent) ?: return
        shareJob?.cancel()
        when (content) {
            ShareContent.Rejected -> rejectShare()
            is ShareContent.Text -> requestedSharedDraft = SharedDraftRequest(SharedDraft("", content.text), ++shareSerial, inCurrentConversation)
            is ShareContent.Files -> {
                val uriStrings = content.uris.map { it.toString() }
                if (verifiedShareUris != uriStrings && content.uris.any { !shareCanRead(intent, it, content.clipUris) }) {
                    return rejectShare()
                }
                verifiedShareUris = uriStrings
                shareJob = lifecycleScope.launch {
                    // 分享来的是一份技能(SKILL.md、.skill,或带 SKILL.md 的 zip):直接打开「导入技能」预览,不进对话
                    if (content.uris.size == 1) {
                        val skill = withContext(Dispatchers.IO) {
                            runCatching { com.wangzan101.mika.skills.SkillImportFlow.readUri(this@MainActivity, content.uris[0]) }.getOrNull()
                                ?.takeIf { (name, bytes) -> com.wangzan101.mika.skills.SkillImportFlow.looksLikeSkill(name, bytes) }
                        }
                        if (skill != null) {
                            shareHandled = true
                            setIntent(Intent(this@MainActivity, MainActivity::class.java))
                            com.wangzan101.mika.memory.MemoryRuntime.of(this@MainActivity).requestOpen(com.wangzan101.mika.memory.MemoryOpen(
                                import = com.wangzan101.mika.skills.ui.SkillImportRequest(fileName = skill.first, bytes = skill.second)))
                            return@launch
                        }
                    }
                    val prepared = SharedDraftImporter(this@MainActivity, (application as MikaApp).sharedDrafts)
                        .attachments(content.text, content.uris, content.type)
                    if (prepared == null) rejectShare()
                    else requestedSharedDraft = SharedDraftRequest(
                        prepared.draft, ++shareSerial, inCurrentConversation,
                        rejected = prepared.failures, overLimit = content.overLimit,
                    )
                }
            }
        }
    }

    private var updateWatch: Job? = null

    override fun onStart() {
        super.onStart()
        // 主人亲手打开 Mika:清掉「系统里被主动停止」的记录,按已有授权重新排上来电待命的周期检查
        CallStandbyRecoveryJob.onOwnerOpenedApp(application as MikaApp)
        monitor.start()
        // 每次打开都悄悄查一次新版本(两分钟内连着打开的只查一次),失败不吭声
        val app = application as MikaApp
        val check = app.updates.autoCheckInBackground()
        updateWatch = lifecycleScope.launch {
            check.join()
            app.automaticUpdates.watch(app.updates.state)
        }
        // 电脑连接开着、服务却不在(被系统停过、从后台没能起来):界面在前台时补起来
        (application as MikaApp).mcp.ensureRunning()
        // 远程渠道的保活服务同理:Android 12+ 后台拉不起来,回到前台一并补上
        (application as MikaApp).channels.ensureRunning()
        // 启动时因为连着崩跳过的主动能力,用户亲手打开后补上
        (application as MikaApp).resumeSkippedAutoStart()
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        monitor.refresh()
    }

    override fun onStop() {
        updateWatch?.cancel()
        monitor.stop()
        foreground = false
        super.onStop()
    }

    override fun onDestroy() {
        shareJob?.cancel()
        // 还没绑到对话的私有副本随这次接收结束清掉;已接受的草稿由 CurrentChat 恢复,不在这里删除。
        requestedSharedDraft?.let { (application as MikaApp).sharedDrafts.discard(it.draft.attachments) }
        requestedSharedDraft = null
        if (isFinishing) {
            (application as MikaApp).chat.cancelPendingSharedDraft()
        }
        super.onDestroy()
    }

    private val phone get() = PhoneServices.of(this)

    private fun perform(fix: Fix) {
        when (fix) {
            Fix.OpenAccessibility -> open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Fix.OpenAppInfo -> open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            Fix.AllowNotifications -> {
                val needsGrant = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                if (needsGrant) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) else openNotificationSettings()
            }
            Fix.OpenAttentionChannel -> openChannelSettings(TaskService.CHANNEL_ATTENTION)
            Fix.OpenResultChannel -> openChannelSettings(TaskService.CHANNEL_RESULT)
            Fix.OpenPairingChannel -> openChannelSettings(PairingNotifier.ensureChannel(this).id)
            Fix.AddModel -> Unit // 设置页自己处理
            // 换页由 MikaRoot 处理
            Fix.OpenPhoneSetup, Fix.OpenPhoneHelper, Fix.RepairPhoneHelper -> Unit
            Fix.RetryPhoneHelper -> phone.pairing.scope.launch {
                phone.sharedShell.reconnect()
                phone.shellControl.retry()
            }
            Fix.OpenAboutPhone -> openFirst(DeveloperSettings.aboutPhone())
            Fix.OpenDeveloperOptions -> openFirst(DeveloperSettings.developerOptionsPage())
            Fix.OpenUsbDebugging -> openFirst(DeveloperSettings.usbDebuggingPage())
            Fix.OpenWirelessDebugging -> openFirst(DeveloperSettings.wirelessDebuggingPage())
            Fix.OpenWifi -> openFirst(DeveloperSettings.wifiPage())
        }
    }

    private fun appNotificationSettings() =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)

    private fun openNotificationSettings() = open(appNotificationSettings())

    /** 直接打开某个通知频道的设置页;系统没有这个页面时退回应用通知总页。 */
    private fun openChannelSettings(channelId: String) {
        val channelPage = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName).putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
        firstThatStarts(listOf(channelPage, appNotificationSettings())) { intent ->
            if (intent.resolveActivity(packageManager) == null) false
            else try { startActivity(intent); true } catch (e: ActivityNotFoundException) { false }
        }
    }

    /** 依次试,第一个能打开的就用:各家设置页不一定都认同一个入口。 */
    private fun openFirst(intents: List<Intent>) {
        val hit = intents.firstOrNull { it.resolveActivity(packageManager) != null } ?: intents.last()
        open(hit)
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            MikaLog.w(TAG, "no activity for ${intent.action}", e)
        }
    }

    private fun takeTeach(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_OPEN_TEACH, false)) return
        openTeach = true
        (application as MikaApp).teach.prefill(intent.getStringExtra(EXTRA_TEACH_GOAL))
        intent.removeExtra(EXTRA_OPEN_TEACH)
    }

    /**
     * 通知「去做」/任务计划提示带来的入口:读一次就摘掉 extras,旋转重建不重复消费(关联任务是否已启动由 occurrence 账本再兜一层)。
     * 只记下请求,真正打开计划页、以及是否启动关联任务,都等界面可见后在 [MikaRoot] 里做。
     */
    private fun takeReminderOpen(intent: Intent) {
        val key = intent.getStringExtra(com.wangzan101.mika.task.reminder.ReminderIntents.EXTRA_OPEN_REMINDER_KEY)
        val zone = intent.getStringExtra(com.wangzan101.mika.task.reminder.ReminderIntents.EXTRA_OPEN_ZONE)
        if (key == null && zone == null) return
        requestedReminder = ReminderOpenRequest(
            key = key,
            generation = intent.getIntExtra(com.wangzan101.mika.task.reminder.ReminderIntents.EXTRA_OPEN_REMINDER_GENERATION, 0),
            triggerId = intent.getStringExtra(com.wangzan101.mika.task.reminder.ReminderIntents.EXTRA_OPEN_REMINDER_TRIGGER_ID),
            action = intent.getStringExtra(com.wangzan101.mika.task.reminder.ReminderIntents.EXTRA_OPEN_REMINDER_ACTION),
        )
        listOf(
            com.wangzan101.mika.task.reminder.ReminderIntents.EXTRA_OPEN_ZONE,
            com.wangzan101.mika.task.reminder.ReminderIntents.EXTRA_OPEN_REMINDER_KEY,
            com.wangzan101.mika.task.reminder.ReminderIntents.EXTRA_OPEN_REMINDER_GENERATION,
            com.wangzan101.mika.task.reminder.ReminderIntents.EXTRA_OPEN_REMINDER_TRIGGER_ID,
            com.wangzan101.mika.task.reminder.ReminderIntents.EXTRA_OPEN_REMINDER_ACTION,
        ).forEach { intent.removeExtra(it) }
    }

    /**
     * 旋转重建时取回还没消费的提醒入口(extras 在 [takeReminderOpen] 已摘掉,不能靠它们)。已消费完的不会存。
     */
    private fun restoreReminderOpen(state: Bundle?) {
        if (requestedReminder != null) return
        val saved = state?.getBundle(STATE_REMINDER_OPEN) ?: return
        requestedReminder = ReminderOpenRequest(
            key = saved.getString(STATE_REMINDER_OPEN_KEY),
            generation = saved.getInt(STATE_REMINDER_OPEN_GENERATION, 0),
            triggerId = saved.getString(STATE_REMINDER_OPEN_TRIGGER_ID),
            action = saved.getString(STATE_REMINDER_OPEN_ACTION),
        )
    }

    /** 胶囊菜单「语音聊天」直开:信号 +1 交给界面层;读一次就摘掉,旋转不重复触发。 */
    private fun takeVoiceCall(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_OPEN_VOICE_CALL, false)) return
        voiceCallSignal++
        intent.removeExtra(EXTRA_OPEN_VOICE_CALL)
    }

    /** 待命通知「去处理」直开电话页的待命检查:一次性请求,电话页打开检查页后清掉;读一次就摘掉,旋转不重复触发。 */
    private fun takeCallStandby(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_OPEN_CALL_STANDBY, false)) return
        requestedCallStandby = true
        intent.removeExtra(EXTRA_OPEN_CALL_STANDBY)
    }

    companion object {
        const val EXTRA_OPEN_CONVERSATION = "open_conversation"
        /** 开一个新对话，输入框里预填这段文字（不发出）。 */
        const val EXTRA_DRAFT_TEXT = "draft_text"
        const val EXTRA_OPEN_CALLS = "open_calls"
        const val EXTRA_CALL_HISTORY_ID = "call_history_id"
        const val EXTRA_OPEN_CALL_STANDBY = "open_call_standby"
        const val EXTRA_OPEN_TEACH = "open_teach"
        const val EXTRA_TEACH_GOAL = "teach_goal"
        const val EXTRA_OPEN_VOICE_CALL = "open_voice_call"
        private const val STATE_SHARE_IN_CURRENT = "share_in_current"
        private const val STATE_SHARE_HANDLED = "share_handled"
        private const val STATE_VERIFIED_SHARE_URIS = "verified_share_uris"
        private const val STATE_REMINDER_OPEN = "reminder_open"
        private const val STATE_REMINDER_OPEN_KEY = "key"
        private const val STATE_REMINDER_OPEN_GENERATION = "generation"
        private const val STATE_REMINDER_OPEN_TRIGGER_ID = "trigger_id"
        private const val STATE_REMINDER_OPEN_ACTION = "action"
        private const val TAG = "MikaMain"

        /** 主界面(聊天)此刻是否在前台可见。任务完成时据此决定要不要弹完成通知(#731)。 */
        @Volatile var foreground: Boolean = false
    }
}

/**
 * 打开网页链接(GitHub、X、说明文档等):Mika 自带浏览器,网页一律在内置浏览器的新标签页里打开;
 * 不是网页的链接(或内置浏览器还没准备好)才交给系统。
 */
internal fun openInBrowser(context: Context, url: String) {
    val web = url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)
    if (web && InAppLinks.open?.invoke(url) == true) return
    openInSystemBrowser(context, url)
}

/** 内置浏览器打开网页的入口,由主界面在显示时挂上。 */
internal object InAppLinks {
    @Volatile var open: ((String) -> Boolean)? = null
}

/** 一定用系统浏览器打开:登录授权页要回跳 Mika,得走系统浏览器。 */
internal fun openInSystemBrowser(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, AboutCopy.NO_BROWSER, Toast.LENGTH_SHORT).show()
    }
}

/** GitHub 安卓 App 的包名。 */
private const val GITHUB_APP_PACKAGE = "com.github.android"

/** 打开 GitHub 链接:装了 GitHub App 就跳 App(点 Star 更顺手),没装或打不开才退回内置浏览器。 */
internal fun openGitHub(context: Context, url: String) {
    if (context.packageManager.getLaunchIntentForPackage(GITHUB_APP_PACKAGE) != null) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            setPackage(GITHUB_APP_PACKAGE)
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
            return
        } catch (_: ActivityNotFoundException) {
            // 装了但这一版认不了这个链接,退回内置浏览器
        }
    }
    openInBrowser(context, url)
}

/** 依次试 [candidates],第一个 [start] 成功的就停;都不行返回 false。系统设置页各家不一定都有,靠这个退回通用页。 */
internal fun <T> firstThatStarts(candidates: List<T>, start: (T) -> Boolean): Boolean = candidates.any(start)

/** 通知「去做」/任务计划提示带进来的入口。key 为空(任务计划通知)时只打开计划页。 */
internal data class ReminderOpenRequest(
    val key: String?,
    val generation: Int,
    val triggerId: String?,
    val action: String?,
)

/** 已在可见界面为某次 occurrence 记下「去做」后要启动的关联任务;启动失败时用来回滚账本。 */
private data class LinkedTaskStart(
    val key: String,
    val generation: Int,
    val goal: String,
    val threadId: String,
    val previousAction: String?,
    val previousHandledAtMs: Long?,
    val previousHandledAtGeneration: Int?,
)

/**
 * 可见界面消费「去做」:在 occurrence 账本里原子地把 handledAction 记成 open(幂等,已完成不动),
 * 并返回这一代次需要启动的关联任务(同一 occurrence 同一代次只启动一次;测试提醒/只打开计划不启动)。
 */
private suspend fun openReminder(context: Context, request: ReminderOpenRequest): LinkedTaskStart? {
    val key = request.key ?: return null
    var start: LinkedTaskStart? = null
    var testOpened = false
    withContext(Dispatchers.IO) {
        runCatching {
            ReminderOccurrences.default(context).update(key) { current ->
                if (current.state == OccurrenceState.Done) return@update null
                if (current.triggerId.startsWith(TEST_REMINDER_PREFIX)) testOpened = true
                val goal = linkedTaskGoalToStart(current)
                if (goal != null) start = LinkedTaskStart(
                    key = key, generation = current.generation, goal = goal, threadId = current.threadId,
                    previousAction = current.handledAction, previousHandledAtMs = current.handledAtMs,
                    previousHandledAtGeneration = current.handledAtGeneration,
                )
                ReminderOccurrencePolicy.open(current, System.currentTimeMillis(), current.generation)
            }
        }.onFailure { MikaLog.w("MikaMain", "could not record reminder open", it) }
        if (testOpened) runCatching { ReminderState.markTestResult(context, ReminderState.TEST_RESULT_OPENED) }
    }
    return start
}

/** 「去做」记下后启动关联任务失败:把这一代次的动作回执还原,用户再点还能重试。 */
private suspend fun rollbackReminderOpen(context: Context, start: LinkedTaskStart) {
    withContext(Dispatchers.IO) {
        runCatching {
            ReminderOccurrences.default(context).update(start.key) { current ->
                if (current.generation != start.generation) return@update null
                current.copy(
                    handledAction = start.previousAction,
                    handledAtMs = start.previousHandledAtMs,
                    handledAtGeneration = start.previousHandledAtGeneration,
                )
            }
        }.onFailure { MikaLog.w("MikaMain", "could not roll back reminder open", it) }
    }
}

private data class SharedDraftRequest(
    val draft: SharedDraft,
    val serial: Long,
    val inCurrentConversation: Boolean = false,
    val rejected: List<AttachmentFailure> = emptyList(),
    val overLimit: Int = 0,
)

/**
 * 页面切换:对话页是根,侧栏和设置等入口把页面压进 [NavStack],返回键和页面上的返回按钮都走 [NavStack.back]。
 * 各页面只通过回调进出,不知道彼此。
 */
@Composable
private fun MikaRoot(
    store: ProviderStore,
    monitor: SystemStatusMonitor,
    activityFix: (Fix) -> Unit,
    requestedConversation: String?,
    onConversationOpened: () -> Unit,
    requestedCalls: Boolean,
    requestedCallHistoryId: String?,
    onCallsOpened: () -> Unit,
    voiceCallSignal: Int,
    sharedDraft: SharedDraftRequest?,
    onSharedDraftOpened: (Boolean, SharedDraft) -> Unit,
    openTeach: Boolean,
    onTeachOpened: () -> Unit,
    requestedCallStandby: Boolean = false,
    onCallStandbyOpened: () -> Unit = {},
    requestedReminder: ReminderOpenRequest? = null,
    onReminderOpened: () -> Unit = {},
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var focusedCallHistoryId by remember { mutableStateOf<String?>(null) }
    // 双区:当前区;对话区和干事区各有一个页面栈、各一套页面状态(键带区前缀),切区不互相清状态
    var zone by rememberSaveable { mutableStateOf(Zone.Chat) }
    val chatNav = rememberNavStack(Route.Chat)
    val workNav = rememberNavStack(Route.Work)
    val chatStates = rememberPageStates(keep = { it == zonePageKey(Zone.Chat, Route.Chat.name) })
    val workStates = rememberPageStates(keep = { it == zonePageKey(Zone.Work, Route.Work.name) })
    // 切区前先收起键盘、清焦点:避免输入法卡在另一个区的输入栏上,也让两区各自保留草稿
    fun clearInput() {
        focusManager.clearFocus()
        keyboard?.hide()
    }
    fun switchZone(target: Zone) {
        if (target == zone) return
        clearInput()
        zone = target
    }
    var filesFromDrawer by rememberSaveable { mutableStateOf(false) }
    var filesConversation by rememberSaveable { mutableStateOf<String?>(null) }
    // 从设置页「重新配对」进来时先回到配对一步
    var setupRepair by rememberSaveable { mutableStateOf(false) }
    // 首次上手正在走哪一步;为空时不在上手流程里。配置模型页从哪儿来就回哪儿去
    var onboarding by rememberSaveable { mutableStateOf<OnboardingStep?>(null) }
    // 升级后第一次打开弹「求 Star」;点过 Star 或看过了就不再弹
    var starPrompt by remember { mutableStateOf(false) }
    // 点「去 GitHub」后先收起弹窗,等用户回到对话页再弹最后一次
    var starAwaitingReturn by remember { mutableStateOf(false) }
    // 走内置浏览器:从浏览器返回对话页(导航变回 Chat)就重弹一次
    LaunchedEffect(chatNav.current) {
        if (starAwaitingReturn && chatNav.current == Route.Chat) {
            starPrompt = true
            starAwaitingReturn = false
        }
    }
    // 跳外部 GitHub App:切回 Mika、且已在对话页就重弹一次
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (starAwaitingReturn && chatNav.current == Route.Chat) {
            starPrompt = true
            starAwaitingReturn = false
        }
    }
    // 别处要直接打开的设置子页(手机操作、侧栏的常用任务);设置页接手后清空
    var settingsOpen by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    // 打开时要亮出的那一行(SettingsFocusKey);随 settingsOpen 一起交给设置页
    var settingsFocus by rememberSaveable { mutableStateOf<String?>(null) }
    val onFix: (Fix) -> Unit = { fix ->
        // 设置/手机操作从哪个区进去就压进哪个区的栈,返回回到进来的那页
        val push: (Route) -> Unit = { route -> if (zone == Zone.Work) workNav.push(route) else chatNav.push(route) }
        when (fix) {
            Fix.AddModel -> push(Route.Models)
            Fix.OpenPhoneSetup, Fix.RepairPhoneHelper -> {
                setupRepair = fix == Fix.RepairPhoneHelper
                push(Route.PhoneSetup)
            }
            // Shizuku 没装、没授权:去手机操作页,Shizuku 那一行就在连接方式里
            Fix.OpenPhoneHelper -> {
                settingsOpen = SettingsPage.PhoneOps
                push(Route.Settings)
            }
            else -> activityFix(fix)
        }
    }
    var runId by rememberSaveable { mutableStateOf<String?>(null) }
    // 「运行过程」是从通话页点开的:返回时调它把通话页亮回来;从别处打开时为 null
    var reportRunId by rememberSaveable { mutableStateOf<String?>(null) }
    var playbackScreenshotId by rememberSaveable { mutableStateOf<Int?>(null) }
    var sourceRunId by rememberSaveable { mutableStateOf<String?>(null) }
    var sourceLegacyText by rememberSaveable { mutableStateOf<String?>(null) }
    val status by monitor.status.collectAsState()
    val roles by store.roles.collectAsState()
    val hasMain = roles.hasMain
    val check = Prerequisites.check(status, hasMain)
    val app = context.applicationContext as MikaApp
    // 干事区的聚合入口(线程/交接/只读日历)和界面状态(看哪个线程、是否在看日历);由这里持有,切区/换页不丢
    val workCenter = remember(app) { WorkCenter.of(app) }
    val workUi = rememberWorkUiState()
    val uiScope = rememberCoroutineScope()
    // 「交给干事」面板:从对话页 onHandover 打开;确认后经 HandoverOps 派给干事,成功就切到干事区对应线程
    var handoverDraft by remember { mutableStateOf<HandoverDraft?>(null) }
    var handoverBusy by remember { mutableStateOf(false) }
    var handoverError by remember { mutableStateOf<String?>(null) }
    // 对话区 / 干事区之间只由显式动作切:先收键盘、清焦点,再把目标区的栈回到根
    fun openChatConversation(id: String) {
        clearInput()
        app.chat.openConversation(id)
        // 从干事区里跳去对话(计划/通知/设置):干事栈收回根、详情/日历合上,下次切回干事区是首页而不是停在半路
        if (zone == Zone.Work) {
            workNav.reset()
            workUi.openToday()
        }
        zone = Zone.Chat
        chatNav.reset()
    }
    fun openWorkThread(id: String) {
        clearInput()
        runCatching { workCenter.threads.ensure(id) }
        workUi.openThread(id)
        zone = Zone.Work
        workNav.reset()
    }
    /** 通知/深链/计划带到某个对话:查 ConversationStore 的区标记——work 落干事区对应线程,chat 或缺省落对话区;隐私编号忽略。 */
    fun openConversationByZone(id: String) {
        // 隐私对话(pv_)不进对话区也不进干事区;空编号/未知一律忽略,不打开任何线程
        if (!com.wangzan101.mika.ui.zone.conversationOpenable(id)) return
        val tag = runCatching { ConversationStore.shared(context).zone(id) }.getOrNull()
        if (com.wangzan101.mika.ui.zone.zoneForConversation(tag) == Zone.Work) openWorkThread(id) else openChatConversation(id)
    }
    /** 干事区「问 Mika」:切到对话区,在新对话输入框预填一句;不自动发送,不把干事内容写进对话历史。 */
    fun askMika(text: String) {
        val question = text.trim()
        if (question.isEmpty()) return
        clearInput()
        if (app.chat.openSharedDraft(SharedDraft("", question), inCurrentConversation = false)) {
            if (zone == Zone.Work) workNav.reset()
            zone = Zone.Chat
            chatNav.reset()
        }
    }
    /** 隐私对话入口(P4):打开密码锁独立的 PrivacyChatActivity;不传任何 extras,不与主界面/全局对话共享状态。 */
    val openPrivacy: () -> Unit = {
        runCatching { context.startActivity(Intent(context, PrivacyChatActivity::class.java)) }
            .onFailure { error -> com.wangzan101.mika.diag.MikaLog.w("MikaMain", "could not open privacy chat", error) }
    }
    /** 从任务/结果卡/内部请求来的页压进当前区的栈(设置、技能、教 Mika、浏览器等在两区都能到)。 */
    fun pushActive(route: Route) {
        if (zone == Zone.Work) workNav.push(route) else chatNav.push(route)
    }
    val personasOn = FeatureFlags.get(context).persona()
    // 通话入口:输入栏常驻听筒按钮;信号一涨就亮出通话页(直开 extra 或按钮都行)
    var localVoiceCall by remember { mutableIntStateOf(0) }
    val voiceCallScope = rememberCoroutineScope()
    val voiceCallResumed = remember { MutableStateFlow(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { voiceCallResumed.value = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { voiceCallResumed.value = false }
    val voiceCallDeps = remember(app) {
        VoiceCallDeps(
            context = context,
            scope = voiceCallScope,
            appScope = app.appScope,
            profile = { app.calls.activeVoiceProfile() },
            credentials = { app.calls.voiceProfiles.credentials(it) },
            foregroundResumed = voiceCallResumed,
            desks = app.desks,
            conversationId = { app.chat.ui.value.conversationId },
            newConversation = { app.chat.claimConversation() },
            deskParent = { ConversationStore.shared(context).availableDeskParent(it) },
            turns = { ConversationStore.shared(context).turns(it) },
            // 通话里边说边存,从应用级作用域调过来:文件读写放到 IO 上
            appendTurn = { id, turn -> withContext(Dispatchers.IO) { ConversationStore.shared(context).append(id, turn) } },
            recordCall = { id, call -> withContext(Dispatchers.IO) { ConversationStore.shared(context).recordCall(id, call) } },
            attachService = { VoiceCallService.attach(context, it) },
            persona = { com.wangzan101.mika.frontdesk.deskPersona(app) },
            openConversation = { id ->
                app.chat.openConversation(id)
                if (zone == Zone.Work) workNav.reset()
                zone = Zone.Chat
                chatNav.reset()
            },
            // 运行过程压在通话页上面,返回就回到通话页
            openRun = { id ->
                runId = id
                zone = Zone.Chat
                chatNav.push(Route.Run)
            },
            calls = { ConversationStore.shared(context).observeCalls(it) },
            // 通话记录里点一条:到聊天里那一通开头(通话接着通,顶上有「通话中」那条)
            openCallRecord = { id, callId ->
                app.chat.openConversationAt(id, com.wangzan101.mika.chat.ui.ChatTarget.Call(callId))
                if (zone == Zone.Work) workNav.reset()
                zone = Zone.Chat
                chatNav.reset()
            },
            liveRun = { id -> app.taskState.run(id)?.runId?.value },
            screens = app.taskState.screenConversations(app.appScope),
            frames = { id -> app.taskState.run(id)?.frames },
            meter = { ConversationStore.shared(context).meter(it) },
        )
    }
    val voiceCall = rememberVoiceCallController(voiceCallDeps)
    // 查到的新版本:侧栏、设置首页、关于页的红点都看它
    val updateState by app.updates.state.collectAsState()
    val autoUpdate by app.automaticUpdates.enabled.collectAsState()
    val readyUpdate by app.automaticUpdates.ready.collectAsState()
    val mirrorEnabled by app.updateMirrors.enabled.collectAsState()
    val mirrors by app.updateMirrors.mirrors.collectAsState()
    // 通知/深链/分享带来的对话编号:查区标记,work 线程落干事区对应线程,其余(含 chat 和未知)落对话区
    LaunchedEffect(requestedConversation) {
        val id = requestedConversation
        if (id != null) {
            openConversationByZone(id)
            onConversationOpened()
        }
    }
    LaunchedEffect(requestedCalls, requestedCallHistoryId) {
        if (requestedCalls) {
            focusedCallHistoryId = requestedCallHistoryId
            switchZone(Zone.Chat)
            chatNav.push(Route.Calls)
            onCallsOpened()
        }
    }
    // 只负责把电话页摆到最上面;请求留到电话页真的打开检查页时才清(onCallStandbyOpened)
    LaunchedEffect(requestedCallStandby) {
        if (requestedCallStandby) {
            focusedCallHistoryId = null
            switchZone(Zone.Chat)
            chatNav.bringToTop(Route.Calls)
        }
    }
    // 求 Star:升级(版本号变大)才弹;第一次全新安装不弹,只记下当前版本
    LaunchedEffect(Unit) {
        val state = StarPromptState(context)
        val current = BuildConfig.VERSION_CODE
        val existing = store.roles.value.hasMain
        if (StarPromptPolicy.shouldShow(state.starred(), state.lastVersion(), current, existing)) {
            state.markShown(current)
            starPrompt = true
        } else if (!state.starred() && state.lastVersion() == 0) {
            state.markShown(current)
        }
    }
    LaunchedEffect(sharedDraft) {
        val draft = sharedDraft?.draft
        if (draft != null) {
            val accepted = app.chat.openSharedDraft(
                draft,
                inCurrentConversation = sharedDraft.inCurrentConversation,
                rejected = sharedDraft.rejected,
                overLimit = sharedDraft.overLimit,
            )
            if (accepted) {
                clearInput()
                if (zone == Zone.Work) workNav.reset()
                zone = Zone.Chat
                chatNav.reset()
            }
            onSharedDraftOpened(accepted, draft)
        }
    }
    // 消费任务或内部通知入口提交的自身操作请求。
    suspend fun openSelfFile(file: com.wangzan101.mika.self.SelfFileRequest) {
        if (!AttachFiles.openSent(context, file.conversationId, file.path)) {
            Toast.makeText(context, R.string.self_file_failed, Toast.LENGTH_SHORT).show()
        }
    }
    fun openSelfUrl(url: String, newTab: Boolean = false, show: Boolean = true) {
        pushActive(Route.Browser)
        val browser = UserBrowser.of(context)
        val error = if (newTab) browser.openInNewTab(url, select = show) else browser.open(url)
        error?.let { Toast.makeText(context, R.string.self_browser_failed, Toast.LENGTH_SHORT).show() }
    }
    fun openSelfLogin(host: String) {
        pushActive(Route.Browser)
        UserBrowser.of(context).openFavorite(com.wangzan101.mika.browser.FavoriteSite(host, loggedIn = false))
            ?.let { Toast.makeText(context, R.string.self_browser_failed, Toast.LENGTH_SHORT).show() }
    }
    // 设置、关于、说明里的网页链接都进内置浏览器;这样打开的,退到头就回原来的页面
    var browserReturn by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val open: (String) -> Boolean = { url -> browserReturn = true; openSelfUrl(url, newTab = true); true }
        InAppLinks.open = open
        onDispose { if (InAppLinks.open === open) InAppLinks.open = null }
    }
    val selfRequest by app.selfUi.request.collectAsState()
    LaunchedEffect(selfRequest?.id) {
        val r = selfRequest ?: return@LaunchedEffect
        when {
            r.url != null -> openSelfUrl(r.url, r.newTab, r.show)
            r.loginHost != null -> openSelfLogin(r.loginHost)
            r.file != null -> openSelfFile(r.file)
            r.screen != null -> pushActive(r.screen.route())
        }
        app.selfUi.consumed(r.id)
    }
    val release = remember { Build.VERSION.RELEASE }
    // 结果卡片上点了「看看」、或系统分享来技能文件:打开技能页
    val memoryRuntime = remember { MemoryRuntime.of(context) }
    val phoneSetup = remember { PhoneServices.of(context).setupPrompt }
    val openMemory by memoryRuntime.openRequest.collectAsState()
    LaunchedEffect(openMemory) { if (openMemory != null) pushActive(Route.Skills) }
    LaunchedEffect(openTeach) {
        if (openTeach) {
            pushActive(Route.Teach)
            onTeachOpened()
        }
    }
    // 提醒「去做」/任务计划提示:等界面真的可见(ON_RESUME)再消费;P3 起落到干事区的计划页(Work 栈里压入 Plans)。
    // 只有可见 Activity 才能启动关联任务,闹钟广播/接收器绝不直接调 TaskService。
    var resumed by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumed = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { resumed = false }
    LaunchedEffect(requestedReminder, resumed) {
        val reminder = requestedReminder ?: return@LaunchedEffect
        if (!resumed) return@LaunchedEffect
        // 消费过程不可取消:旋转/切后台打断到一半时,账本的「去做」回执与关联任务启动不会只做一半;
        // 真被打断就由 saved state 恢复请求,账本幂等(同一 occurrence 同一代次只启动一次)兜底。
        withContext(NonCancellable) {
            // 提醒属于干事区:切到干事区并把计划页压到干事栈顶(不清掉其它页面,回来仍是 Work 根)
            clearInput()
            zone = Zone.Work
            workNav.bringToTop(Route.Plans)
            val start = openReminder(context, reminder)
            if (start != null) {
                runCatching { TaskService.start(context.applicationContext, start.goal, start.threadId) }
                    .onFailure { error ->
                        MikaLog.w("MikaMain", "could not start linked reminder task", error)
                        // 没启动成:把刚写下的「去做」回滚掉,用户再点还能重试
                        rollbackReminderOpen(context, start)
                    }
            }
            onReminderOpened()
        }
    }
    // 第一次打开:欢迎 → 配置模型 → 手机操作;配过模型的跳过前两步,手机操作已就绪或看过引导的跳过最后一步
    val onboardingState = remember { OnboardingState(context) }
    fun onboardingInputs() = Onboarding.Inputs(
        hasMainModel = store.roles.value.hasMain,
        modelSetupDone = onboardingState.modelSetupDone(),
        phoneNeeded = status.builtinShell != BuiltinShellStatus.Running && status.sdkInt >= Prerequisites.MIN_SDK,
        phoneGuideSeen = phoneSetup.guideSeen(),
    )
    fun goOnboarding(step: OnboardingStep?) {
        onboarding = step
        when (step) {
            // 上手的每一步都直接放在对话页上面一层,做完回到对话页
            OnboardingStep.Welcome -> { zone = Zone.Chat; chatNav.show(Route.Welcome) }
            OnboardingStep.Model -> { zone = Zone.Chat; chatNav.show(Route.ModelSetup) }
            OnboardingStep.Phone -> { setupRepair = false; zone = Zone.Chat; chatNav.show(Route.PhoneSetup) }
            null -> { zone = Zone.Chat; chatNav.reset() }
        }
    }
    LaunchedEffect(Unit) {
        if (onboarding == null && requestedConversation == null && requestedReminder == null) {
            Onboarding.start(onboardingInputs())?.let(::goOnboarding)
        }
    }
    val phoneSetupNeed by phoneSetup.needed.collectAsState()
    // 当前区的栈和侧栏条件(AdaptiveWindow 按它决定这两区有没有常驻侧栏)
    val activeNav = if (zone == Zone.Work) workNav else chatNav
    val sidebarPage = if (zone == Zone.Work) workNav.current in setOf(Route.Work, Route.Plans, Route.Browser)
        else chatNav.current in setOf(Route.Chat, Route.Plans, Route.Browser)
    // 返回语义:区内有子页先回上一页;在干事区根页面按返回切回对话区(不退出);对话区根交回系统/抽屉。
    // 各页自己的返回处理(设置子页、通话页、WorkScreen 的详情/日历、ChatWithDrawer 的侧栏)注册在内层,先于这里。
    BackHandler(enabled = activeNav.canGoBack || ZonePolicy.rootBack(zone) != null) {
        if (activeNav.canGoBack) activeNav.back()
        else ZonePolicy.rootBack(zone)?.let { switchZone(it) }
    }
    // 通话页不在最上面时,顶上一条「通话中 · 回到通话」;下面的页面从它下面开始
    val liveCall = voiceCall.liveCall()
    val callBar = liveCall != null && chatNav.current != Route.VoiceCall
    Column(Modifier.fillMaxSize()) {
    if (callBar && liveCall != null) VoiceCallBar(liveCall) { clearInput(); zone = Zone.Chat; chatNav.bringToTop(Route.VoiceCall) }
    Box(Modifier.weight(1f).fillMaxWidth().then(if (callBar) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)) {
    AdaptiveWindow(navigation = sidebarPage) {
        // 只在点击时读,放普通容器里:组合中改它不触发重组
        val openDrawerAction = remember { arrayOf<() -> Unit>({}) }
        val movablePage = remember { movableContentOf<@Composable () -> Unit> { body -> body() } }
        // 当前区的内容:自己的 NavStack、自己的 PageStates、页键带区前缀;两区同名页(如 Plans)不串滚动/输入状态
        val page: @Composable () -> Unit = {
            val inWork = zone == Zone.Work
            val nav: NavStack = if (inWork) workNav else chatNav
            val states: PageStates = if (inWork) workStates else chatStates
            val back: () -> Unit = { nav.back() }
            val openDrawer: () -> Unit = { openDrawerAction[0]() }
            // 换区换一棵换页树,不让 AnimatedContent 把对话栈动画成干事栈;两区的状态留在各自的 PageStates 里
            key(inWork) {
    // 全局换页套滑动推入过渡;页内一律用 route 不用 nav.current:过渡动画期间旧页还在渲染,读实时状态会瞬间变脸
    NavSlide(nav.stack, depth = { it.size }, states = states,
        pageKey = { (if (inWork) "work:" else "chat:") + it.last().name }) { stack ->
    val route = stack.last()
    // 页面样式按 Route.style 统一套,各分支只画页面本身
    RouteStyle(route.style) {
    when (route) {
        // 干事区首页:今天 / 在办 / 提醒 / 最近完成;手机单栏、平板右侧详情(MainActivity 配 WorkSidebar)
        Route.Work -> {
            // 回到干事区(前台、从 Plans/设置回来)刷新只读日历缓存;任务中心本身跟进程流实时更新
            LifecycleStartEffect(Unit) {
                workCenter.refresh()
                onStopOrDispose { }
            }
            WorkScreen(
                center = workCenter,
                onOpenPlans = { nav.push(Route.Plans) },
                onOpenRun = { id -> runId = id; nav.push(Route.Run) },
                onAskMika = { text -> askMika(text) },
                onOpenPrivacy = openPrivacy,
                state = workUi,
            )
        }
        Route.PhoneSetup -> PhoneSetupScreen(status, setupRepair, onFix, onboarding = onboarding == OnboardingStep.Phone) {
            phoneSetup.markGuideSeen()
            if (onboarding == OnboardingStep.Phone) goOnboarding(null) else nav.back()
        }
        Route.Welcome -> WelcomeScreen { goOnboarding(OnboardingStep.Model) }
        Route.ModelSetup -> {
            val inOnboarding = onboarding == OnboardingStep.Model
            ModelSetupScreen(
                store, onboarding = inOnboarding,
                onBack = { if (inOnboarding) goOnboarding(OnboardingStep.Welcome) else nav.back() },
                onDone = {
                    if (inOnboarding) {
                        onboardingState.markModelSetupDone()
                        goOnboarding(Onboarding.next(OnboardingStep.Model, onboardingInputs()))
                    } else nav.back()
                },
            )
        }
        Route.Chat -> {
            // 对话页重新看得见(回到前台、从别的页面回来):补上别处存进来的轮次,接上别处开始的任务
            LifecycleStartEffect(Unit) {
                app.chat.refresh()
                onStopOrDispose {}
            }
            // 聊天页看得见时,前台的汇报说在对话里;离开或退到后台就交回兜底(通知)
            LifecycleStartEffect(route) {
                app.chat.pageShown(route == Route.Chat)
                onStopOrDispose { app.chat.pageShown(false) }
            }
            Box(Modifier.fillMaxSize()) {
                    val readyRelease = readyUpdate?.takeIf { autoUpdate && it.apkUrl == updateState.update?.apkUrl }
                    val updateBackdrop = if (readyRelease != null) rememberGlassBackdrop() else null
                    Box(Modifier.fillMaxSize().glassSource(updateBackdrop)) {
                        ChatScreen(
                            vm = app.chat,
                            check = check,
                            frames = app.taskState.frames,
                            webOpen = app.tasks.webScreenOpen,
                            pipInput = app.taskState.pipInput,
                            screens = remember(app) { app.taskState.screenConversations(app.appScope) },
                            pipSoundOn = app.taskState.pipSoundOn,
                            reduceMotion = MikaTheme.reduceMotion,
                            onOpenDrawer = openDrawer,
                            openSettings = { nav.push(Route.Settings) },
                            openUsage = { nav.push(Route.Usage) },
                            onOpenBrowser = { nav.push(Route.Browser) },
                            openRun = { runId = it; nav.push(Route.Run) },
                            phoneSetupNeed = (if (status.builtinShell != BuiltinShellStatus.Running) phoneSetupNeed else null),
                            openPhoneSetup = { onFix(Fix.OpenPhoneSetup) },
                            voice = app.voice,
                            openSpeechModel = { nav.push(Route.SpeechModel) },
                            openVoicePacks = { nav.push(Route.VoicePacks) },
                            onOpenTeach = { hint ->
                                app.teach.prefill(hint)
                                nav.push(Route.Teach)
                            },
                            // 入口常驻:没配凭据/协议不兼容时进的是门禁页(说明 + 去配置),不静默消失
                            onVoiceCall = { localVoiceCall++ },
                            onSkydive = { nav.push(Route.Skydive) },
                            openDeskRun = { id, phase ->
                                voiceCallScope.launch {
                                    val live = app.taskState.run(id)?.runId?.value
                                    val run = withContext(Dispatchers.IO) {
                                        com.wangzan101.mika.voicecall.VoiceCallTaskLink.runFor(phase, live) { ConversationStore.shared(context).turns(id) }
                                    }
                                    if (run == null) app.chat.openConversation(id) else { runId = run; nav.push(Route.Run) }
                                }
                            },
                            openCallSettings = { nav.push(Route.CallMode) },
                            // 跨区唯一通道:对话里用户显式点「交给干事」→ 打开确认面板,确认后经 HandoverOps 派给干事
                            onHandover = { text, paths ->
                                clearInput()
                                handoverError = null
                                handoverDraft = HandoverDraft(text, paths)
                            },
                            onOpenPrivacy = openPrivacy,
                        )
                    }
                    var installUpdate by remember { mutableStateOf<ReleaseInfo?>(null) }
                    readyRelease?.let { release ->
                        UpdateReadyCapsule(
                            release,
                            onInstall = {
                                installUpdate = release
                                app.automaticUpdates.dismiss(release)
                            },
                            onTimeout = { app.automaticUpdates.dismiss(release) },
                            onDisable = { app.automaticUpdates.setEnabled(false) },
                            backdrop = updateBackdrop,
                            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 54.dp),
                        )
                    }
                    installUpdate?.let { release ->
                        UpdateSheet(release, BuildConfig.VERSION_NAME, BuildConfig.BETA,
                            onOpenUrl = { openInBrowser(context, it) }, onDismiss = { installUpdate = null })
                    }
                }
        }
        Route.Settings -> {
            // 设置用简约列表:浅灰页面、纯白分组、图标不垫底块
            SettingsScreen(store, status, release, onFix, onBack = back, onOpenMemory = { nav.push(Route.Memory) }, onOpenSkills = { nav.push(Route.Skills) },
                onUseSavedTask = { prompt -> if (app.chat.openSharedDraft(SharedDraft("", prompt), inCurrentConversation = false)) { if (zone == Zone.Work) workNav.reset(); zone = Zone.Chat; chatNav.reset() } },
                onOpenConversation = { openChatConversation(it) },
                onOpenModels = { nav.push(Route.Models) },
                onOpenFiles = { filesFromDrawer = false; filesConversation = app.chat.ui.value.conversationId; nav.push(Route.Files) },
                onOpenPlans = { nav.push(Route.Plans) },
                onOpenMiniApps = { nav.push(Route.MiniApps) },
                onOpenPersonas = if (personasOn) ({ nav.push(Route.Persona) }) else null,
                updateVersion = updateState.update?.version, onOpenAbout = { nav.push(Route.About) },
                mcpServers = app.mcpServers,
                openPage = settingsOpen, openFocus = settingsFocus, onPageOpened = { settingsOpen = null; settingsFocus = null },
                onOpenModelRoute = { route ->
                    nav.push(when (route) {
                        SettingsModelRoute.Usage -> Route.Usage
                        SettingsModelRoute.Speech -> Route.SpeechModel
                        SettingsModelRoute.Voice -> Route.VoiceModel
                        SettingsModelRoute.CallMode -> Route.CallMode
                        SettingsModelRoute.VoiceServices -> Route.VoiceServices
                        SettingsModelRoute.Image -> Route.ImageModel
                        SettingsModelRoute.Video -> Route.VideoModel
                    })
                })
        }
        // 设置里点进去的独立页面同样用简约列表样式
        Route.Models -> ModelsScreen(store, onBack = back, onOpenSpeech = { nav.push(Route.SpeechModel) }, onOpenVoice = { nav.push(Route.VoiceModel) }, onOpenImage = { nav.push(Route.ImageModel) }, onOpenVideo = { nav.push(Route.VideoModel) }, onOpenUsage = { nav.push(Route.Usage) }, onOpenVoiceCatalog = { nav.push(Route.VoiceServices) }, onOpenCallMode = { nav.push(Route.CallMode) },
            // 网页搜索页在设置里:直接打开那一页,返回回到模型页
            onOpenWebSearch = { settingsOpen = SettingsPage.WebSearch; nav.push(Route.Settings) })
        Route.VoiceModel -> VoiceModelScreen(store, onBack = back, onAsk = { ask ->
            com.wangzan101.mika.settings.ui.models.VendorDirectoryRequest.pending.value = ask
            nav.push(Route.Models)
        })
        Route.VoiceCall -> VoiceCallScreen(voiceCall, onGone = { nav.leave(Route.VoiceCall) })
        Route.CallMode -> CallModeScreen(onBack = back, onOpenStt = { nav.push(Route.SpeechModel) }, onOpenThink = { nav.push(Route.CallThink) }, onOpenTts = { nav.push(Route.VoiceModel) }, onOpenRealtime = { nav.push(Route.RealtimeVoice) })
        Route.CallThink -> com.wangzan101.mika.calls.ui.CallThinkScreen(store, onBack = back, onOpenModels = { nav.push(Route.Models) })
        Route.RealtimeVoice -> RealtimeVoiceScreen(store, onBack = back, onOpenCalls = { nav.push(Route.Calls) }, onOpenServices = { nav.push(Route.VoiceServices) })
        Route.VoiceServices -> VoiceServicesScreen(store, onBack = back, onOpenCustom = { nav.push(Route.VoiceCatalog) })
        Route.VoiceCatalog -> VoiceCatalogScreen(com.wangzan101.mika.voice.model.VoiceModelEnvironment.get(context), onBack = back)
        Route.ImageModel -> ImageModelScreen(store, onBack = back, onAsk = { ask ->
            com.wangzan101.mika.settings.ui.models.VendorDirectoryRequest.pending.value = ask
            nav.push(Route.Models)
        })
        Route.VideoModel -> VideoModelScreen(store, onBack = back, onAsk = { ask ->
            com.wangzan101.mika.settings.ui.models.VendorDirectoryRequest.pending.value = ask
            nav.push(Route.Models)
        })
        Route.Persona -> if (personasOn) PersonaScreen(app.personas, onBack = back) else LaunchedEffect(Unit) { nav.back() }
        Route.Usage -> UsageScreen(app.usage, store, onBack = back)
        Route.SpeechModel -> SpeechModelScreen(store, onBack = back, onOpenVoicePacks = { nav.push(Route.VoicePacks) }, onAsk = { ask ->
            com.wangzan101.mika.settings.ui.models.VendorDirectoryRequest.pending.value = ask
            nav.push(Route.Models)
        })
        Route.VoicePacks -> com.wangzan101.mika.voice.ui.VoicePacksScreen(onBack = back)
        Route.Skydive -> com.wangzan101.mika.skydive.ui.SkydiveScreen(
            onBack = { nav.leave(Route.Skydive) },
            phoneHelper = status.builtinShell,
            // 和对话页一样按助手此刻的状态挑:重连、去授权 Shizuku、打开无线调试或走设置引导
            onPhoneSetup = {
                onFix(com.wangzan101.mika.settings.ui.StatusCopy.directFix(com.wangzan101.mika.settings.Problem.PhoneHelper(status.builtinShell)) ?: Fix.OpenPhoneSetup)
            },
        )
        Route.MiniApps -> {
            val draft = androidx.compose.ui.res.stringResource(R.string.miniapp_new_draft)
            // 「新建」:开一个新对话,输入框预填「帮我做一个小应用：」,和别处预填文字走同一条路
            // 列表页加上「导入」「目录」（Task 25）
            com.wangzan101.mika.miniapp.ui.MiniAppsPage(onBack = back, onNew = {
                if (app.chat.openSharedDraft(SharedDraft("", draft), inCurrentConversation = false)) { if (zone == Zone.Work) workNav.reset(); zone = Zone.Chat; chatNav.reset() }
            })
        }
        Route.About -> AboutScreen(
            versionName = BuildConfig.VERSION_NAME, build = BuildConfig.GIT_HASH, beta = BuildConfig.BETA,
            update = updateState,
            issueUrl = remember {
                val d = com.wangzan101.mika.device.DeviceProfiles.identity
                MikaLinks.issueUrl(
                    MikaLinks.Device(d.manufacturer, d.model, d.androidRelease, d.sdk, BuildConfig.VERSION_NAME, BuildConfig.GIT_HASH),
                )
            },
            onCheck = app.updates::checkInBackground,
            autoUpdate = autoUpdate,
            onAutoUpdate = app.automaticUpdates::setEnabled,
            mirrorEnabled = mirrorEnabled,
            mirrorCount = mirrors.size,
            onOpenMirrors = { nav.push(Route.UpdateMirrors) },
            onOpenUrl = { openInBrowser(context, it) },
            onOpenRepo = { openGitHub(context, MikaLinks.REPO) },
            onSaveQr = { QrImage.saveToPictures(context) },
            onOpenLicense = { nav.push(Route.License) },
            onBack = back,
            diagnostics = {
                Diagnostics.render(DiagnosticsCollector.collect(context, status))
            },
        )
        Route.UpdateMirrors -> UpdateMirrorsScreen(app.updateMirrors, onBack = back)
        Route.License -> LicensesScreen(onBack = back)
        Route.Browser -> BrowserScreen(remember { UserBrowser.of(context) }, onBack = { browserReturn = false; back() }, returnOnClose = browserReturn)
        Route.Files -> FileLibraryScreen(app.chat, filesConversation, filesFromDrawer, onBack = back, onAdded = { id ->
            app.chat.openConversation(id)
            val opened = app.chat.ui.value.conversationId == id
            // 文件库可能在干事区的设置里打开:打开的是对话区对话,就切回对话区并收回干事栈
            if (opened) {
                if (zone == Zone.Work) { workNav.reset(); zone = Zone.Chat; chatNav.reset() } else nav.reset()
            }
            opened
        }, onOpenSource = { id, target ->
            app.chat.openConversationAt(id, target)
            val opened = app.chat.ui.value.conversationId == id
            if (opened) {
                if (zone == Zone.Work) { workNav.reset(); zone = Zone.Chat; chatNav.reset() } else nav.reset()
            }
            opened
        })
        Route.Memory, Route.Skills -> {
            val part = if (nav.current == Route.Skills) MemoryPart.Skills else MemoryPart.Memory
            val vm by rememberMemoryViewModel(memoryRuntime)
            val closeMemory: () -> Unit = { memoryRuntime.requestOpen(null); nav.back() }
            vm?.let { m ->
                MemoryDataScreen(
                    m, part = part,
                    onBack = closeMemory,
                    importRequest = openMemory?.import.takeIf { part == MemoryPart.Skills },
                    onTeach = { app.teach.prefill(""); nav.push(Route.Teach) },
                )
            } ?: run {
                // 数据还没读完时也先画页面骨架,让它跟着换页动效滑入。
                BackHandler(onBack = closeMemory)
                val title = when {
                    part == MemoryPart.Memory -> R.string.memory_memory
                    openMemory?.import == null -> R.string.memory_skills
                    else -> R.string.skills_import
                }
                SubPage(stringResource(title), closeMemory) {}
            }
       }
        Route.Run -> {
            val id = runId
            val vm = remember(id) { id?.let { RunTimelineViewModel(
                    app.runRecords, it, resolveMemory = app.chat::usedMemoryTexts,
                    alive = { run -> app.taskState.runs.value.any { r -> r.runId.value == run } },
                ) } }
            if (vm != null) RunTimelineScreen(vm, back) else LaunchedEffect(Unit) { nav.back() }
        }
        Route.Report, Route.Playback -> {
            val id = reportRunId
            val vm = remember(id) { id?.let { TaskReportViewModel(app.runRecords, it) } }
            if (vm == null) LaunchedEffect(Unit) { nav.back() }
            else if (route == Route.Report) TaskReportScreen(vm, back,
                onReplay = { playbackScreenshotId = it; nav.push(Route.Playback) },
                onTimeline = { runId = id; nav.push(Route.Run) })
            else TaskPlaybackScreen(vm, playbackScreenshotId, back)
        }
        Route.Source -> {
            val vm = remember(sourceRunId, sourceLegacyText) {
                SourceViewModel(app.runRecords, sourceRunId, sourceLegacyText) { ConfirmationNotifier.appLabel(context, it) }
            }
            SourceScreen(vm, back)
        }
        Route.Plans -> PlansScreen(context, onBack = back, onOpenConversation = { id ->
            // 计划关联的线程:work 线程 → 干事区对应线程;旧计划关联的对话区线程 → 对话区打开
            openConversationByZone(id)
        }, onOpenScreenOff = {
            settingsOpen = SettingsPage.PhoneOps
            settingsFocus = com.wangzan101.mika.settings.ui.SettingsFocusKey.LOCK_SCREEN_TASKS
            nav.push(Route.Settings)
        })
        Route.Teach -> TeachScreen(
            app.teach,
            onBack = { nav.back() },
        )
        Route.Calls -> CallSettingsScreen(app.calls, onBack = back, initialHistoryCallId = focusedCallHistoryId,
            openStandbyChecklist = requestedCallStandby, onStandbyChecklistOpened = onCallStandbyOpened,
            onOpenVoiceCatalog = { nav.push(Route.VoiceServices) },
            onOpenPermission = { settingsOpen = SettingsPage.Permissions; settingsFocus = it; nav.push(Route.Settings) })
    }
    }
    }
            } // key(inWork)
        }
        val permanent = LocalAdaptiveLayout.current.hasNavigation
        // 侧栏「更新」按钮打开的新版说明:弹在侧栏上面,关掉还回到侧栏
        var updateSheet by remember { mutableStateOf(false) }
        // 对话区:复用现有 ChatWithDrawer(手机是会话抽屉 + 内容;平板是常驻会话侧栏 + 内容)
        val chatZone: @Composable () -> Unit = {
            if (chatNav.current == Route.Chat || (permanent && sidebarPage)) {
                fun openFromSidebar(route: Route) {
                    if (permanent && chatNav.current != Route.Chat) chatNav.reset()
                    chatNav.pushFromDrawer(route)
                }
                ChatWithDrawer(
                    vm = app.chat,
                    check = check,
                    reduceMotion = MikaTheme.reduceMotion,
                    conversations = { ConversationStore.shared(context).list(includeArchived = true) },
                    conversationChanges = ConversationStore.shared(context).changes,
                    conversationTitle = { ConversationStore.shared(context).title(it) },
                    search = ConversationStore.shared(context).search,
                    onSettings = { openFromSidebar(Route.Settings) },
                    onAbout = { openFromSidebar(Route.About) },
                    onUpdate = updateState.update?.let { { updateSheet = true } },
                    reopen = chatNav.reopenDrawer,
                    onReopened = chatNav::drawerReopened,
                    onRegularChat = chatNav::reset,
                    resetKey = chatNav.resetSerial,
                    // 个人助手开着才在侧栏露出入口(开关在设置「偏好」)
                    onPlans = { openFromSidebar(Route.Plans) },
                    onMiniApps = { openFromSidebar(Route.MiniApps) },
                    onFiles = { filesFromDrawer = true; filesConversation = app.chat.ui.value.conversationId; openFromSidebar(Route.Files) },
                    onSavedTasks = { settingsOpen = SettingsPage.Recommendations; openFromSidebar(Route.Settings) },
                    onBrowser = { openFromSidebar(Route.Browser) },
                    onTeach = { app.teach.prefill(""); openFromSidebar(Route.Teach) },
                    onCalls = { openFromSidebar(Route.Calls) },
                    // 和设置里那两行进的是同一页,在它上面返回就回到侧栏
                    onConnectAi = { settingsOpen = SettingsPage.ComputerAccess; openFromSidebar(Route.Settings) },
                    onChannels = { settingsOpen = SettingsPage.MessagingChannels; openFromSidebar(Route.Settings) },
                    frames = if (chatNav.current == Route.Chat) app.taskState.frames else null,
                    operationRun = app.taskState::run,
                    chatActive = chatNav.current == Route.Chat,
                    // 平板:侧栏顶部「对话 / 干事」区切换(手机在底部 ZoneTabBar,抽屉里不再放一份)
                    zoneBar = if (permanent) ({ ZoneSwitch(zone) { target -> switchZone(target) } }) else null,
                    content = { openDrawer ->
                        openDrawerAction[0] = openDrawer
                        movablePage(page)
                    },
                )
            } else {
                openDrawerAction[0] = {}
                movablePage(page)
            }
        }
        // 干事区:平板左侧 WorkSidebar(顶部区切换)+ 右侧当前页(WorkScreen 首页/线程详情/日历、Plans、设置…);
        // 手机由 DualZoneShell 给底部双 Tab,这里直接画当前页(WorkScreen 单栏,线程详情和日历在它内部切)
        val workZone: @Composable () -> Unit = {
            val adaptive = LocalAdaptiveLayout.current
            if (permanent && sidebarPage) {
                Row(Modifier.fillMaxSize()) {
                    WorkSidebar(
                        center = workCenter,
                        selectedThreadId = workUi.threadId,
                        onSelectThread = { id -> workUi.openThread(id); workNav.reset() },
                        onOpenPlans = { workNav.push(Route.Plans) },
                        onOpenCalendar = { workUi.openCalendar(); workNav.reset() },
                        onAskMika = { text -> askMika(text) },
                        modifier = Modifier.width(adaptive.navigationWidth.dp),
                        zoneBar = { ZoneSwitch(zone) { target -> switchZone(target) } },
                        selectedToday = workNav.current == Route.Work && !workUi.showingDetail,
                        calendarSelected = workUi.calendar,
                        onOpenToday = { workUi.openToday(); workNav.reset() },
                    )
                    if (adaptive.fixedNavigation) Spacer(Modifier.width(adaptive.hingeGap.dp))
                    else Box(Modifier.width(1.dp).fillMaxHeight().background(MikaTheme.colors.hair))
                    Box(Modifier.weight(1f).fillMaxHeight().clipToBounds(), contentAlignment = Alignment.TopCenter) {
                        Box(Modifier.widthIn(max = 840.dp).fillMaxSize()) { movablePage(page) }
                    }
                }
            } else {
                openDrawerAction[0] = {}
                movablePage(page)
            }
        }
        // 手机:底部双 Tab,只在当前区根页面且键盘收起时显示(键盘弹出由壳按输入法高度隐藏);
        // 平板:侧栏里的区切换(ZoneSwitch)由两区侧栏各自带,壳只画当前区内容
        DualZoneShell(
            zone = zone,
            onZoneChange = { target -> switchZone(target) },
            showTabs = when (zone) {
                Zone.Chat -> chatNav.current == Route.Chat
                Zone.Work -> workNav.current == Route.Work && !workUi.showingDetail
            },
            modifier = Modifier.fillMaxSize(),
            chat = chatZone,
            work = workZone,
        )
        if (updateSheet) updateState.update?.let { release ->
            UpdateSheet(release, BuildConfig.VERSION_NAME, BuildConfig.BETA,
                onOpenUrl = { openInBrowser(context, it) }, onDismiss = { updateSheet = false })
        }
    }
    }
    }

    // 通话的宿主在导航外面:通话页是页面栈里的一页,离开它通话接着通(服务保活),随时能回去
    VoiceCallHost(
        voiceCall, voiceCallSignal + localVoiceCall,
        // 通话/通话设置都在对话区:从干事区点进来时先切回对话区
        showPage = { switchZone(Zone.Chat); chatNav.bringToTop(Route.VoiceCall) },
        hidePage = { chatNav.leave(Route.VoiceCall) },
        onGoConfigure = { gate ->
            // 标准通话缺的是听和说的模型,去「通话方式」;实时通话缺凭据,去电话页的语音设置
            switchZone(Zone.Chat)
            chatNav.push(if (gate == com.wangzan101.mika.voicecall.ui.VoiceCallGateStage.NeedListenSpeak) Route.CallMode else Route.Calls)
        },
    )

    // 「交给干事」确认面板(对话区唯一跨区入口):确认后走 HandoverOps 派给干事;成功切到干事区对应线程,失败留在面板里说原因
    handoverDraft?.let { draft ->
        val threadOptions = remember(draft, workCenter) {
            runCatching { workCenter.threads.list() }.getOrDefault(emptyList())
        }
        HandoverSheet(
            draft = draft,
            threads = threadOptions,
            busy = handoverBusy,
            error = handoverError,
            onDismiss = {
                if (!handoverBusy) {
                    handoverDraft = null
                    handoverError = null
                }
            },
            onConfirm = { targetThreadId, note, asReminder ->
                if (!handoverBusy) {
                    handoverBusy = true
                    handoverError = null
                    uiScope.launch {
                        val result = runCatching {
                            workCenter.handover.handover(
                                HandoverRequest(
                                    text = draft.text,
                                    sourceConversationId = app.chat.ui.value.conversationId,
                                    attachmentPaths = draft.attachmentPaths,
                                    targetThreadId = targetThreadId,
                                    note = note,
                                    asReminder = asReminder,
                                ),
                            )
                        }.getOrElse { HandoverResult.Failed(it.message ?: context.getString(R.string.op_failed)) }
                        handoverBusy = false
                        when (val outcome = workSendOutcome(result)) {
                            is WorkSendOutcome.OpenThread -> {
                                handoverDraft = null
                                handoverError = null
                                openWorkThread(outcome.threadId)
                                if (outcome.reminder) {
                                    Toast.makeText(context, R.string.work_reminder_scheduled, Toast.LENGTH_SHORT).show()
                                } else if (outcome.duplicate) {
                                    Toast.makeText(context, R.string.work_handover_duplicate, Toast.LENGTH_SHORT).show()
                                }
                            }
                            is WorkSendOutcome.Failed -> {
                                // 失败不静默:面板里留着原因(可改了再交),同时 toast 一句,面板被挡住也看得到
                                val message = context.getString(
                                    R.string.work_handover_error,
                                    outcome.reason.ifBlank { context.getString(R.string.op_failed) },
                                )
                                handoverError = message
                                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            },
        )
    }

    // 备份恢复好了:进程里还是导入前那份服务商、对话和项目,盘上已经是恢复回来的数据。
    // 盖在最上面、只留「关闭 Mika」:不点它就够不着任何页面,再写的东西也就不会落在刚恢复的文件上。
    val restored by BackupRestoreGate.restored.collectAsState()
    restored?.let { manifest ->
        BackupRestoredDialog(manifest, onCloseApp = { com.wangzan101.mika.MikaRestart.closeForRestore(context) })
    }
    if (starPrompt) StarPromptDialog(
        onGoGitHub = {
            starPrompt = false
            starAwaitingReturn = true
            openGitHub(context, MikaLinks.REPO)
        },
        onStarred = { StarPromptState(context).markStarred(); starPrompt = false },
        onDismiss = { starPrompt = false },
    )
}

/** 自身工具能打开的 Mika 顶层页;只给这几页,不给权限/root/开发者子页。 */
private fun com.wangzan101.mika.core.self.SelfScreen.route(): Route = when (this) {
    com.wangzan101.mika.core.self.SelfScreen.Chat -> Route.Chat
    com.wangzan101.mika.core.self.SelfScreen.Settings -> Route.Settings
    com.wangzan101.mika.core.self.SelfScreen.Memory -> Route.Memory
    com.wangzan101.mika.core.self.SelfScreen.Plans -> Route.Plans
    com.wangzan101.mika.core.self.SelfScreen.Browser -> Route.Browser
    com.wangzan101.mika.core.self.SelfScreen.Models -> Route.Models
    com.wangzan101.mika.core.self.SelfScreen.Usage -> Route.Usage
    com.wangzan101.mika.core.self.SelfScreen.About -> Route.About
}
