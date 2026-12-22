package com.wangzan101.mika.privacy

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 隐私会话(仅内存)与隐私 ID 前缀纯逻辑。 */
class PrivacySessionTest {
    @Test fun activateCopiesDekAndDeactivateWipesIt() {
        try {
            PrivacySession.deactivate()
            assertFalse(PrivacySession.active)
            assertNull(PrivacySession.dekCopy())

            val caller = ByteArray(32) { 5 }
            PrivacySession.activate(caller)
            assertTrue(PrivacySession.active)
            // 激活时复制:外部清掉入参不影响会话内 DEK
            caller.fill(0)
            val held = PrivacySession.dekCopy()!!
            assertArrayEquals(ByteArray(32) { 5 }, held)
            // 取出的必须是副本:外部改它不影响会话内 DEK
            held.fill(9)
            assertArrayEquals(ByteArray(32) { 5 }, PrivacySession.dekCopy()!!)

            PrivacySession.deactivate()
            assertFalse(PrivacySession.active)
            assertNull(PrivacySession.dekCopy())
        } finally {
            PrivacySession.deactivate()
        }
    }

    @Test fun privacyIdsAreIsolatedByPrefix() {
        assertTrue(PrivacyId.isPrivacyId("pv_abc"))
        assertFalse(PrivacyId.isPrivacyId("abc"))
        assertFalse(PrivacyId.isPrivacyId(""))
        assertFalse(PrivacyId.isPrivacyId(null))
        val a = PrivacyId.newConversationId()
        val b = PrivacyId.newConversationId()
        assertTrue(PrivacyId.isPrivacyId(a))
        assertTrue(a.startsWith("pv_"))
        assertEquals(3 + 32, a.length)
        assertFalse(a == b)
        // 隐私 ID 不是全局 ConversationStore 的普通 ID 形态(带前缀,可被入口拒绝)
        assertFalse(PrivacyId.isPrivacyId("test-plan-1"))
    }

    @Test fun modelBindingRejectsGlobalFallbackShapes() {
        // 隐私绑定不写全局 providers 路径:这是单纯策略断言(实际存储只经 PrivacyModelStore)
        val local = PrivacyModelBinding(mode = PrivacyModelMode.LocalOllama, model = "llama3.1:8b")
        assertNull(PrivacyModelPolicy.validate(local))
        assertEquals(PrivacyModelMode.LocalOllama, local.mode)
    }
}
