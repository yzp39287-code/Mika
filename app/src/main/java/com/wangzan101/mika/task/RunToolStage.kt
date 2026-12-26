package com.wangzan101.mika.task

import com.wangzan101.mika.core.screen.uistate.IdleScroll
import kotlin.random.Random
import com.wangzan101.mika.cap.sandbox.GrantedFolderFiles
import com.wangzan101.mika.cap.sandbox.SandboxStatus
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.core.agent.AgentLoop
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.run.RunSpec
import com.wangzan101.mika.core.run.ChildAgentRunner
import com.wangzan101.mika.core.screen.vision.VisionService
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.settings.SelfConfigImpl
import com.wangzan101.mika.media.BitmapImageOps
import kotlinx.coroutines.launch
import com.wangzan101.mika.core.assembly.toolDispatcher

private const val DEVICE_FILES_CAPABILITY = "device_files"

/** 与核心 TaskTools.phoneFiles 相同的条件:只有机主主任务能拿到设备文件,子任务、访客、只读运行都不给。 */
internal fun allowsDeviceFiles(runSpec: RunSpec): Boolean {
    val capabilities = runSpec.capabilities
    return runSpec.provenance.ownerTask && runSpec.provenance.origin != RunOrigin.Child &&
        !runSpec.readOnly &&
        (capabilities == null || DEVICE_FILES_CAPABILITY in capabilities)
}

internal fun allowsFolderGrants(status: SandboxStatus, runSpec: RunSpec) =
    status !is SandboxStatus.Unsupported && allowsDeviceFiles(runSpec)

