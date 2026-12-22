package com.wangzan101.mika.privacy

import com.google.crypto.tink.Aead
import com.google.crypto.tink.integration.android.AndroidKeystore

/**
 * 隐私专用 Android Keystore 别名(只放两个,不登记进全局 KeyCipher/备份别名表):
 * - [ALIAS_LOCK]:给 `datastore-tink` 的 AeadSerializer 加密锁状态文件;
 * - [ALIAS_DEK]:给 DEK 的第二层(设备绑定)信封。
 * Tink 的 AndroidKeystore 调用并发有限,这里全部 `@Synchronized`,并在 IO 线程调用。
 * Keystore 失效/缺失时抛 [PrivacyKeyUnavailableException],由上层 fail-closed(只允许用户主动重置)。
 */
object PrivacyKeystore {
    const val ALIAS_LOCK = "mika-privacy-lock"
    const val ALIAS_DEK = "mika-privacy-dek"

    @Synchronized
    fun ensureKey(alias: String): Aead = try {
        AndroidKeystore.getAead(alias)
    } catch (e: Exception) {
        try {
            AndroidKeystore.generateNewAes256GcmKey(alias)
            AndroidKeystore.getAead(alias)
        } catch (e2: Exception) {
            throw PrivacyKeyUnavailableException(e2)
        }
    }

    /** 重置(只在用户主动确认后):销毁 DEK 包裹密钥与锁文件密钥(crypto-shredding 的核心一步)。 */
    @Synchronized
    fun deleteKeys() {
        runCatching { AndroidKeystore.deleteKey(ALIAS_DEK) }
        runCatching { AndroidKeystore.deleteKey(ALIAS_LOCK) }
    }
}
