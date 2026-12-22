package com.wangzan101.mika.task

import android.content.Context
import com.wangzan101.mika.core.trigger.ReminderContext
import com.wangzan101.mika.core.trigger.ReminderLaunch
import com.wangzan101.mika.core.workspace.AtomicFiles
import java.io.File
import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 一次提醒(occurrence)的生命周期。进程重启后残留的 [Delivering] 会变成 [Unknown],不重复通知。 */
@Serializable
enum class OccurrenceState { Delivering, Delivered, Snoozed, Done, Failed, Unknown }

/**
 * 某个计划某一次到点的提醒快照和它的动作状态。键与执行账本一致:`"triggerId:dueAtMs"`。
 * [baseReminderText] 是提醒原文(不是日历正文);日历上下文只存在于当次通知里,不写进账本。
 * 推迟/完成只改这里,不改父计划([com.wangzan101.mika.core.trigger.TriggerDefinition])的任何排期字段。
 */
@Serializable
data class ReminderOccurrence(
    val key: String,
    val triggerId: String,
    val threadId: String,
    val baseReminderText: String,
    val context: ReminderContext = ReminderContext.None,
    val linkGoal: String? = null,
    val launch: ReminderLaunch = ReminderLaunch.OpenPlan,
    val state: OccurrenceState = OccurrenceState.Delivering,
    val generation: Int = 0,
    val snoozeUntilMs: Long? = null,
    val deliveredAtMs: Long? = null,
    val handledAtMs: Long? = null,
    val handledAction: String? = null,
    val handledAtGeneration: Int? = null,
    val updatedAtMs: Long,
)

/** 落盘外形;包一层对象便于以后加字段,也避免顶层是裸数组。 */
@Serializable
private data class OccurrenceLedger(val occurrences: List<ReminderOccurrence> = emptyList())

/** 未知键忽略;未知枚举值按属性默认值收下,坏的一两个字段不拖垮整本账。 */
private val OCCURRENCE_JSON = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    coerceInputValues = true
}

/**
 * 单次提醒的独立账本,文件 `filesDir/reminder-occurrences.json`,原子写入。
 * 每次操作都从盘上读(不缓存),所以 TriggerRuntime、接收器、界面各自 new 一个也能看到同一份;
 * 写失败直接抛异常,由调用方决定怎么交代(接收器记日志后返回),不会假装落盘成功。
 * 坏文件用 [AtomicFiles.quarantine] 留现场后当空账本,不崩溃。
 */
class ReminderOccurrences(private val file: File) {
    /** 全部条目,按文件里的先后顺序;读取时已把残留的 Delivering 纠正成 Unknown 并回写。 */
    fun all(): List<ReminderOccurrence> = synchronized(LOCK) { load().values.toList() }

    fun get(key: String): ReminderOccurrence? = synchronized(LOCK) { load()[key] }

    /** 按 [ReminderOccurrence.key] 幂等替换;[updatedAtMs] 由调用方按动作时间填好。写盘失败会抛出。 */
    fun put(occurrence: ReminderOccurrence) = synchronized(LOCK) {
        val entries = load()
        entries[occurrence.key] = occurrence
        save(entries)
    }

    /**
     * 原子读-改-写:在锁内读到当前条目交给 [transform];返回 null 表示忽略(不写盘),返回新条目则落盘并返回它。
     * 接收器用它保证同一 key 的“先读状态再写状态”中间不被别的写入插队。
     */
    fun update(key: String, transform: (ReminderOccurrence) -> ReminderOccurrence?): ReminderOccurrence? = synchronized(LOCK) {
        val entries = load()
        val current = entries[key] ?: return null
        val updated = transform(current) ?: return null
        entries[key] = updated
        save(entries)
        updated
    }

    /** 到点该重新送达的推迟:状态是 [OccurrenceState.Snoozed] 且推迟时间不晚于 [nowMs]。按推迟时间升序。 */
    fun dueSnoozes(nowMs: Long): List<ReminderOccurrence> = synchronized(LOCK) {
        load().values
            .filter { it.state == OccurrenceState.Snoozed && it.snoozeUntilMs != null && it.snoozeUntilMs <= nowMs }
            .sortedBy { it.snoozeUntilMs ?: Long.MAX_VALUE }
    }

    /** 下一次推迟唤醒时间:所有 [OccurrenceState.Snoozed] 且带 [ReminderOccurrence.snoozeUntilMs] 的最小值。 */
    fun nextSnoozeAt(): Long? = synchronized(LOCK) {
        load().values.asSequence()
            .filter { it.state == OccurrenceState.Snoozed }
            .mapNotNull { it.snoozeUntilMs }
            .minOrNull()
    }

