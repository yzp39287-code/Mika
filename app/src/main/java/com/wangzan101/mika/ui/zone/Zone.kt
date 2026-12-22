package com.wangzan101.mika.ui.zone

/** 一级区:对话区只聊天,干事区负责办事。 */
enum class Zone { Chat, Work }

/**
 * 跨区规则,纯逻辑(JVM 可穷举):
 * - 只有用户显式点了「交给干事」才允许 Chat → Work;
 * - 区内动作随时可以;跨区不带显式动作一律不做;
 * - 在区根页面按返回:干事根回到对话区;对话根交回系统/抽屉。
 */
object ZonePolicy {
    /** 只有用户显式点「交给干事」才允许 Chat → Work。 */
    fun handoffTarget(from: Zone, explicit: Boolean): Zone? = if (explicit) Zone.Work else null

    /** 跨区只允许显式动作。 */
    fun canCrossZone(from: Zone, to: Zone, explicit: Boolean): Boolean = from == to || explicit

    /** 在区根页面按返回:Work 根→Chat;Chat 根→null(交给系统/抽屉)。 */
    fun rootBack(current: Zone): Zone? = if (current == Zone.Work) Zone.Chat else null
}

/** 线程所属区:写在 `files/conversations/<id>.zone` 里;缺省为对话区。 */
const val CONVERSATION_ZONE_CHAT = "chat"
const val CONVERSATION_ZONE_WORK = "work"
