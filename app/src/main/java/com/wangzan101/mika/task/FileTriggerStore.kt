package com.wangzan101.mika.task

import com.wangzan101.mika.core.trigger.ConditionNotify
import com.wangzan101.mika.core.trigger.ExecutionWindow
import com.wangzan101.mika.core.trigger.MemoryTriggerStore
import com.wangzan101.mika.core.trigger.ReminderContext
import com.wangzan101.mika.core.trigger.ReminderLaunch
import com.wangzan101.mika.core.trigger.normalizedCallNumber
import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.core.trigger.TriggerSnapshot
import com.wangzan101.mika.core.trigger.TriggerSource
import com.wangzan101.mika.core.trigger.TriggerStore
import com.wangzan101.mika.core.trigger.TriggerWindow
import com.wangzan101.mika.core.trigger.TriggerWindowState
import com.wangzan101.mika.core.trigger.normalizedCalendarTimes
import com.wangzan101.mika.core.trigger.isValidExecutionWindow
import com.wangzan101.mika.core.workspace.AtomicFiles
import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/** 计划扩展状态单独落盘；旧版仍能读主文件，多钟点降级为首个钟点。 */
@Serializable
private data class ConditionPlanState(
    val notifyWhen: ConditionNotify = ConditionNotify.BecomesMet,
    val cooldownMs: Long? = null,
    val lastValue: String? = null,
    val baselineValue: String? = null,
    val baselineAtMs: Long? = null,
    val lastFiredAtMs: Long? = null,
    val calendarTimes: List<String> = emptyList(),
    val source: TriggerSource = TriggerSource.Model,
    val executionWindowZone: String? = null,
    val executionWindows: List<ExecutionWindow> = emptyList(),
    val preauthorizedCallNumber: String? = null,
    /** 小应用数据来源排的计划(设计稿 §9.1):所属小应用和数据来源;旧版不认识这两个键,只能放在这里。 */
    val miniappId: String? = null,
    val miniappFeed: String? = null,
    /** 建计划的渠道;旧版不认识,只能放在这里。 */
    val channelPeer: com.wangzan101.mika.core.run.ChannelPeer? = null,
    /**
     * 提醒专用字段(主动定时提醒 §2.2):旧版不认识,只能放在这里;仅 reminderText != null 时有意义,
     * 切回任务计划(reminderText == null)时不写、读回时清空。未知枚举值由 CONDITION_JSON 回落默认。
     */
    val reminderContext: ReminderContext = ReminderContext.None,
    val reminderLaunch: ReminderLaunch = ReminderLaunch.OpenPlan,
    val reminderLinkGoal: String? = null,
)

@Serializable
private data class ConditionPlanSnapshot(
    val states: Map<String, ConditionPlanState> = emptyMap(),
    val primaryHash: String? = null,
    val previous: ConditionPlanVersion? = null,
) {
    fun forPrimary(hash: String): Map<String, ConditionPlanState> = when {
        primaryHash == null || primaryHash == hash -> states
        previous?.primaryHash == hash -> previous.states
        else -> emptyMap()
    }
}

@Serializable
private data class ConditionPlanVersion(val primaryHash: String, val states: Map<String, ConditionPlanState>)

// 未知键忽略;未知枚举值(如新版写入的新状态)落到属性默认值,不让坏 sidecar 连累整份计划。
private val CONDITION_JSON = Json { ignoreUnknownKeys = true; coerceInputValues = true }

/** 提醒绑定的任务目标最大长度,与 [TriggerDefinition] 的 init 校验保持一致。 */
private const val MAX_REMINDER_LINK_GOAL = 4_000

private fun ByteArray.sha256(): String =
    MessageDigest.getInstance("SHA-256").digest(this).joinToString("") { "%02x".format(it) }

private fun TriggerDefinition.conditionState() = ConditionPlanState(
    notifyWhen, cooldownMs, lastValue, baselineValue, baselineAtMs, lastFiredAtMs, calendarTimes, source,
    executionWindowZone, executionWindows, preauthorizedCallNumber, miniappId, miniappFeed, channelPeer,
    reminderContext, reminderLaunch, reminderLinkGoal,
)

