package com.wangzan101.mika.task

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import com.wangzan101.mika.settings.KeyCipher
import org.junit.Test

class TaskRecoveryTest {
    private class XorCipher : KeyCipher {
        override fun encrypt(plain: ByteArray) = plain.map { (it.toInt() xor 0x5a).toByte() }.toByteArray()
        override fun decrypt(data: ByteArray) = encrypt(data)
    }

    // 剪贴板留底:Mika 借着剪贴板粘贴时被杀,下次启动把用户原来的文字还回去;留底是加密的,用完即删
    @Test fun restoresClipboardFromEncryptedBackupAfterKill() {
        var stored: String? = null
        val backup = ClipBackup({ stored }, { stored = it }, XorCipher())
        backup.save("用户原来的文字", "Mika 要粘贴的")
        assertFalse(stored!!.contains("用户原来的文字"))

        val restored = mutableListOf<Pair<String, String>>()
        assertTrue(TaskRecovery.restoreClip(ClipBackup({ stored }, { stored = it }, XorCipher())) { o, u ->
            restored += o to u
            true
        })
        assertEquals(listOf("用户原来的文字" to "Mika 要粘贴的"), restored)
        assertNull(stored)
        // 没有留底就什么也不做
        assertTrue(TaskRecovery.restoreClip(backup) { _, _ -> error("nothing to restore") })
    }

    @Test fun unreadableClipboardKeepsTheEncryptedBackupForAnotherAttempt() {
        var stored: String? = null
        val backup = ClipBackup({ stored }, { stored = it }, XorCipher())
        backup.save("用户原来的文字", "Mika 要粘贴的")
        assertFalse(TaskRecovery.restoreClip(backup) { _, _ -> false })
        assertTrue(stored != null)
        assertTrue(TaskRecovery.restoreClip(backup) { _, _ -> true })
        assertNull(stored)
    }
}
