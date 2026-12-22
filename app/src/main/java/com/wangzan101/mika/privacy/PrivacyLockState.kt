package com.wangzan101.mika.privacy

import kotlinx.serialization.Serializable

/**
 * 隐私锁状态(只放锁元数据,不存消息/标题/搜索索引;模型绑定里的 Key 另经 [PrivacySecretBox] 用 DEK 加密后才存)。
 * 整份状态由 `datastore-tink` 的 AeadSerializer 用 Tink/AndroidKeystore 加密并校验完整性;
 * 读不出来时 fail-closed(显示「隐私密钥不可用」,只由用户主动重置),绝不静默重建。
 */
@Serializable
data class PrivacyLockState(
    val schemaVersion: Int = 1,
    val kdf: String = "pbkdf2-hmac-sha256",
    val saltB64: String = "",
    val iterations: Int = PrivacyKdf.ITERATIONS,
    val verifierB64: String = "",
    /** Tink AndroidKeystore Aead 包裹后的「pwKey 加密 DEK」结果(nonce+cipher),base64。 */
    val wrappedDeviceB64: String = "",
    val createdAtMs: Long = 0L,
    /** 数据代次;重置时递增(当前 v1 直接用文件删除 + Keystore 删除)。 */
    val dataGeneration: Int = 1,
    val failedAttempts: Int = 0,
    val lockedUntilMs: Long = 0L,
    val lastFailedAtMs: Long = -1L,
    /** 隐私自己的模型绑定 JSON(含 DEK 加密后的 Key),不写全局 providers。 */
    val modelBindingJson: String? = null,
) {
    val initialized: Boolean get() = createdAtMs > 0L && saltB64.isNotBlank() && wrappedDeviceB64.isNotBlank()
}