private fun TriggerSnapshot.conditionStates(): Map<String, ConditionPlanState> =
    triggers.associate { it.id to it.conditionState() }

/** 主文件保持旧版 schema；新增字段只能进 sidecar。 */
private fun TriggerDefinition.legacy() = copy(
    notifyWhen = ConditionNotify.BecomesMet,
    cooldownMs = null,
    lastValue = null,
    baselineValue = null,
    baselineAtMs = null,
    lastFiredAtMs = null,
    calendarTimes = emptyList(),
    source = TriggerSource.Model,
    executionWindowZone = null,
    executionWindows = emptyList(),
    preauthorizedCallNumber = null,
    miniappId = null,
    miniappFeed = null,
    channelPeer = null,
    // 提醒专用字段也只进 sidecar;主文件必须保持旧 schema,旧版才读得回整份计划。
    reminderContext = ReminderContext.None,
    reminderLaunch = ReminderLaunch.OpenPlan,
    reminderLinkGoal = null,
)

private fun TriggerDefinition.withConditionState(state: ConditionPlanState?): TriggerDefinition {
    if (state == null) return this
    // 旧版改过首个钟点、或扩展列表损坏时，沿用主文件，不让 sidecar 破坏整份计划。
    val times = state.calendarTimes.takeIf { it.firstOrNull() == calendarTime &&
        runCatching { normalizedCalendarTimes(it) == it }.getOrDefault(false) }.orEmpty()
    val executionZone = state.executionWindowZone.takeIf { zone ->
        state.executionWindows.isNotEmpty() && state.executionWindows.all(::isValidExecutionWindow) &&
            runCatching { java.time.ZoneId.of(zone) }.isSuccess
    }
    // 提醒专用字段:只有固定提醒才有意义。任务计划一律清空;绑定任务目标要非空且 ≤4000 字,
    // 且只在显式 RunLinkedTask 时保留(与 PlanEditor 的写入口径一致),坏 sidecar 里的半截组合降级为默认。
    val reminder = reminderText != null
    val reminderLinkGoal = if (reminder && state.reminderLaunch == ReminderLaunch.RunLinkedTask) {
        state.reminderLinkGoal?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_REMINDER_LINK_GOAL }
    } else {
        null
    }
    val reminderLaunch = if (reminderLinkGoal != null) ReminderLaunch.RunLinkedTask else ReminderLaunch.OpenPlan
    val plan = copy(
        source = state.source,
        calendarTimes = times,
        executionWindowZone = executionZone,
        executionWindows = if (executionZone == null) emptyList() else state.executionWindows,
        // 只认规范写法;读到别的(手改、损坏)就当没授权,到时照常要确认
        preauthorizedCallNumber = state.preauthorizedCallNumber?.let(::normalizedCallNumber),
        // 两个一起才算:只剩一半(手改、损坏)就当普通计划,不让它半截地限定到某个小应用
        miniappId = state.miniappId?.takeIf { state.miniappFeed != null },
        miniappFeed = state.miniappFeed?.takeIf { state.miniappId != null },
        channelPeer = state.channelPeer,
        reminderContext = if (reminder) state.reminderContext else ReminderContext.None,
        reminderLaunch = reminderLaunch,
        reminderLinkGoal = reminderLinkGoal,
    )
    if (conditionGoal == null) return plan
    return plan.copy(
        notifyWhen = state.notifyWhen,
        cooldownMs = state.cooldownMs?.takeIf { it > 0 },
        lastValue = state.lastValue,
        baselineValue = state.baselineValue,
        baselineAtMs = state.baselineAtMs,
        lastFiredAtMs = state.lastFiredAtMs,
    )
}

/**
 * 触发器和时段账本同文件原子替换；认领时段落盘成功后才返回给派发器。
 * 扩展状态存于 sidecar，按主文件内容选择同一次提交的状态，主文件保持旧版格式。
 */
