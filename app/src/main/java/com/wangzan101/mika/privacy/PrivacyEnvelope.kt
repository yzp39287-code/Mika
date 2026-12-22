package com.wangzan101.mika.privacy

import com.google.crypto.tink.Aead
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** 密码不正确(冷却由上层处理;这里不区分“没设密”)。 */
class WrongPasswordException : Exception("wrong password")

/** 设备层密钥不可用/数据损坏:fail-closed,不重建、不降级明文。 */
class PrivacyKeyUnavailableException(cause: Throwable? = null) : Exception("privacy key unavailable", cause)

/**
 * 信封加密:
 * 密码 → PBKDF2 → pwKey → AES-256-GCM 包住随机 DEK;整个「nonce+cipher」再交给 Tink AndroidKeystore 的 Aead 包一层。
 * 任一层解不开都 [PrivacyKeyUnavailableException];verifier 不对是 [WrongPasswordException]。
 * 生产迭代在 [PrivacyLockState.iterations] 里存;单测注入低迭代。
 */
object PrivacyEnvelope {
    const val AAD_DEK = "mika/privacy/dek/v1"
    const val KEY_BYTES = 32
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private val AAD = AAD_DEK.toByteArray(Charsets.UTF_8)

    /** 首次设密:返回新的锁状态(未落盘字段)和明文 DEK。调用方负责在锁定时清零 DEK。 */
    fun create(
        password: CharArray,
        iterations: Int,
        dekAead: Aead,
        nowMs: Long,
        random: SecureRandom = SecureRandom(),
    ): Pair<PrivacyLockState, ByteArray> {
        val salt = PrivacyKdf.newSalt(random)
        val pwKey = PrivacyKdf.derive(password, salt, iterations)
        try {
            val verifier = PrivacyKdf.verifier(pwKey)
            val dek = ByteArray(KEY_BYTES).also(random::nextBytes)
            val wrappedPw = wrapWithPwKey(pwKey, dek, random)
            val wrappedDevice = try {
                dekAead.encrypt(wrappedPw, AAD)
            } catch (e: GeneralSecurityException) {
                throw PrivacyKeyUnavailableException(e)
            } catch (e: RuntimeException) {
                throw PrivacyKeyUnavailableException(e)
            }
            val state = PrivacyLockState(
                saltB64 = b64(salt),
                iterations = iterations,
                verifierB64 = b64(verifier),
                wrappedDeviceB64 = b64(wrappedDevice),
                createdAtMs = nowMs,
                dataGeneration = 1,
            )
            return state to dek
        } finally {
            PrivacyKdf.wipe(pwKey)
        }
    }

    /**
     * 校验口令并解出 DEK。口令不对抛 [WrongPasswordException];设备层不可用/密文损坏抛 [PrivacyKeyUnavailableException]。
     * 不改状态里的失败计数(由 [PrivacyController] 先落盘再调用)。
     */
    fun unlock(password: CharArray, state: PrivacyLockState, dekAead: Aead): ByteArray {
        val salt = try {
            unb64(state.saltB64)
        } catch (e: Exception) {
            throw PrivacyKeyUnavailableException(e)
        }
        val pwKey = try {
            PrivacyKdf.derive(password, salt, state.iterations.coerceAtLeast(1))
        } catch (e: Exception) {
            throw PrivacyKeyUnavailableException(e)
        }
        try {
            val expected = try {
                unb64(state.verifierB64)
            } catch (e: Exception) {
                throw PrivacyKeyUnavailableException(e)
            }
            if (!PrivacyKdf.constantTimeEquals(PrivacyKdf.verifier(pwKey), expected)) throw WrongPasswordException()
            val wrappedDevice = try {
                unb64(state.wrappedDeviceB64)
            } catch (e: Exception) {
                throw PrivacyKeyUnavailableException(e)
            }
            val wrappedPw = try {
                dekAead.decrypt(wrappedDevice, AAD)
            } catch (e: GeneralSecurityException) {
                throw PrivacyKeyUnavailableException(e)
            } catch (e: RuntimeException) {
                throw PrivacyKeyUnavailableException(e)
            }
            return unwrapWithPwKey(pwKey, wrappedPw)
        } finally {
            PrivacyKdf.wipe(pwKey)
        }
    }

    /** 改密:验证旧口令解出 DEK,用新口令重包(pwKey 层与设备层都重包),不重加密数据库。 */
    fun changePassword(
        oldPassword: CharArray,
        newPassword: CharArray,
        state: PrivacyLockState,
        dekAead: Aead,
        nowMs: Long,
        random: SecureRandom = SecureRandom(),
    ): PrivacyLockState {
        val dek = unlock(oldPassword, state, dekAead)
        try {
            val salt = PrivacyKdf.newSalt(random)
            val pwKey = PrivacyKdf.derive(newPassword, salt, state.iterations.coerceAtLeast(1))
            try {
                val verifier = PrivacyKdf.verifier(pwKey)
                val wrappedPw = wrapWithPwKey(pwKey, dek, random)
                val wrappedDevice = try {
                    dekAead.encrypt(wrappedPw, AAD)
                } catch (e: GeneralSecurityException) {
                    throw PrivacyKeyUnavailableException(e)
                }
                return state.copy(
                    saltB64 = b64(salt),
                    verifierB64 = b64(verifier),
                    wrappedDeviceB64 = b64(wrappedDevice),
                    createdAtMs = state.createdAtMs,
                    failedAttempts = 0,
                    lockedUntilMs = 0L,
                    lastFailedAtMs = -1L,
                )
            } finally {
                PrivacyKdf.wipe(pwKey)
            }
        } finally {
            PrivacyKdf.wipe(dek)
        }
    }

    private fun wrapWithPwKey(pwKey: ByteArray, dek: ByteArray, random: SecureRandom): ByteArray {
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(pwKey, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(AAD)
        return nonce + cipher.doFinal(dek)
    }

    private fun unwrapWithPwKey(pwKey: ByteArray, wrapped: ByteArray): ByteArray {
        if (wrapped.size <= NONCE_BYTES) throw PrivacyKeyUnavailableException()
        val nonce = wrapped.copyOfRange(0, NONCE_BYTES)
        val cipherText = wrapped.copyOfRange(NONCE_BYTES, wrapped.size)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(pwKey, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            cipher.updateAAD(AAD)
            return cipher.doFinal(cipherText)
        } catch (e: GeneralSecurityException) {
            throw PrivacyKeyUnavailableException(e)
        }
    }

    fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    fun unb64(text: String): ByteArray = Base64.getDecoder().decode(text)
}
