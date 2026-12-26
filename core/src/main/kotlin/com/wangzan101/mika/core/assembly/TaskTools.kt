package com.wangzan101.mika.core.assembly

import com.wangzan101.mika.core.agent.DO_STEPS_TOOL
import com.wangzan101.mika.core.cap.phone.AppPacing
import com.wangzan101.mika.core.cap.phone.AppTempo
import com.wangzan101.mika.core.cap.phone.PHONE
import com.wangzan101.mika.core.cap.phone.PhoneCapability
import com.wangzan101.mika.core.cap.devicefiles.DEVICE_FILES
import com.wangzan101.mika.core.cap.devicefiles.DeviceFilesCapability
import com.wangzan101.mika.core.cap.devicefiles.DeviceFilesGroup
import com.wangzan101.mika.core.cap.calendar.CALENDAR
import com.wangzan101.mika.core.cap.calendar.CalendarCapability
import com.wangzan101.mika.core.cap.calendar.CalendarGroup
import com.wangzan101.mika.core.cap.phonedata.PHONE_DATA
import com.wangzan101.mika.core.cap.phonedata.PhoneDataCapability
import com.wangzan101.mika.core.cap.phonedata.PhoneDataGroup
import com.wangzan101.mika.core.screen.uistate.IdleScroll
import com.wangzan101.mika.core.screen.uistate.PlacePace
import com.wangzan101.mika.core.general.GeneralGroup
import com.wangzan101.mika.core.learn.knowledge.GuideCatalog
import com.wangzan101.mika.core.learn.memory.MemoryStore
import com.wangzan101.mika.core.run.record.RunRecords
import com.wangzan101.mika.core.learn.memory.ProfileStore
import com.wangzan101.mika.core.learn.memory.TaskMemoryStore
import com.wangzan101.mika.core.learn.memory.UserUtterances
import com.wangzan101.mika.core.learn.skills.PersonalSkills
import com.wangzan101.mika.core.learn.skills.SkillFetch
import com.wangzan101.mika.core.screen.uistate.ScreenPort
import com.wangzan101.mika.core.self.SelfConfig
import com.wangzan101.mika.core.self.SelfPort
import com.wangzan101.mika.core.tool.AgentTool
import com.wangzan101.mika.core.tool.LegacyNames
import com.wangzan101.mika.core.tool.ToolConfig
import com.wangzan101.mika.core.tool.ToolDispatcher
import com.wangzan101.mika.core.tool.ToolIndex
import com.wangzan101.mika.core.screen.vision.ImageOps
import com.wangzan101.mika.core.screen.vision.VisionService
import com.wangzan101.mika.core.run.RunId
import com.wangzan101.mika.core.run.RunSpec
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.trigger.Scheduled
import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.core.trigger.ScheduleAdmin
import com.wangzan101.mika.core.run.ChildRunHost
import com.wangzan101.mika.core.screen.user.UserScreenSource

/**
 * 一个任务的工具:装上手机、手机数据、设备文件夹、只读日历四种能力和核心工具。这是唯一同时认识几种能力的地方。
 * 没给端口的能力照样装上(工具都不提供),按名字查声明时它们的工具也查得到。
 */