    /**
     * 计划被删除/暂停(或编辑后文案/上下文变了)时调用:只清掉这个计划**还没触发**的推迟([OccurrenceState.Snoozed]);
     * 已经送达的记录与 [OccurrenceState.Done] 的幂等键保留。[nowMs] 是调用方此刻的时间口径(目前按状态判定,不看它)。
     */
    @Suppress("UNUSED_PARAMETER")
    fun cancelForTrigger(triggerId: String, nowMs: Long) = synchronized(LOCK) {
        val entries = load()
        val removed = entries.values.removeAll { it.triggerId == triggerId && it.state == OccurrenceState.Snoozed }
        if (removed) save(entries)
    }

    /**
     * 清理过期终态和旧条目,给账本瘦身,同时把幂等键保留足够久:
     * - [OccurrenceState.Done]、[Delivered]、[Failed]、[Unknown] 超过 [RETENTION_MS] 未更新即删;
     * - 每个计划只留最近 [MAX_TERMINAL_PER_TRIGGER] 条终态,更早的删掉;
     * - [OccurrenceState.Snoozed] 是还没触发的推迟,不在 prune 里删(由 [cancelForTrigger] 按计划清理)。
     */
    fun prune(nowMs: Long) = synchronized(LOCK) {
        val entries = load()
        val cutoff = nowMs - RETENTION_MS
        var changed = entries.values.removeAll { it.state in TERMINAL && it.updatedAtMs < cutoff }
        entries.values.groupBy { it.triggerId }.values.forEach { ofTrigger ->
            val extra = ofTrigger.filter { it.state in TERMINAL }
                .sortedByDescending { it.updatedAtMs }
                .drop(MAX_TERMINAL_PER_TRIGGER)
            extra.forEach { if (entries.remove(it.key) != null) changed = true }
        }
        if (changed) save(entries)
    }

    /** 按 key 删掉一条(例如确认已作废的通知对应项);不存在时什么都不做。 */
    fun remove(key: String) = synchronized(LOCK) {
        val entries = load()
        if (entries.remove(key) != null) save(entries)
    }

    /**
     * 从盘上读回:坏文件隔离后当空账本;残留的 [OccurrenceState.Delivering] 是上次进程没来得及写完结果,
     * 按 at-most-once 记成 [Unknown],不重发通知。发生纠正时顺手写回。
     */
    private fun load(): LinkedHashMap<String, ReminderOccurrence> {
        val entries = LinkedHashMap<String, ReminderOccurrence>()
        if (file.isFile) {
            val parsed = try {
                OCCURRENCE_JSON.decodeFromString<OccurrenceLedger>(file.readText(Charsets.UTF_8))
            } catch (_: Exception) {
                runCatching { AtomicFiles.quarantine(file, AtomicFiles.Quarantine.CopyCorrupt) }
                null
            }
            parsed?.occurrences?.forEach { entries[it.key] = it }
        }
        var corrected = false
        entries.replaceAll { _, occurrence ->
            if (occurrence.state != OccurrenceState.Delivering) occurrence
            else {
                corrected = true
                occurrence.copy(state = OccurrenceState.Unknown)
            }
        }
        if (corrected) runCatching { save(entries) }
        return entries
    }

    private fun save(entries: Map<String, ReminderOccurrence>) {
        file.parentFile?.mkdirs()
        val bytes = OCCURRENCE_JSON.encodeToString(OccurrenceLedger(entries.values.toList())).toByteArray(Charsets.UTF_8)
        if (!AtomicFiles.write(file, bytes, durable = true, move = AtomicFiles.Move.Atomic)) {
            throw IOException("could not write ${file.name}")
        }
    }

    companion object {
        const val FILE_NAME = "reminder-occurrences.json"

        /** 终态/旧项的保留时长:7 天。够覆盖重复广播、迟到的“完成”和锁屏上留着的通知。 */
        const val RETENTION_MS = 7L * 24 * 60 * 60 * 1000

        /** 每个计划最多留这么多条已结束的记录,防止高频提醒把账本撑大。 */
        const val MAX_TERMINAL_PER_TRIGGER = 200

        private val TERMINAL = setOf(
            OccurrenceState.Done, OccurrenceState.Delivered, OccurrenceState.Failed, OccurrenceState.Unknown,
        )

        /** 同一个进程里的账本操作串行(每个调用方各自 new 一个实例也安全)。 */
        private val LOCK = Any()

        fun default(context: Context): ReminderOccurrences = ReminderOccurrences(File(context.filesDir, FILE_NAME))
    }
}
