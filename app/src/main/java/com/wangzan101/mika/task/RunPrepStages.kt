package com.wangzan101.mika.task

import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.i18n.AppLanguage
import com.wangzan101.mika.core.agent.SystemPrompt
import com.wangzan101.mika.core.prompt.PersonaPrompt
import com.wangzan101.mika.core.run.record.Redactor
import com.wangzan101.mika.core.learn.memory.UserUtterances
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.run.RunId
import com.wangzan101.mika.core.run.RunSpec
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.learn.knowledge.KnowledgeStore
import com.wangzan101.mika.core.learn.knowledge.GuideCatalog
import com.wangzan101.mika.core.run.record.RunSink
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.settings.MemorySwitches
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.wangzan101.mika.core.assembly.legacyNames
import com.wangzan101.mika.task.TaskRun.Companion.TAG

// 运行装配:模型、运行记录、记忆与知识、提示词
internal suspend fun TaskRun.assembleModels(snapshot: TaskModelSnapshot): RunModels? {
    val model = snapshot.main ?: return null
    val light = snapshot.light
    val decision = env.decisionModel(service)
    // 同一模型分成两个实例并不会更便宜或更快;禁止它给批量/收尾工具反而只会增加改派和逐步操作。
    // 这只跳过逐步分工,轻量角色仍可用于意图判断、标题和收尾等辅助调用。
    val routedLight = light?.takeIf { snapshot.routeLightSeparately }
    val vision = snapshot.vision
    val visionFallbacks = snapshot.visionFallbacks
    val lightFallbacks = snapshot.lightFallbacks

    val (knowledge, skills) = withContext(Dispatchers.IO) {
        // 不是主人在说话:只用随 App 带的知识,学到的笔记不给
        if (guest) return@withContext KnowledgeStore(KnowledgeStore.loadBundled()) to GuideCatalog.loadBundled()
        // 自学的 App 知识里改名前写下的工具名换成现在的
        val learnedNotes = legacyNames().let { legacy -> memoryRuntime.appKnowledge().notes().mapValues { it.value.copy(text = legacy.rewrite(it.value.text)) } }
        KnowledgeStore(KnowledgeStore.loadBundled(), learnedNotes) to GuideCatalog.loadBundled()
    }
    return RunModels(model, light, decision, routedLight, vision, visionFallbacks, lightFallbacks,
        snapshot.mainFallbacks, knowledge, skills)
}

internal suspend fun TaskRun.assembleRecord(a: RunAssembly): RunRecord {
    var record by a::record
    var runRecords by a::runRecords
    val resources = a.resources
    val traces = a.traces
    val traceTicket = a.traceTicket
    // 记录开不起来就不记,任务照跑
    val sink: RunSink = withContext(Dispatchers.IO) {
        runCatching {
            val runs = (service.application as com.wangzan101.mika.MikaApp).runRecords.also { runRecords = it }
            runs.open(goal).also { opened ->
                record = opened
                runState._runId.value = opened.runId
                service.rememberRecord(this@assembleRecord, opened.runId)
            }
        }.onFailure { MikaLog.w(TAG, "run record unavailable, running without it", it) }.getOrNull()
    } ?: RunSink.NONE
    val trace = record?.takeIf { traceTicket != null }?.let { run ->
        resources.acquire(Dispatchers.IO, traces.store::finish) { traces.start(traceTicket, run.runId) }
    }
    return RunRecord(sink, trace)
}

internal suspend fun TaskRun.assembleMemory(m: RunModels, ph: RunPhone): RunMemory {
    val skills = m.skills
    val phoneScreen = ph.phoneScreen
    // 装了哪些 App:每个任务读一次,读不到就当没有;参考资料用
    val apps = try { phoneScreen.listApps() } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    val speed = FeatureFlags.get(service).speedFlags()
    // 记忆与个人技能:进程内同一份;记忆一直用,只有访客按次关
    val switches = MemorySwitches().let { sw ->
        // 不是主人在说话:和记忆总开关关着一样(不检索、不注入、不提取、没有记忆工具),也不学技能、不记任务摘要
        if (guest) sw.copy(useMemory = false, autoRemember = false, learnSkills = false, rememberTasks = false) else sw
    }
    val memory = if (switches.useMemory) withContext(Dispatchers.IO) { memoryRuntime.store() } else null
    val taskMemory = if (switches.taskMemoryEnabled) withContext(Dispatchers.IO) { memoryRuntime.taskMemory() } else null
    val profileSnapshot = if (switches.useMemory) withContext(Dispatchers.IO) {
        runCatching { memoryRuntime.profile().snapshot() }.onFailure { MikaLog.w(TAG, "profile unavailable", it) }.getOrDefault(emptyList())
    } else emptyList()
    // 用户本次说的话:记忆的引文、按用户要求写下技能的引文都据此核对(只在内存里,任务开始清空)
    val utterances = UserUtterances()
    // 改名前沉淀的个人技能:里面的旧工具名载入时换成现在的
    val catalog = if (guest) skills else GuideCatalog.withPersonal(
        skills, memoryRuntime.skills(), legacyNames()::rewrite,
    )
    return RunMemory(apps, speed, switches, memory, taskMemory, profileSnapshot, utterances, catalog)
}

internal suspend fun TaskRun.assemblePrompt(a: RunAssembly, priorTurns: List<Turn>): RunPrompt {
    // 这个对话里用户发来的屏幕(跟着对话存在工作区里)
    val userScreens = (service.application as MikaApp).userScreens.source(conversationId)
    // 人格是设置里选的在用的那一套,对所有对话一样;条件检查是内部只读 JSON 检查,不继承人格。
    // 对话旁文件里以前存的绑定不再读。
    val persona = if (conditionCheck || !FeatureFlags.get(service).persona() ||
        env.modelFactory !== TaskEnvironment.defaultModelFactory) null
    else (service.application as MikaApp).personas.active()
    // 称呼是助理的自称(默认 Mika):身份句和人格层的固定头都用它。
    val assistant = PersonaPrompt.nickname(persona?.nickname)
    // 人格拼在身份、准则、通用规则之后;子任务和主任务用同一份。
    // 选项全默认、正文也为空时没有可拼的层。
    val personaLayer = persona?.let { PersonaPrompt.layer(it.name, it.prompt, it.style, assistant) }
    val appLang = AppLanguage.current(service)
    val promptWithPersona = SystemPrompt.withPersona(SystemPrompt.identity(assistant), personaLayer)
    val basePrompt = SystemPrompt.withLanguage(promptWithPersona, appLang.tag)
    // 这一轮用了人格:拼出了人格层,或者只改了称呼;两样都没有就不记
    val personaLabel = if (persona != null && (personaLayer != null || assistant != PersonaPrompt.DEFAULT_NICKNAME)) {
        Redactor.text("${persona.name} · v${persona.revision}")
    } else null
    val runSpec = RunSpec(RunId(key), goal, conversationId,
        priorTurns,
        provenance, null, readOnly = conditionCheck,
        preauthorizedCallNumber = preauthorizedCallNumber,
        guest = guest, replay = true)
    return RunPrompt(userScreens, basePrompt, personaLabel, runSpec)
}