class FileTriggerStore(
    private val file: File,
    private val conditionFile: File = File(file.parentFile, file.name + ".conditions"),
) : TriggerStore {
    private data class Committed(val primaryHash: String?, val snapshot: TriggerSnapshot)

    private var committed = load()
    private var memory = MemoryTriggerStore(committed.snapshot)

    @Synchronized override fun upsert(trigger: TriggerDefinition) { memory.upsert(trigger); save() }
    @Synchronized fun edit(trigger: TriggerDefinition, original: TriggerDefinition? = null): Boolean =
        memory.edit(trigger, original).also { if (it) save() }
    @Synchronized override fun remove(id: String) { memory.remove(id); save() }
    @Synchronized override fun get(id: String) = memory.get(id)
    @Synchronized override fun all() = memory.all()
    @Synchronized override fun windows() = memory.windows()
    @Synchronized override fun claimDue(nowMs: Long, eligible: (TriggerDefinition) -> Boolean): List<TriggerWindow> =
        memory.claimDue(nowMs, eligible).also { if (it.isNotEmpty()) save() }
    @Synchronized override fun claimNow(id: String, nowMs: Long): TriggerWindow? =
        memory.claimNow(id, nowMs)?.also { save() }
    @Synchronized override fun mark(key: String, state: TriggerWindowState, reason: String?): Boolean =
        memory.mark(key, state, reason).also { if (it) save() }
    @Synchronized override fun retireDeliveredOneShots() { memory.retireDeliveredOneShots(); save() }

    private fun load(): Committed {
        val empty = Committed(null, TriggerSnapshot(emptyList(), emptyList()))
        if (!file.isFile) return empty
        val bytes: ByteArray
        val snapshot: TriggerSnapshot
        try {
            bytes = file.readBytes()
            snapshot = Json.decodeFromString<TriggerSnapshot>(bytes.toString(Charsets.UTF_8))
        } catch (_: Exception) {
            AtomicFiles.quarantine(file, AtomicFiles.Quarantine.CopyCorrupt)
            return empty
        }
        val hash = bytes.sha256()
        val states = readConditionSnapshot().forPrimary(hash)
        return Committed(hash, snapshot.copy(
            triggers = snapshot.triggers.map { it.withConditionState(states[it.id]) },
        ))
    }

    private fun readConditionSnapshot(): ConditionPlanSnapshot {
        if (!conditionFile.isFile) return ConditionPlanSnapshot()
        return runCatching {
            CONDITION_JSON.decodeFromString<ConditionPlanSnapshot>(conditionFile.readText())
        }.getOrElse {
            AtomicFiles.quarantine(conditionFile, AtomicFiles.Quarantine.CopyCorrupt)
            ConditionPlanSnapshot()
        }
    }

    private fun save() {
        val snapshot = memory.snapshot()
        try {
            val bytes = Json.encodeToString(snapshot.copy(triggers = snapshot.triggers.map { it.legacy() }))
                .toByteArray(Charsets.UTF_8)
            val hash = bytes.sha256()
            val previous = committed.primaryHash?.takeIf { it != hash }
                ?.let { ConditionPlanVersion(it, committed.snapshot.conditionStates()) }
            val state = ConditionPlanSnapshot(snapshot.conditionStates(), hash, previous)
            // Publish both versions before switching the primary. For identical primary contents,
            // the sidecar replacement itself commits edits to the extension fields.
            writeAtomic(conditionFile, CONDITION_JSON.encodeToString(state).toByteArray(Charsets.UTF_8))
            if (committed.primaryHash != hash) writeAtomic(file, bytes)
            committed = Committed(hash, snapshot)
        } catch (e: Exception) {
            memory = MemoryTriggerStore(committed.snapshot)
            throw e
        }
    }

    private fun writeAtomic(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        AtomicFiles.write(target, bytes, durable = true, move = AtomicFiles.Move.Atomic)
    }
}
