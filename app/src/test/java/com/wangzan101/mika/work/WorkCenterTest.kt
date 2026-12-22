package com.wangzan101.mika.work

import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.core.agent.DeskTurn
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.ui.zone.CONVERSATION_ZONE_CHAT
import com.wangzan101.mika.ui.zone.CONVERSATION_ZONE_WORK
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WorkCenterTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val texts = ChineseTexts()

    @Test fun workThreadsOnlyListWorkZoneAndCreateSetsMarker() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        val threads = WorkThreads(store)

        val id = threads.create("日报")
        assertEquals(CONVERSATION_ZONE_WORK, store.zone(id))
        assertEquals("work", File(dir, "$id.zone").readText())
        assertEquals("日报", threads.title(id))
        // 还没有内容时不出现在列表里;写进一轮后才列出。
        assertTrue(threads.list().isEmpty())
        store.append(id, Turn("第一句话", "", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "1", atMs = 10L))
        assertEquals(listOf(id), threads.list().map { it.id })
        assertEquals("日报", threads.list().single().title)
        assertTrue(store.list(includeArchived = true).none { it.id == id })
        assertTrue(store.search.titleMatches("日报", store.listByZone(CONVERSATION_ZONE_WORK)).isEmpty())
    }

    @Test fun untitledThreadUsesFirstLineOrDefaultWithoutCallingAModel() {
        val store = ConversationStore(tmp.newFolder())
        val threads = WorkThreads(store)
        val id = threads.create()
        assertEquals("新对话", threads.title(id))

        store.append(id, Turn("帮我整理桌面", "", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "2", atMs = 10L))
        assertEquals("帮我整理桌面", threads.title(id))
        assertEquals("帮我整理桌面", threads.list().single().title)
    }

    @Test fun ensureMarksExistingThreadAsWorkAndLeavesMissingAlone() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        val threads = WorkThreads(store)
        store.append("c", Turn("普通聊天", "好", "succeeded"))
        assertEquals(CONVERSATION_ZONE_CHAT, store.zone("c"))

        threads.ensure("c")
        assertEquals(CONVERSATION_ZONE_WORK, store.zone("c"))
        assertTrue(store.list(includeArchived = true).none { it.id == "c" })
        assertEquals(listOf("c"), store.listByZone(CONVERSATION_ZONE_WORK).map { it.id })

        threads.ensure("missing")
        assertFalse(File(dir, "missing.zone").exists())
        assertEquals(CONVERSATION_ZONE_CHAT, store.zone("missing"))
    }

    @Test fun workListIsSortedByMostRecentlyUpdated() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        val threads = WorkThreads(store)
        val older = threads.create("旧")
        val newer = threads.create("新")
        store.append(older, Turn("旧的一句", "", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "a", atMs = 10L))
        store.append(newer, Turn("新的一句", "", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "b", atMs = 20L))
        assertTrue(File(dir, "$older.json").setLastModified(1_000_000L))
        assertTrue(File(dir, "$newer.json").setLastModified(2_000_000L))
        assertEquals(listOf(newer, older), threads.list().map { it.id })
    }
}
