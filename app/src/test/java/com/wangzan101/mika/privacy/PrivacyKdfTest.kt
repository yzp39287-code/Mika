package com.wangzan101.mika.privacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** PBKDF2-HMAC-SHA256 / verifier / 内存清零(纯 JVM)。 */
class PrivacyKdfTest {
    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    @Test fun knownRfcVectorMatches() {
        // PBKDF2-HMAC-SHA256, password="password", salt="salt", c=1, dkLen=32(标准测试向量)
        val key = PrivacyKdf.derive("password".toCharArray(), "salt".toByteArray(Charsets.UTF_8), 1)
        assertEquals("120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b", hex(key))
        assertEquals(PrivacyKdf.KEY_BYTES, key.size)
    }

    @Test fun saltIsRandomAndLongEnough() {
        val a = PrivacyKdf.newSalt()
        val b = PrivacyKdf.newSalt()
        assertEquals(PrivacyKdf.SALT_BYTES, a.size)
        assertNotEquals(hex(a), hex(b))
        assertEquals(600_000, PrivacyKdf.ITERATIONS)
    }

    @Test fun verifierIsDeterministicAndDistinctPerKey() {
        val salt = PrivacyKdf.newSalt()
        val k1 = PrivacyKdf.derive("correct horse".toCharArray(), salt, 10)
        val k2 = PrivacyKdf.derive("correct horse".toCharArray(), salt, 10)
        val k3 = PrivacyKdf.derive("wrong horse".toCharArray(), salt, 10)
        assertEquals(hex(PrivacyKdf.verifier(k1)), hex(PrivacyKdf.verifier(k2)))
        assertNotEquals(hex(PrivacyKdf.verifier(k1)), hex(PrivacyKdf.verifier(k3)))
        assertTrue(PrivacyKdf.constantTimeEquals(k1, k2))
        assertFalse(PrivacyKdf.constantTimeEquals(k1, k3))
        assertFalse(PrivacyKdf.constantTimeEquals(k1, null))
        assertFalse(PrivacyKdf.constantTimeEquals(k1, k1.copyOf(k1.size - 1)))
    }

    @Test fun invalidInputsAreRejectedAndWipeClearsBuffers() {
        assertThrows(IllegalArgumentException::class.java) { PrivacyKdf.derive("x".toCharArray(), ByteArray(32), 0) }
        assertThrows(IllegalArgumentException::class.java) { PrivacyKdf.derive(CharArray(0), ByteArray(32), 1) }
        val bytes = byteArrayOf(1, 2, 3)
        PrivacyKdf.wipe(bytes)
        assertTrue(bytes.all { it == 0.toByte() })
        val chars = charArrayOf('a', 'b')
        PrivacyKdf.wipe(chars)
        assertTrue(chars.all { it == '\u0000' })
    }
}
