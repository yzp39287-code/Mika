package com.wangzan101.mika.privacy

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 隐私对话的密码派生:PBKDF2-HMAC-SHA256,每安装 32 字节随机盐。
 * 生产默认 600,000 次(OWASP 2023 量级);单测必须注入低迭代数,不把生产迭代写死进测试。
 * 口令 / pwKey / DEK 都是可清零的 ByteArray/CharArray,用完由调用方 [wipe]。
 */
object PrivacyKdf {
    const val SALT_BYTES = 32
    const val KEY_BYTES = 32
    const val ITERATIONS = 600_000
    private const val ALGORITHM = "PBKDF2WithHmacSHA256"
    private val VERIFY_LABEL = "mika/privacy/verify/v1".toByteArray(Charsets.UTF_8)

    fun newSalt(random: SecureRandom = SecureRandom()): ByteArray = ByteArray(SALT_BYTES).also(random::nextBytes)

    /** 派生 32 字节 pwKey;password 由调用方在用完后清空。 */
    fun derive(password: CharArray, salt: ByteArray, iterations: Int = ITERATIONS): ByteArray {
        require(iterations >= 1) { "iterations must be positive" }
        require(password.isNotEmpty()) { "password must not be empty" }
        val spec = PBEKeySpec(password, salt, iterations, KEY_BYTES * 8)
        try {
            return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    /** 常量时间比较用的 verifier:HMAC-SHA256(pwKey, "mika/privacy/verify/v1")。 */
    fun verifier(pwKey: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(pwKey, "HmacSHA256"))
        return mac.doFinal(VERIFY_LABEL)
    }

    fun constantTimeEquals(a: ByteArray?, b: ByteArray?): Boolean =
        a != null && b != null && MessageDigest.isEqual(a, b)

    fun wipe(bytes: ByteArray?) {
        bytes?.fill(0)
    }

    fun wipe(chars: CharArray?) {
        chars?.fill('\u0000')
    }
}
