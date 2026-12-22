package com.wangzan101.mika.chat

import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.ui.zone.CONVERSATION_ZONE_CHAT
import com.wangzan101.mika.ui.zone.CONVERSATION_ZONE_WORK
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ConversationZoneTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun dir() = tmp.newFolder()

    @Test fun oldConversationsDefaultToChat() {
        val dir = dir()
        val store = ConversationStore(dir)
        store.append("old", Turn("旧对话第一句", "在的", "succeeded"))

        assertEquals(CONVERSATION_ZONE_CHAT, store.zone("old"))
        assertEquals(listOf("old"), store.list().map { it.id })
        assertTrue(store.listByZone(CONVERSATION_ZONE_WORK).isEmpty())
        // 没写过区标记的旧数据不迁移、不改写旁文件
        assertFalse(File(dir, "old.zone").exists())
        assertEquals(CONVERSATION_ZONE_CHAT, ConversationStore(dir).zone("old"))
    }

    @Test fun setZoneSeparatesListsPersistently() {
        val dir = dir()
        val store = ConversationStore(dir)
        store.append("chat", Turn("聊聊天", "好", "succeeded"))
        store.append("work", Turn("干件事", "好", "succeeded"))
        assertTrue(store.setZone("work", CONVERSATION_ZONE_WORK))
        assertEquals("work", File(dir, "work.zone").readText())
        assertTrue(store.setZone("chat", CONVERSATION_ZONE_CHAT))

        assertEquals(listOf("chat"), store.list(includeArchived = true).map { it.id })
        assertEquals(listOf("work"), store.listByZone(CONVERSATION_ZONE_WORK).map { it.id })
        assertEquals(listOf("chat"), store.listByZone(CONVERSATION_ZONE_CHAT).map { it.id })
        assertEquals(listOf("chat"), store.listForConsole(20).map { it.id })

        val reopened = ConversationStore(dir)
        assertEquals(CONVERSATION_ZONE_WORK, reopened.zone("work"))
        assertEquals(CONVERSATION_ZONE_CHAT, reopened.zone("chat"))
        assertEquals(listOf("work"), reopened.listByZone(CONVERSATION_ZONE_WORK).map { it.id })
    }

    @Test fun onlyChatAndWorkAreAcceptedZones() {
        val dir = dir()
        val store = ConversationStore(dir)
        store.append("w", Turn("一句话", "好", "succeeded"))
        assertFalse(store.setZone("w", "other"))
        assertFalse(store.setZone("w", ""))
        assertEquals(CONVERSATION_ZONE_CHAT, store.zone("w"))
        assertTrue(store.setZone("w", CONVERSATION_ZONE_WORK))
        assertEquals(CONVERSATION_ZONE_WORK, store.zone("w"))
        // 写坏的标记按对话区算
        File(dir, "w.zone").writeText("garbage")
        assertEquals(CONVERSATION_ZONE_CHAT, ConversationStore(dir).zone("w"))
    }

    @Test fun deletingConversationAlsoRemovesZoneMarker() {
        val dir = dir()
        val store = ConversationStore(dir)
        store.append("w", Turn("干件事", "好", "succeeded"))
        store.setZone("w", CONVERSATION_ZONE_WORK)
        assertTrue(File(dir, "w.zone").isFile)

        store.delete("w")
        assertFalse(File(dir, "w.zone").exists())
        assertEquals(CONVERSATION_ZONE_CHAT, store.zone("w"))
        assertTrue(store.listByZone(CONVERSATION_ZONE_WORK).isEmpty())
    }

    @Test fun globalSearchAndCandidatesOnlySeeChatThreads() {
        val dir = dir()
        val store = ConversationStore(dir)
        store.append("chat1", Turn("hello report", "done", "succeeded"))
        store.append("work1", Turn("hello report", "done", "succeeded"))
        store.setZone("work1", CONVERSATION_ZONE_WORK)

        val workCandidates = store.listByZone(CONVERSATION_ZONE_WORK)
        assertEquals(listOf("work1"), workCandidates.map { it.id })
        // 即使调用方把 work 线程塞进候选,搜索本身也只认对话区
        assertTrue(store.search.titleMatches("report", workCandidates).isEmpty())
        val hits = runBlocking { store.search.search("report", workCandidates).hits }
        assertTrue(hits.isEmpty())
        val chatHits = runBlocking { store.search.search("report", store.list(includeArchived = true)).hits }
        assertEquals(listOf("chat1"), chatHits.map { it.id })
    }

    @Test fun pendingChatDraftsStayOutOfWorkList() {
        val dir = dir()
        val store = ConversationStore(dir)
        store.setZone("workDraft", CONVERSATION_ZONE_WORK)
        val draft = ConversationSummary("workDraft", "新任务", 0L)
        assertTrue(store.listPage(0, 20, pending = listOf(draft)).isEmpty())
        assertTrue(store.listPage(0, 20, pending = listOf(draft), zone = CONVERSATION_ZONE_WORK).isNotEmpty())
        // 没区标记的草稿默认对话区
        assertEquals(listOf("chatDraft"), store.listPage(0, 20, pending = listOf(ConversationSummary("chatDraft", "新对话", 0L))).map { it.id })
    }
}