// 运行装配:工具分发器
internal suspend fun TaskRun.assembleTools(a: RunAssembly, m: RunModels, ph: RunPhone, mem: RunMemory, rec: RunRecord, pr: RunPrompt): RunTools {
    var dispatcher by a::dispatcher
    val side = a.side
    val model = m.model
    val vision = m.vision
    val visionFallbacks = m.visionFallbacks
    val pace = ph.pace
    val accessedPhone = ph.accessedPhone
    val speed = mem.speed
    val memory = mem.memory
    val taskMemory = mem.taskMemory
    val utterances = mem.utterances
    val catalog = mem.catalog
    val sink = rec.sink
    val userScreens = pr.userScreens
    val basePrompt = pr.basePrompt
    val personaLabel = pr.personaLabel
    val runSpec = pr.runSpec
    // 各来源能拿到哪些能力统一查 OriginCapabilities;下面只再叠加本次运行的条件
    val allowed = OriginCapabilities.of(provenance)
    // 询问 / 自主:电脑交来的任务不管开关,照样先问
    val runApproval = (service.application as MikaApp).approvalControl.start(alwaysAsk = allowed.alwaysAsk)
        .also { a.approval = it }
    // 看图模型主任务和子代理共用一份:子代理也能看图,发给模型的图也按同一编码
    val visionService = vision?.let {
        VisionService(it, BitmapImageOps, fallbacks = visionFallbacks, onModelSwitch = { from, to, _ ->
            sink.event(RunEvent.State(System.currentTimeMillis(), "vision_fallback", "${from.name} -> ${to.name}"))
        })
    }
    // 子代理(spawn_agent):机主自己的任务(手机上、定时)给;子任务和主任务同一套确认。
    // 子任务和主任务一样能点、能滑、能填:一次只派一个时共用主任务的手机屏(主任务这时在等它)。
    val childRunner = if (allowed.childAgents) ChildAgentRunner(
        create = { childSpec, _ ->
            val childTools = toolDispatcher(
                screen = accessedPhone,
                visionEnabled = model.capabilities.vision,
                skills = catalog,
                recordFrames = true,
                vision = visionService,
                appPacing = { pace.appPacing() }, appTempo = { pace.of(it).tempo }, appCapped = { pace.capped(it) },
                appIdleScroll = { IdleScroll(Random.Default) },
                stableRefs = speed.inlineScreen, inlineScreen = speed.inlineScreen, adaptiveVision = speed.adaptiveVision,
                deepLinks = speed.deepLinks,
                memory = memory, profile = if (memory != null) memoryRuntime.profile() else null,
                utterances = utterances, conversationId = conversationId,
                workspace = { workspaceKey.wire }, runSpec = childSpec,
                userScreens = userScreens,
                personalSkills = memoryRuntime.skills(),
                selfConfig = SelfConfigImpl(FeatureFlags.get(service)),
                runRecords = (service.application as MikaApp).runRecords.reader(),
                taskMemory = taskMemory,
                skillFetch = com.wangzan101.mika.skills.SkillSources.fetch,
            )
            childTools.manualControl = manualControl
            AgentLoop(model, childTools, basePrompt, maxSteps = childSpec.stepBudget ?: AgentLoop.UNLIMITED_STEPS,
                // 子任务跟着询问 / 自主;询问时它也过关卡,子任务里花钱的一步一律不做
                confirmations = runApproval.gate(), approvals = runApproval, autonomous = runApproval.startedAutonomous,
                // 子任务也操作手机(一次只派一个时,见 SpawnAgent):和主任务同一道每步关卡,也不碰 Mika 自己的界面
                gate = gate?.let { g -> stepGate(ph, g) } ?: {}, selfPackage = service.packageName,
                reviewFinalAnswer = false, flags = speed, outwardPacing = pace.outwardPacing(), personaLabel = personaLabel)
        },
        store = (service.application as MikaApp).childRuns,
        ownerAlive = { job?.isActive == true },
    ).also { children = it } else null
    val deviceImports = if (allowed.deviceImports && !runSpec.readOnly) {
        DeviceWorkspaceImports(SandboxDirs(service), sandbox::freeBytes, DeviceImportStore.get(service),
            resolveWorkspace = { workspaceKey }, conversationIdFor = { conversationId })
    } else null
    val folders = if (allowsFolderGrants(sandbox.status(), runSpec)) sandbox.folderFiles as? GrantedFolderFiles else null
    val tools = toolDispatcher(
        screen = accessedPhone,
        visionEnabled = model.capabilities.vision,
        skills = catalog,
        recordFrames = true,
        vision = visionService,
        // 在 App 里一步一步操作:动作之间停一会儿,限制浏览快慢的 App 停得更久、屏数有上限
        appPacing = { pace.appPacing() },
        appTempo = { pace.of(it).tempo },
        appCapped = { pace.capped(it) },
        appIdleScroll = { IdleScroll(Random.Default) },
        stableRefs = speed.inlineScreen, inlineScreen = speed.inlineScreen,
        adaptiveVision = speed.adaptiveVision,
        deepLinks = speed.deepLinks,
        memory = memory,
        profile = if (memory != null) memoryRuntime.profile() else null,
        utterances = utterances,
        conversationId = conversationId,
        // 同项目对话共用 p:<projectId>,其余按对话隔离
        workspace = { workspaceKey.wire },
        imageOps = BitmapImageOps,
        runSpec = runSpec,
        // 定时计划:机主自己的任务能在手机上建
        scheduleTrigger = if (!allowed.schedule) null else { trigger -> TriggerRuntime.schedule(service, trigger) },
        scheduleAdmin = if (allowed.scheduleAdmin) LocalScheduleAdmin(service) else null,
        childHost = childRunner,
        userScreens = userScreens,
        // 用户要求时写下或改写个人技能(和自学收下的放在同一处,设置里立刻能看到)
        personalSkills = memoryRuntime.skills(),
        // 用户在对话里给链接时导入别人的技能(进待确认)
        skillFetch = com.wangzan101.mika.skills.SkillSources.fetch,
        // 这个对话之前几轮的运行记录(只读;history_read 只认 runSpec 里这个对话的轮次)
        runRecords = (service.application as MikaApp).runRecords.reader(),
        // 设置里能改的几项可逆偏好
        selfConfig = SelfConfigImpl(FeatureFlags.get(service)),
        // 直接读写手机数据(剪贴板、设置、应用与使用时长、只读日历……);条件检查只读但不给
        phoneData = (service.application as MikaApp).phoneData.takeIf { !conditionCheck },
        // 只读日历:端口只交给机主自己的任务
        calendar = (service.application as MikaApp).calendar.port().takeIf {
            allowed.calendar && !conditionCheck && !guest && provenance.origin != RunOrigin.Child
        },
        // 跨会话任务摘要
        taskMemory = taskMemory,
        deviceFiles = deviceImports?.takeIf { allowsDeviceFiles(runSpec) }?.let { imports ->
            AndroidDeviceFiles(phoneServices.hub, com.wangzan101.mika.settings.DeviceDirectoryStore.get(service), imports, folders)
        },
    )
    dispatcher = tools
    tools.manualControl = manualControl
    manualTargetNow = target@{
        if (stopPressed || job?.isActive != true || takeover?.handedOver == true) return@target null
        val frame = runState._frames.value ?: return@target null
        val p = phone ?: return@target null
        val display = p.display.current ?: return@target null
        if (!a.previewAllowed()) return@target null
        TaskRun.ManualTarget(accessedPhone, "phone:${display.displayId}", frame.width, frame.height, display.width, display.height)
    }
    side.launch { manualControl.state.collect { loop?.state?.value?.let(::publish) } }
    return RunTools(runApproval, tools)
}
