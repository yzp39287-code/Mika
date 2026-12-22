package com.wangzan101.mika.privacy

import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.core.agent.Turn
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * G1/G2 隔离(纯 JVM):隐私编号 `pv_` 绝不进全局 ConversationStore;普通对话照常。
 * 完整隔离(任务/搜索/标题/提醒/日志/网络/DB/备份)另由 PrivacyBackupTest、设备测试与静态门禁覆盖。
 */
class PrivacyIsolationTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun globalConversationStoreRejectsPrivacyIdsWithoutCreatingFiles() {
        val dir = tmp.newFolder("conversations")
        val store = ConversationStore(dir)
        val id = PrivacyId.newConversationId()
        val turn = Turn("隐私消息", "隐私回答", "succeeded")

        assertFalse("append 必须拒绝 pv_", store.append(id, turn))
        assertTrue(store.turns(id).isEmpty())
        assertFalse(store.exists(id))
        assertTrue(store.list().isEmpty())
        assertTrue(store.listByZone("chat").isEmpty())
        assertTrue(store.listByZone("work").isEmpty())
        assertFalse(store.setZone(id, "work"))
        assertEquals("chat", store.zone(id))
        assertFalse(store.setTitle(id, "泄漏标题"))
        assertFalse(store.rename(id, "泄漏标题"))
        assertNull(store.title(id))
        store.delete(id) // 不抛、不删任何东西
        assertTrue("pv_ 不得在 conversations 目录留下任何文件", dir.listFiles().orEmpty().none { it.name.startsWith(id) })
        assertFalse(File(dir, "$id.json").exists())
    }

    @Test fun normalConversationStillWorksAfterPrivacyGuards() {
        val dir = tmp.newFolder("conversations-normal")
        val store = ConversationStore(dir)
        val id = "normal-chat-1"
        assertTrue(store.append(id, Turn("你好", "你好呀", "succeeded")))
        assertEquals(1, store.turns(id).size)
        assertTrue(store.exists(id))
        assertEquals(1, store.list().map { it.id }.count { it == id })
        assertTrue(store.setZone(id, "work"))
        assertEquals("work", store.zone(id))
        assertTrue(store.setTitle(id, "普通标题"))
        assertEquals("普通标题", store.title(id))
    }

    @Test fun privacyPrefixIsNotAValidGlobalConversationId() {
        assertTrue(PrivacyId.isPrivacyId("pv_deadbeef"))
        assertFalse(PrivacyId.isPrivacyId("deadbeef"))
        assertFalse(PrivacyId.isPrivacyId(null))
        assertFalse(PrivacyId.isPrivacyId(""))
    }
}