fun toolDispatcher(
    screen: ScreenPort,
    visionEnabled: Boolean = false,
    /** 只读的知识与技能目录;为空时不提供 knowledge_search / knowledge_read / skill_search / skill_read。 */
    skills: GuideCatalog? = null,
    /** 读屏时另截一张画面给运行记录(看不了图的模型也留画面)。 */
    recordFrames: Boolean = false,
    /** 看图模型;为空(设置里没有能看图的模型)时不提供视觉类工具。 */
    vision: VisionService? = null,
    /** 在 App 里一步一步操作的节奏(改动屏幕的动作之前补足停留,见 [AppPacing]);默认不等。 */
    appPacing: () -> AppPacing = { AppPacing.Off },
    /** App 的实际操作节奏(按包名,见 [AppTempo]);默认按 [skills] 里 App 知识的 pace。 */
    appTempo: (String) -> AppTempo = { pkg -> AppTempo.of(skills?.appPace(pkg)) },
    /** 哪些 App 限制浏览快慢(按包名,计屏数、受上限);默认同 [appTempo] 取 App 知识里标 careful 的。 */
    appCapped: (String) -> Boolean = { pkg -> PlacePace.of(skills?.appPace(pkg)) == PlacePace.CAREFUL },
    /** App 里新的一屏上的停留时轻轻滚几下(见 [IdleScroll]);默认不滚。 */
    appIdleScroll: () -> IdleScroll? = { null },
    /** 跨读屏的稳定编号:读屏给模型编号和 s<N>,动作前翻译回端口编号。 */
    stableRefs: Boolean = false,
    /** 写操作成功后等界面稳定再读一屏,把与上一屏的差异放进结果的 screen 字段;隐含 [stableRefs]。 */
    inlineScreen: Boolean = false,
    /** 先给模型元素表；只在元素信息明显不足时自动附图。动作仍带回元素变化。 */
    adaptiveVision: Boolean = false,
    /** 提速开关 deepLinks:提供打开链接的工具。 */
    deepLinks: Boolean = false,
    /** 记忆;和 [utterances] 都给了才提供 memory_search / memory_save / memory_edit。 */
    memory: MemoryStore? = null,
    profile: ProfileStore? = null,
    /** 用户本次说过的话,memory_save / memory_edit 的引文据此校验;AgentLoop 往里加。 */
    utterances: UserUtterances? = null,
    /** 本次任务所在的对话;记进记忆的出处。 */
    conversationId: String? = null,
    /** 本次任务的工作区(对话 ID)。 */
    workspace: () -> String = { "default" },
    /** 发给主模型的图统一编码用;为空时原样发。 */
    imageOps: ImageOps? = vision?.ops,
    /** 开局约束允许的能力；旧调用方不传时仍得到今天的工具。 */
    runSpec: RunSpec = RunSpec(RunId("legacy"), "legacy", "legacy"),
    /** 存下一个定时任务,并说明能不能准时(见 [Scheduled])。 */
    scheduleTrigger: ((TriggerDefinition) -> Scheduled)? = null,
    scheduleAdmin: ScheduleAdmin? = null,
    childHost: ChildRunHost? = null,
    /** 这个对话里用户发来的屏幕;给了而这次的话或之前几轮里带着屏幕时提供 view_user_screen。 */
    userScreens: UserScreenSource? = null,
    /** 用户的个人技能;和 [skills]、[utterances] 都给了才提供 skill_save(用户要求时写下或改一份个人技能)。 */
    personalSkills: PersonalSkills? = null,
    /** 改 Mika 自己设置的白名单入口;为空时不提供 settings_list、settings_set(见 [SelfConfig])。 */
    selfConfig: SelfConfig? = null,
    /** 存下的运行记录;给了、而这个对话之前有记过运行的轮次时提供 history_read(查之前几轮读到的东西)。 */
    runRecords: RunRecords? = null,
    /** 读 Mika 自己的状态;只对手机上、有用户的 UI 主任务给。 */
    self: SelfPort? = null,
    /** 操作 Mika 自己的界面/文件/通知/剪贴板;和 [self] 一样只对手机上、有用户的 UI 主任务给。 */
    selfOperate: SelfPort? = null,
    /** 直接读写手机数据(剪贴板、设置、应用与使用时长、只读日历……);为空时不登记。 */
    phoneData: com.wangzan101.mika.core.cap.phonedata.PhoneDataPort? = null,
    /** 只读日历的端口;没接上时工具照样给,调用如实报 calendar_unavailable。不给这个任务用就别登记(见 capabilities)。 */
    calendar: com.wangzan101.mika.core.cap.calendar.CalendarReadPort? = null,
    /** 跨会话任务摘要;给了才提供 task_memory_search / task_memory_timeline / task_memory_step。 */
    taskMemory: TaskMemoryStore? = null,
    /** 机主任务可访问的手机文件夹。 */
    deviceFiles: com.wangzan101.mika.core.cap.devicefiles.DeviceFilesPort? = null,
    /** 下载别人分享的技能;给了才提供 skill_import。 */
    skillFetch: SkillFetch? = null,
): ToolDispatcher {
    // 设备文件、授权文件夹:机主自己的任务(手机上、私聊渠道、定时)都能用
    val phoneFiles = deviceFiles?.takeIf {
        runSpec.provenance.ownerTask && runSpec.provenance.origin != RunOrigin.Child &&
            !runSpec.readOnly && (runSpec.capabilities == null || DEVICE_FILES in runSpec.capabilities)
    }
    // 只读日历只给机主自己的任务:群聊、子任务、条件检查(只读 Run)一律不登记;
    // 某个任务不给用日历,调用方把 capabilities 里的 "calendar" 去掉即可。端口没接上时工具照样给,调用如实报不可用。
    val calendarProvider: CapabilityProvider? =
        if (runSpec.provenance.ownerTask && runSpec.provenance.origin != RunOrigin.Child && !runSpec.readOnly &&
            (runSpec.capabilities == null || CALENDAR in runSpec.capabilities)) {
            object : CapabilityProvider {
                override val id = CALENDAR
                override fun open(spec: RunSpec) = CalendarCapability(calendar)
            }
        } else null
    val config = ToolConfig(visionEnabled, skills, recordFrames, vision, inlineScreen, adaptiveVision, memory, profile, utterances, conversationId,
        imageOps, scheduleTrigger, scheduleAdmin, runSpec, childHost, userScreens, personalSkills, selfConfig, runRecords, self, selfOperate,
        taskMemory = taskMemory, skillFetch = skillFetch)
    val providers: List<CapabilityProvider> = listOf(
        object : CapabilityProvider {
            override val id = PHONE
            override fun open(spec: RunSpec) = PhoneCapability(screen, deepLinks, appPacing(), appTempo, appCapped, appIdleScroll())
        },
    ) + listOfNotNull(phoneData?.let { port ->
        object : CapabilityProvider {
            override val id = PHONE_DATA
            override fun open(spec: RunSpec) = PhoneDataCapability(port)
        }
    }, phoneFiles?.let { port ->
        object : CapabilityProvider {
            override val id = DEVICE_FILES
            override fun open(spec: RunSpec) = DeviceFilesCapability(port, workspace)
        }
    }, calendarProvider)
    return RunAssembler(providers).assemble(runSpec, config, stableRefs, FORMER_PREFIX, RENAMED, RETIRED, MOVED)
}

