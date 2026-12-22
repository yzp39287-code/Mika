package com.wangzan101.mika.task.reminder

import com.wangzan101.mika.task.OccurrenceState
import com.wangzan101.mika.task.ReminderOccurrence

/**
 * 提醒 occurrence 的动作状态机(纯函数,便于 JVM 单测)。父计划([com.wangzan101.mika.core.trigger.TriggerDefinition])
 * 的任何排期字段都不在这里改:推迟/完成只动这一次 occurrence 的账。
 *
 * generation 用来挡旧令牌:推迟后 generation+1,旧通知上的「推迟」再点到就因代号对不上被忽略;
 * 而「已完成」是产品上的终态优先,同代或更旧代(<= 当前 generation)的令牌都接受,重复点幂等。
 */
object ReminderOccurrencePolicy {
    const val SNOOZE_MS = 15 * 60_000L
    const val ACTION_OPEN = "open"
    const val ACTION_SNOOZE = "snooze"
    const val ACTION_DONE = "done"

    /**
     * 「推迟 15 分钟」:返回 null 表示忽略(已 Done,或令牌 generation 不是当前代)。
     * 接受时 state=Snoozed、generation+1、snoozeUntilMs=now+15 分钟;保留原文/上下文/绑定任务等快照字段;
     * 新 generation 还没投递过,deliveredAtMs 清空;handledAtGeneration 记下这次令牌的代号。
     */
    fun snooze(occurrence: ReminderOccurrence, nowMs: Long, generation: Int): ReminderOccurrence? {
        if (occurrence.state == OccurrenceState.Done) return null
        if (occurrence.generation != generation) return null
        return occurrence.copy(
            state = OccurrenceState.Snoozed,
            generation = occurrence.generation + 1,
            snoozeUntilMs = nowMs + SNOOZE_MS,
            deliveredAtMs = null,
            handledAtMs = nowMs,
            handledAction = ACTION_SNOOZE,
            handledAtGeneration = generation,
            updatedAtMs = nowMs,
        )
    }

    /**
     * 「已完成」:返回 null 表示忽略(已经 Done,或令牌 generation 比当前还新/为负)。
     * 同代和旧代令牌都接受:`Done` 优先,清掉未触发的 snoozeUntilMs;occurrence 的 generation 不变,
     * 令牌的代号记在 handledAtGeneration。
     */
    fun done(occurrence: ReminderOccurrence, nowMs: Long, generation: Int): ReminderOccurrence? {
        if (occurrence.state == OccurrenceState.Done) return null
        if (generation < 0 || generation > occurrence.generation) return null
        return occurrence.copy(
            state = OccurrenceState.Done,
            snoozeUntilMs = null,
            handledAtMs = nowMs,
            handledAction = ACTION_DONE,
            handledAtGeneration = generation,
            updatedAtMs = nowMs,
        )
    }

    /**
     * 「去做/打开」由可见的 MainActivity 记录:不改 state,只记 handledAction="open" 与本次打开时间。
     * 已 Done 或令牌代号比当前新时返回 null;重复打开只是再记一次时间和 updatedAtMs,状态不变。
     */
    fun open(occurrence: ReminderOccurrence, nowMs: Long, generation: Int = occurrence.generation): ReminderOccurrence? {
        if (occurrence.state == OccurrenceState.Done) return null
        if (generation < 0 || generation > occurrence.generation) return null
        return occurrence.copy(
            handledAtMs = nowMs,
            handledAction = ACTION_OPEN,
            handledAtGeneration = generation,
            updatedAtMs = nowMs,
        )
    }
}
