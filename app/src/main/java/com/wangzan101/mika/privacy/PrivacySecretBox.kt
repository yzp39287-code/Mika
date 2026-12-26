package com.wangzan101.mika.privacy

import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 隐私库内小秘密(如云端模型 API Key)的加解密:用当前会话 DEK 做 AES-256-GCM。
 * 结果只存隐私自己的加密状态(锁状态/DB),不写全局 provider 配置与日志。
 */
object PrivacySecretBox {
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128

    fun seal(dek: ByteArray, plain: ByteArray, aad: String, random: SecureRandom = SecureRandom()): String {
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(dek, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return PrivacyEnvelope.b64(nonce + cipher.doFinal(plain))
    }

    /** 解不开返回 null;调用方只显示“需要重新填写”,不把异常原文写日志。 */
    fun open(dek: ByteArray, sealed: String, aad: String): ByteArray? {
        return try {
            val raw = PrivacyEnvelope.unb64(sealed)
            require(raw.size > NONCE_BYTES)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(dek, "AES"),
                GCMParameterSpec(TAG_BITS, raw.copyOfRange(0, NONCE_BYTES)),
            )
            cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
            cipher.doFinal(raw.copyOfRange(NONCE_BYTES, raw.size))
        } catch (e: GeneralSecurityException) {
            privacyFailure("binding_decrypt", e)
            null
        } catch (e: IllegalArgumentException) {
            privacyFailure("binding_decrypt", e)
            null
        }
    }
}