/** 改名前各能力工具名的前缀:手机工具没有前缀。 */
private val FORMER_PREFIX = mapOf(PHONE to "")
/** 屏幕工具第二次改名时动词部分的变化(以前 → 现在)。 */
private val SCREEN_VERBS_MOVED = mapOf(
    "dump_elements" to "list_elements", "locate_on_screen" to "find_visually",
    "screen_description" to "describe", "check_screen" to "diagnose",
)

/** 除了前缀,其余部分也改过的(现在的名字 → 最早的名字;第二次改名的屏幕工具最早是几块屏共用的那个名字)。 */
private val RENAMED: Map<String, String> = SCREEN_VERBS_MOVED.map { (old, now) -> "${PHONE}_$now" to old }.toMap()

/**
 * 整个换了名字的(以前的名字 → 现在的名字)。一个拆成知识、技能两个的列两个:模型调旧名时按参数挑(见 [LegacyNames.replacements]),
 * 文字里的旧名两个都写上。
 */
private val MOVED: Map<String, List<String>> = mapOf(
    "find_skills" to listOf("knowledge_search", "skill_search"),
    "skill_view" to listOf("knowledge_read", "skill_read"),
    "run_script" to listOf("run_bundled_script"),
    "report_barrier" to listOf("handle_obstacle"),
    "report_failure" to listOf("end_not_done"),
    "request_input" to listOf("ask_user"),
    "user_takeover" to listOf("hand_to_user"),
    "recall_screenshot" to listOf("view_past_screens"),
    "list_folder_files" to listOf("list_device_files"),
    "list_device_directory_hints" to listOf("list_device_files"),
) + SCREEN_VERBS_MOVED.flatMap { (old, now) -> listOf("${PHONE}_$old" to listOf("${PHONE}_$now")) }

/** 去掉了、没有替代工具的(以前的名字 → 现在怎么做):以前用工具交结果,现在不带调用的回复就是回答。 */
private val RETIRED = mapOf(
    "finish" to "reply to the user with your answer as text, without calling any tool",
    "phone_ask_app_ai" to "read the app's own screens yourself (asking an app's built-in AI assistant is no longer available)",
)

/** 改名前的工具名 → 现在的名字(读旧的路线、运行记录、个人技能时用)。 */
fun legacyNames(): LegacyNames =
    LegacyNames(knownTools(), FORMER_PREFIX, RENAMED, retired = RETIRED, moved = MOVED)

/** 读运行记录用的工具声明:改名前记下的旧名也认成现在的工具(动作、能力相同),旧的记录和新的评分一样。 */
fun recordedTools(): ToolIndex = legacyNames().let { legacy -> ToolIndex(allTools()) { legacy.resolve(it) } }

/** Mika 所有可能提供的工具,按发给模型的顺序。 */
internal fun allTools(): List<AgentTool> =
    GeneralGroup.tools + PhoneCapability.tools() + PhoneDataGroup.tools + DeviceFilesGroup.tools + CalendarGroup.tools

/** Mika 所有可能提供的工具的声明。 */
fun knownTools(): ToolIndex = ToolIndex(allTools())

/** Mika 所有可能提供的工具名(技能文档里提到的工具名据此校验)。 */
fun knownToolNames(): Set<String> = knownTools().names + DO_STEPS_TOOL
