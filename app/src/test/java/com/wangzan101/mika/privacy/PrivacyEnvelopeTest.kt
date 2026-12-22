package com.wangzan101.mika.privacy

import com.google.crypto.tink.Aead
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 用 JCA AES-GCM 模拟 Tink AndroidKeystore Aead(纯 JVM 测信封/密钥层,不碰 Keystore/SQLCipher)。 */
class FakeAead(private val key: ByteArray = ByteArray(32) { (it + 1).toByte() }) : Aead {
    var failDecrypt = false
    private val random = SecureRandom()

    override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray {
        val nonce = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(associatedData)
        return nonce + cipher.doFinal(plaintext)
    }

    override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray {
        if (failDecrypt) throw AEADBadTagException("simulated keystore failure")
        if (ciphertext.size <= 12) throw AEADBadTagException("short")
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(128, ciphertext.copyOfRange(0, 12)),
            )
            cipher.updateAAD(associatedData)
            return cipher.doFinal(ciphertext.copyOfRange(12, ciphertext.size))
        } catch (e: AEADBadTagException) {
            throw e
        } catch (e: GeneralSecurityException) {
            throw AEADBadTagException(e.message)
        }
    }
}

/** 信封加密:KDF→verifier→pwKey 包 DEK→Tink 设备层再包;错误分类;改密;清零。 */
class PrivacyEnvelopeTest {
    private val aead = FakeAead()
    private val iterations = 50
    private val now = 1_700_000_000_000L

    private fun create(password: String = "correct horse battery"): Pair<PrivacyLockState, ByteArray> =
        PrivacyEnvelope.create(password.toCharArray(), iterations, aead, now)

    @Test fun createThenUnlockReturnsSameDekAndStateHasNoPlaintext() {
        val (state, dek) = create()
        assertEquals(iterations, state.iterations)
        assertEquals("pbkdf2-hmac-sha256", state.kdf)
        assertTrue(state.initialized)
        assertEquals(32, dek.size)
        assertFalse(state.saltB64.isBlank())
        // 状态里只有 verifier 与设备层密文,不含 DEK / 口令 / pwKey
        assertFalse(state.wrappedDeviceB64.contains("correct horse"))
        assertNotEquals(PrivacyEnvelope.b64(dek), state.wrappedDeviceB64)
        assertNotEquals(PrivateData.hex(dek), state.saltB64)

        val unlocked = PrivacyEnvelope.unlock("correct horse battery".toCharArray(), state, aead)
        assertArrayEquals(dek, unlocked)
        PrivacyKdf.wipe(dek)
        PrivacyKdf.wipe(unlocked)
    }

    @Test fun wrongPasswordIsDistinctFromKeyFailure() {
        val (state, dek) = create()
        try {
            assertThrows(WrongPasswordException::class.java) {
                PrivacyEnvelope.unlock("wrong password".toCharArray(), state, aead)
            }
            // 设备层解不开(Keystore 不可用/密文被换)是 KeyUnavailable,不能被当成“密码错误”而走入重置
            aead.failDecrypt = true
            assertThrows(PrivacyKeyUnavailableException::class.java) {
                PrivacyEnvelope.unlock("correct horse battery".toCharArray(), state, aead)
            }
        } finally {
            aead.failDecrypt = false
            PrivacyKdf.wipe(dek)
        }
    }

    @Test fun tamperedCiphertextFailsClosed() {
        val (state, dek) = create()
        try {
            val raw = PrivacyEnvelope.unb64(state.wrappedDeviceB64)
            raw[raw.size - 1] = (raw[raw.size - 1].toInt() xor 0x01).toByte()
            val fixed = state.copy(wrappedDeviceB64 = PrivacyEnvelope.b64(raw))
            val wrong = runCatching { PrivacyEnvelope.unlock("correct horse battery".toCharArray(), fixed, aead) }
            assertTrue(wrong.isFailure)
            // 损坏一律是 KeyUnavailable(fail-closed),不是 WrongPassword
            assertTrue(wrong.exceptionOrNull() is PrivacyKeyUnavailableException)
            val brokenSalt = state.copy(saltB64 = "not-base64!!")
            assertThrows(PrivacyKeyUnavailableException::class.java) {
                PrivacyEnvelope.unlock("correct horse battery".toCharArray(), brokenSalt, aead)
            }
        } finally {
            PrivacyKdf.wipe(dek)
        }
    }

    @Test fun eachInstallGetsFreshSaltAndWrappedData() {
        val (a, dak) = create()
        val (b, dbk) = create()
        try {
            assertNotEquals(a.saltB64, b.saltB64)
            assertNotEquals(a.verifierB64, b.verifierB64)
            assertNotEquals(PrivateData.hex(dak), PrivateData.hex(dbk))
        } finally {
            PrivacyKdf.wipe(dak)
            PrivacyKdf.wipe(dbk)
        }
    }

    @Test fun changePasswordKeepsDekAndInvalidatesOldPassword() {
        val (state, dek) = create()
        try {
            val changed = PrivacyEnvelope.changePassword(
                "correct horse battery".toCharArray(), "a brand new passphrase".toCharArray(), state, aead, now + 1000,
            )
            assertNotEquals(state.saltB64, changed.saltB64)
            assertEquals(0, changed.failedAttempts)
            assertThrows(WrongPasswordException::class.java) {
                PrivacyEnvelope.unlock("correct horse battery".toCharArray(), changed, aead)
            }
            val again = PrivacyEnvelope.unlock("a brand new passphrase".toCharArray(), changed, aead)
            assertArrayEquals(dek, again)
            PrivacyKdf.wipe(again)
        } finally {
            PrivacyKdf.wipe(dek)
        }
    }

    @Test fun secretBoxRoundTripAndWrongContextFails() {
        val dek = ByteArray(32) { 9 }
        val sealed = PrivacySecretBox.seal(dek, "sk-private-123".toByteArray(), "aad/v1")
        val plain = PrivacySecretBox.open(dek, sealed, "aad/v1")
        assertNotNull(plain)
        assertEquals("sk-private-123", plain!!.toString(Charsets.UTF_8))
        assertNull(PrivacySecretBox.open(dek, sealed, "other/v1"))
        assertNull(PrivacySecretBox.open(ByteArray(32) { 8 }, sealed, "aad/v1"))
        assertNull(PrivacySecretBox.open(dek, "not-base64!!", "aad/v1"))
    }
}

internal object PrivateData {
    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
}
