package com.wangzan101.mika

import com.wangzan101.mika.diag.MikaLog
import android.app.Application
import android.content.ComponentCallbacks2
import com.wangzan101.mika.R
import com.wangzan101.mika.cap.phone.PhoneServices
import com.wangzan101.mika.cap.sandbox.AndroidSandbox
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.sandbox.SandboxOwner
import com.wangzan101.mika.cap.sandbox.SandboxState
import com.wangzan101.mika.cap.sandbox.WorkspaceKey
import com.wangzan101.mika.chat.ConversationDeleter
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.ProjectDeleter
import com.wangzan101.mika.chat.ProjectStore
import com.wangzan101.mika.chat.SharedDraftStore
import com.wangzan101.mika.chat.WorkspaceResolver
import com.wangzan101.mika.chat.chatViewModel
import com.wangzan101.mika.frontdesk.DeskRegistry
import com.wangzan101.mika.task.ConfirmationNotifier
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.run.Outbox
import com.wangzan101.mika.core.run.RunStore
import com.wangzan101.mika.core.model.usage.UsageLedger
import com.wangzan101.mika.core.workspace.SandboxTree
import com.wangzan101.mika.i18n.AppLanguage
import com.wangzan101.mika.i18n.ResourceTexts
import com.wangzan101.mika.i18n.UiText
import com.wangzan101.mika.memory.MemoryRuntime
import com.wangzan101.mika.record.DetailedTraces
import com.wangzan101.mika.record.RunRecordStore
import com.wangzan101.mika.knowledge.FileRouteStore
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.task.FileChildRunStore
import com.wangzan101.mika.task.FileOutboxStore
import com.wangzan101.mika.task.FileRunStateStore
import com.wangzan101.mika.task.LocalChannel
import com.wangzan101.mika.task.ResourceScheduler
import com.wangzan101.mika.task.RunRecovery
import com.wangzan101.mika.task.TaskCenterState
import com.wangzan101.mika.task.TaskEnvironment
import com.wangzan101.mika.task.TaskRecovery
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.task.TriggerOutcomes
import com.wangzan101.mika.task.TriggerRuntime
import com.wangzan101.mika.chat.ui.ChatViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * App 容器:进程里共用的服务都在这里建一份,经各自的 Owner 接口交给安卓入口(界面、服务、广播、provider),
 * 其余代码经构造参数拿到。助手进程(HelperMain、ShellService)没有这个对象,不用这里的任何服务。
 */
