package com.wangzan101.mika.work

import com.wangzan101.mika.R
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.ui.ChatCopy
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.ui.zone.CONVERSATION_ZONE_WORK

/** 干事区的一条线程:和普通对话共用 [ConversationStore],只是 `.zone` 记成 work。 */
data class WorkThread(val id: String, val title: String, val updatedAtMs: Long)

/**
 * 干事线程的索引:只列 `.zone=work` 的线程(按最近更新倒序)。从对话区默认列表/搜索里看不到它们。
 * 新建线程只写区标记和标题,不调模型起标题;首句标题用首句截断(见 [title])。
 */
class WorkThreads(private val store: ConversationStore) {
    /** 干事的线程列表,最近更新的在前;没有内容的线程不列。 */
    fun list(): List<WorkThread> =
        store.listByZone(CONVERSATION_ZONE_WORK).map { WorkThread(it.id, it.title, it.updatedAt) }

    /** 线程标题:用户/派单给的标题,没有时用第一句话,再没有用默认标题。不调模型起标题。 */
    fun title(id: String): String =
        store.title(id)
            ?: store.turns(id).firstOrNull()?.userText?.let { ChatCopy.plainTitle(it) }?.takeIf { it.isNotBlank() }
            ?: tr(R.string.chat_new)

    /** 新建一条 work 线程(写 `.zone=work`),返回编号;给了 [title] 就记成用户标题。 */
    fun create(title: String = ""): String {
        val id = store.newConversation()
        store.setZone(id, CONVERSATION_ZONE_WORK)
        val clean = title.trim()
        if (clean.isNotEmpty()) store.rename(id, clean)
        return id
    }

    /** 把已有的线程标成 work(对话区旧线程被显式选作目标时);不存在且没有区标记时不做。 */
    fun ensure(id: String) {
        val clean = id.trim()
        if (clean.isEmpty() || store.zone(clean) == CONVERSATION_ZONE_WORK) return
        if (store.exists(clean)) store.setZone(clean, CONVERSATION_ZONE_WORK)
    }

    internal fun exists(id: String): Boolean = store.exists(id)

    internal fun zone(id: String): String = store.zone(id)

    /** 新线程(还没有对话文件,只有 `.zone`)或已有线程都标成 work。 */
    internal fun markWork(id: String) {
        if (id.isNotBlank()) store.setZone(id, CONVERSATION_ZONE_WORK)
    }
}