class MikaApp : Application(), SandboxOwner, TaskEnvironment.Owner, PhoneServices.Owner,
    MemoryRuntime.Owner, ProviderStore.Owner, FileRouteStore.Owner, TaskRecovery.Owner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** 比页面长寿的作用域:页面销毁后仍要跑完的收尾放这里。 */
    val appScope: CoroutineScope get() = scope

    /** 手机能力的服务:内置助手、共用的 shell 连接、配对、「去设置」提示。 */
    override val phone: PhoneServices by lazy { PhoneServices(this) }

    /** 各任务的资源争用(占用 App、剪贴板)。 */
    val resources = ResourceScheduler()
    val detailedTraces by lazy { DetailedTraces(this) }

    /** 运行记录(`files/runs/`):整个进程一份,在跑集合和目录大小缓存都记在它身上。 */
    val runRecords: RunRecordStore by lazy { RunRecordStore(this) }

    /** 只读日历:对话工具、干事「今天」卡片、提醒上下文共用同一个 reader 与同一套格式化;不写日历、不落盘。 */
    val calendar: com.wangzan101.mika.cap.calendar.CalendarRepository by lazy {
        com.wangzan101.mika.cap.calendar.CalendarRepository(this)
    }

    /** 手机数据工具(设备、应用、使用时长、系统设置、剪贴板、日历)的 App 侧实现。 */
    val phoneData by lazy {
        val phone = com.wangzan101.mika.cap.phone.PhoneServices.of(this)
        com.wangzan101.mika.cap.phonedata.AndroidPhoneData(this, { phone.shellManager.commandRunner }, { phone.hub.shell.value },
            // phone_data_read kind=calendar 的只读兼容层:委托只读日历 reader,不写日历、也不经助手补授
            calendarRead = { args -> com.wangzan101.mika.cap.calendar.CalendarCompat.search(calendar.port(), args) })
    }

    /** 本机授权的主屏唤醒/解锁;锁屏任务与手机操作共用同一条确定性流程。 */
    val deviceAccess by lazy { com.wangzan101.mika.device.AndroidDeviceAccess(this) { phone.hub.shell.value } }

    val childRuns by lazy { FileChildRunStore(java.io.File(filesDir, "children-v3.json")) }
    /** 询问 / 自主(默认自主);手机操作「做事时」里的「自主模式」经 [approvalControl] 改。 */
    val approvals: com.wangzan101.mika.settings.ApprovalStore by lazy { com.wangzan101.mika.settings.ApprovalStore(java.io.File(filesDir, "approvals.json")) }
    /** 全局的询问 / 自主和各任务自己的那一份。 */
    val approvalControl: com.wangzan101.mika.settings.ApprovalControl by lazy { com.wangzan101.mika.settings.ApprovalControl(approvals) }

    /** 人格:命名的自定义提示词层,存在 settings 目录;不加密,不含密钥。 */
    val personas by lazy { com.wangzan101.mika.settings.PersonaStore(java.io.File(filesDir, "settings")) }

    /** 记忆、个人技能、开关与结果卡片提示。 */
    override val memory: MemoryRuntime by lazy { MemoryRuntime(this) }

    /** 本机的 token 用量账本:经模型配置建出的每个模型的每次调用都记在这里。 */
    val usage: UsageLedger by lazy { UsageLedger(java.io.File(filesDir, "usage-v1.json")) }

    /** 模型配置与 Key;建出的模型都套上计量,记到 [usage]。 */
    override val providers: ProviderStore by lazy {
        ProviderStore.create(this, usage, "Mika/${BuildConfig.VERSION_NAME}",
            externalConfigReferences = { conversations.referencedModelConfigIds() },
        )
    }

    /** 用 ChatGPT 登录:跑在 App 的作用域里,期间开前台服务撑住进程(见 [com.wangzan101.mika.settings.ChatGptSignIns])。 */
    val chatGptSignIn by lazy {
        com.wangzan101.mika.settings.ChatGptSignIns(scope,
            keepAlive = { com.wangzan101.mika.settings.ChatGptSignInService.start(this) },
            log = { msg, e -> MikaLog.w("MikaChatGpt", msg, e) })
    }

    /** 经验路线。 */
    override val routes: FileRouteStore by lazy { FileRouteStore.create(this) }

    /** 异常退出后留下的系统改动的恢复;在跑的任务登记在这里。 */
    override val taskRecovery: TaskRecovery by lazy { TaskRecovery(this, phone.sharedShell) }

    /** 运行账本与送达账本:整个进程一份,任务服务和启动时的恢复共用(同一个文件不能有两份实例)。 */
    val runStore: RunStore by lazy { FileRunStateStore(java.io.File(filesDir, "runs-v3.json")) }
    // 送达账本裁剪时留着还没了结的运行善后要查的回执(见 RunRecovery.receiptsToKeep)
    val outbox: Outbox by lazy {
        Outbox(FileOutboxStore(java.io.File(filesDir, "outbox-v3.json"), kept = { RunRecovery.receiptsToKeep(runStore.all()) }))
    }

    /** 同对话下一件任务的持久队列:用户明确排队的和引导 fallback 都在这里,任务服务与界面共用。 */
    val followUpQueue: com.wangzan101.mika.task.FollowUpQueue by lazy {
        com.wangzan101.mika.task.FollowUpQueue(
            com.wangzan101.mika.task.FileFollowUpQueueStore(java.io.File(filesDir, "followups-v1.json")),
        )
    }

    /** 没结束的运行的善后(标中断、补送、告知):进程里只做一次,App 启动和任务服务启动都调它。 */
    val runRecovery: RunRecovery by lazy {
        val app = this
        val local = LocalChannel { _, delivery ->
            TaskService.ensureChannels(app)
            TaskService.notifyDelivery(app, delivery, TaskService.nextResultId())
        }
        val labels = com.wangzan101.mika.ui.ToolLabels()
        RunRecovery(runStore, outbox, { id -> if (id == LocalChannel.ID) local else null }, object : TriggerOutcomes {
            override fun interrupted(key: String, reason: String) = TriggerRuntime.interrupted(app, key, reason)
            override fun delivered(key: String) = TriggerRuntime.delivered(app, key)
            override fun actionFailed(key: String, reason: String) = TriggerRuntime.actionFailed(app, key, reason)
        }, conversations, scope, records = runRecords.reader(), label = labels::label,
            appLabel = { com.wangzan101.mika.task.ConfirmationNotifier.appLabel(app, it) },
            languageTag = { com.wangzan101.mika.i18n.AppLanguage.resolved(app).tag },
            // 上个进程里任务等用户时发的「需要你」通知:任务已经不在,一并撤掉
            clearStaleNotices = { TaskService.clearStaleAttention(app) })
    }

    /** `files/sandbox/` 的树锁:工作区、附件、导出都在它的许可里写。 */
    override val sandboxTree = SandboxTree()

    /** 任务从 App 拿的模型来源、屏幕画面的开关。 */
    override val tasks = TaskEnvironment()

    /** 工作区文件层状态(运行环境已移除,文件层始终就绪)。 */
    override val sandboxState: SandboxState by lazy { SandboxState() }

    /** 对话记录:整个进程一份,任务服务、聊天界面、结果卡片的按钮共用。 */
    val conversations: ConversationStore by lazy { ConversationStore(this) }

    /** 项目定义:整个进程一份。 */
    val projects: ProjectStore by lazy { ProjectStore(this) }

    /** 对话编号到工作区的解析器(不依赖 [chat] 避免循环 lazy)。 */
    val workspaceResolver: WorkspaceResolver by lazy { WorkspaceResolver(conversations, projects) }

    /** 系统分享尚未发送的草稿和它的私有附件副本。 */
    val sharedDrafts: SharedDraftStore by lazy { SharedDraftStore(java.io.File(filesDir, "shared-drafts")) }

    /** 删项目:停掉旗下对话的当前任务、删除项目内对话与项目定义,并清掉共享工作区 `p-<id>`。 */
    val projectDeleter: ProjectDeleter by lazy {
        val app = this
        ProjectDeleter(
            projects, conversations, taskState.activeConversations,
            cancelTasks = { id -> taskState.runs.value.filter { it.conversationId == id }.forEach { TaskService.cancel(app, it.key) } },
            schedulesOf = { id -> TriggerRuntime.list(app).filter { it.threadId == id }.map { it.id } },
            deleteProjectWorkspace = { pid -> SandboxDirs(app).deleteWorkspace(WorkspaceKey.Project(pid)) },
            onDeleted = { pid, ids ->
                val imports = com.wangzan101.mika.task.DeviceImportStore.get(app)
                imports.removeWorkspace(WorkspaceKey.Project(pid).wire)
                ids.forEach(imports::removeConversation)
            },
        )
    }

    private val deskRegistry = lazy { DeskRegistry(this) }

    /** 每条会话一个常驻前台:聊天页、干事区等入口从这里拿同一个前台、它的工具执行器和背景。 */
    val desks: DeskRegistry by deskRegistry

    /** 前台的一轮(回话队列、原话核对、存下这一轮):同一段对话只有一个回话队列。 */
    val deskTurns: com.wangzan101.mika.frontdesk.DeskTurns by lazy {
        val app = this
        com.wangzan101.mika.frontdesk.DeskTurns(
            conversations,
            { id, words -> desks.executor(id, words) },
            { id, first -> com.wangzan101.mika.frontdesk.titleDeskConversation(app, id, first) },
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default),
            kotlinx.coroutines.Dispatchers.IO,
        )
    }

    /**
     * 给任务服务问的:运行 runKey 以 end 收尾时,是不是有前台正跟着这次运行、会把结局说出来(见 [DeskRegistry.reportsEnding]);
     * 是的话任务不再自己发「任务完成」。一个前台都还没建过时不为这一问去建。
     */
    val deskReportsEnding: (runKey: String, end: TaskState) -> Boolean =
        { runKey, end -> deskRegistry.isInitialized() && desks.reportsEnding(runKey, end) }

    /** 删对话(侧栏长按):停掉它的当前任务并删工作区(同项目对话保留共享工作区),保留定时任务。 */
    val conversationDeleter: ConversationDeleter by lazy {
        val app = this
        ConversationDeleter(
            conversations, taskState.activeConversations,
            cancelTasks = { id -> taskState.runs.value.filter { it.conversationId == id }.forEach { TaskService.cancel(app, it.key) } },
            schedulesOf = { id -> TriggerRuntime.list(app).filter { it.threadId == id }.map { it.id } },
            deleteWorkspace = { id ->
                // 工作区里有附件、用户发来的屏幕、任务写的文件;和写入、导入互斥着删
                SandboxDirs(app).deleteWorkspace(WorkspaceKey.Conversation(id))
            },
            isSharedWorkspace = { id -> workspaceResolver.isShared(id) },
            onDeleted = { id ->
                com.wangzan101.mika.task.DeviceImportStore.get(app).removeConversation(id)
            },
        )
    }

    /** 用户发来的屏幕(跟着各自的对话存在工作区里)。 */
    val userScreens: com.wangzan101.mika.chat.UserScreenFiles by lazy { com.wangzan101.mika.chat.UserScreenFiles(this) }

    /** 应用访问(禁用了哪些 App):整个进程一份,设置页和各任务共用。 */
    val appAccess: com.wangzan101.mika.settings.AppAccessStore by lazy {
        com.wangzan101.mika.settings.AppAccessStore(java.io.File(filesDir, "app-access.json"))
    }

    /** 首页推荐任务。文件还不存在时,由界面用当前语言的内置示例初始化一次。 */
    val recommendedTasks: com.wangzan101.mika.settings.RecommendedTaskStore by lazy {
        com.wangzan101.mika.settings.RecommendedTaskStore(java.io.File(filesDir, com.wangzan101.mika.settings.RecommendedTaskStore.FILE))
    }

    /** 各 Run 的队列与展示状态跟 App 进程走，Service 重建时继续使用同一份。 */
    val taskState: TaskCenterState by lazy {
        TaskCenterState(getSystemService(android.app.ActivityManager::class.java).isLowRamDevice)
    }

    /** Mika 自己的界面此刻看不看得见。 */
    val foreground = AppForeground()

    /** 自身操作的进程内 UI 请求(开 Mika 的页/文件);任务服务发,MainActivity 处理。 */
    val selfUi = com.wangzan101.mika.self.SelfUi()

    /** 聊天页在本机放的音频、视频、朗读和视频封面。 */
    val chatMedia by lazy { com.wangzan101.mika.media.ChatMedia(this) }

    /** 对话页的状态跟进程走:界面关了再打开,正在跑的任务的步骤还在。装配见 [chatViewModel]。 */
    val chat: ChatViewModel by lazy { chatViewModel(this) }

    /** 系统内存紧张时释放本机识别模型(几百 MB),下次用到再加载。 */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
    }

    override fun onCreate() {
        super.onCreate()
        // 冷启动度量:主线程上每一步的耗时,走完记进诊断信息(见 StartupTimer)
        val t = com.wangzan101.mika.diag.StartupTimer()
        // 最先装上:之后的启动工作出错也有记录;顺带补记系统记下的上次退出(ANR、native 崩溃、低内存),数一下是不是连着崩
        t.step("log init") { MikaLog.init(filesDir) }
        t.step("crash guard") { com.wangzan101.mika.diag.CrashGuard.install(this) }
        // 发给模型的图一律转 JPEG:哪条路径没传编码器也用这一个(见 ModelImage.installed)
        com.wangzan101.mika.core.screen.vision.ModelImage.installed = com.wangzan101.mika.media.BitmapImageOps
        // 环形日志定期落盘(没有新的就不写)
        scope.launch(Dispatchers.IO) {
            while (true) {
                kotlinx.coroutines.delay(LOG_FLUSH_MS)
                MikaLog.flush()
            }
        }
        // 以前加密存的非秘密数据(工作流、记忆、人设……)一次改写成明文,换手机时随系统备份带走;要在这些存储读写之前
        t.step("plain data migration") { runCatching { com.wangzan101.mika.backup.PlainData.migrate(this) } }
        // 清上次进程留下的东西、一次性整理:后台各自跑,一件失败不影响别的(清单见 StartupChores)
        runStartupChores(scope, startupChores())
        // 界面以外的文字(通知、服务)按 App 语言取
        t.step("app language") { AppLanguage.applyDefaultLocale(this) }
        UiText.source = ResourceTexts { AppLanguage.resources(this) }
        // core 的任务失败、停止原因按失败码取当前语言的文案
        com.wangzan101.mika.core.agent.FailureTexts.localized = { com.wangzan101.mika.task.failureText(it) }
        com.wangzan101.mika.i18n.ClockFormat.uses24Hour = { android.text.format.DateFormat.is24HourFormat(this) }
        registerActivityLifecycleCallbacks(foreground)
        val flags = t.step("feature flags") { FeatureFlags.get(this) }
        // 设置 › 网络代理:Mika 自己的连接从第一个请求起就按它走;SOCKS 代理的账号密码经全进程的认证器给
        t.step("net proxy") {
            com.wangzan101.mika.settings.NetProxyStore.get(this)
            com.wangzan101.mika.core.net.NetProxy.shared.installSocksAuth()
        }
        // 设备档案要起 getprop 读系统属性:在后台先读好,主线程用到时不用等
        scope.launch(Dispatchers.IO) { com.wangzan101.mika.device.DeviceProfiles.current }
        // 内置助手的真实现,并开始看着助手(Mika 进程起来后,还活着的助手会自己交接 Binder)
        t.step("shell manager") { phone.shellManager.start() }
        // 连接一可用就补上默认打开的几项能力
        t.step("phone recovery") { phone.recovery.start() }
        // 内置助手每次连上,就把保留的手机数据权限一次补齐
        scope.launch(Dispatchers.IO) {
            com.wangzan101.mika.cap.phonedata.PhoneDataAutoGrant.watch(phone.shellControl.status) { phoneData.grantAll() }
        }
        // 告诉内置助手:Mika 被杀后要不要把它拉起来(有任务在跑或开了无障碍/自动恢复时才要)
        t.step("restore wish") {
            com.wangzan101.mika.cap.phone.setup.RestoreWishSync(
                phone.hub, flowOf(false), taskState.busy, phone.recoverySettings.consent,
                phone.recovery.accessibility,
            ).start()
        }
        // 上次异常退出时留下的改动(剪贴板/系统动画)在这里恢复
        scope.launch { taskRecovery.recover() }
        // 上次进程被杀时没结束的运行:现在就标为中断并告知,不等任务服务起来
        t.step("run recovery") { runRecovery.recover() }.let { if (it.isNotEmpty()) MikaLog.w("MikaTask", "${it.size} runs interrupted by process restart") }
        // 先对一下设备时区,再排闹钟
        scope.launch(Dispatchers.IO) { runCatching { TriggerRuntime.syncTimeZone(this@MikaApp); TriggerRuntime.rearm(this@MikaApp) } }
        val sinceProcessStart = android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()
        com.wangzan101.mika.diag.StartupReport.last = t.finish(sinceProcessStart).also { android.util.Log.i("MikaStartup", it.summary()) }
    }

    /** 这次进程起来时因为连着崩跳过了自动启动;用户亲手打开 Mika 后再补上。 */
    @Volatile private var skippedAutoStart = false

    /** 用户亲手打开了 Mika:启动时因为连着崩跳过的自动启动现在补上。 */
    fun resumeSkippedAutoStart() {
        if (!skippedAutoStart) return
        skippedAutoStart = false
    }
}

/** 环形日志多久落一次盘。 */
private const val LOG_FLUSH_MS = 5 * 60_000L
