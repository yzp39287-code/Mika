package com.wangzan101.mika.privacy

import com.google.crypto.tink.Aead
import com.google.crypto.tink.integration.android.AndroidKeystore

/**
 * 隐私专用 Android Keystore 别名(只放两个,不登记进全局 KeyCipher/备份别名表):
 * - [ALIAS_LOCK]:给 `datastore-tink` 的 AeadSerializer 加密锁状态文件;
 * - [ALIAS_DEK]:给 DEK 的第二层(设备绑定)信封。
 *
 * 密钥生成的唯一入口是 [createForSetup],只允许首次 `setup` 或用户显式 `reset` 之后调用:
 * 别名不存在才生成一次;已存在只按 [existing] 取用,绝不覆盖。
 * `unlock` / 改密 / 读状态等已有数据的路径只允许走 [existing]:别名缺失或取 Aead 失败一律抛
 * [PrivacyKeyUnavailableException],绝不自动重建或覆盖已有别名;上层映射为「隐私密钥不可用」,
 * 与密码错误严格区分,只允许用户主动重置。
 * Tink 的 AndroidKeystore 调用并发有限,这里全部 `@Synchronized`,并在 IO 线程调用。
 */
object PrivacyKeystore {
    const val ALIAS_LOCK = "mika-privacy-lock"
    const val ALIAS_DEK = "mika-privacy-dek"

    /** 底层 Keystore 操作;生产走 Tink AndroidKeystore,纯 JVM 单测用替身核对不生成、不覆盖。 */
    internal interface Backend {
        /** 别名此刻是否存在(AndroidKeyStore 里按别名查);KeyStore 本身读不出来时可以抛错。 */
        fun hasKey(alias: String): Boolean

        /** 取已有密钥的 Aead;别名不存在、被吊销或参数不对会抛异常。 */
        fun getAead(alias: String): Aead

        /** 生成新密钥;调用方已确认别名不存在,绝不应用于覆盖已有别名。 */
        fun generate(alias: String)

        fun delete(alias: String)
    }

    private val androidBackend = object : Backend {
        override fun hasKey(alias: String): Boolean {
            val keys = java.security.KeyStore.getInstance("AndroidKeyStore")
            keys.load(null)
            return keys.containsAlias(alias)
        }

        override fun getAead(alias: String): Aead = AndroidKeystore.getAead(alias)

        override fun generate(alias: String) = AndroidKeystore.generateNewAes256GcmKey(alias)

        override fun delete(alias: String) = AndroidKeystore.deleteKey(alias)
    }

    @Volatile
    private var backend: Backend = androidBackend

    /** 纯 JVM 单测替换底层实现;传 null 恢复生产实现。 */
    internal fun useBackendForTest(testBackend: Backend?) {
        backend = testBackend ?: androidBackend
    }

    /** 别名是否存在(只读,不创建任何东西;查询失败按不存在报告)。 */
    @Synchronized
    fun hasKey(alias: String): Boolean = runCatching { backend.hasKey(alias) }.onFailure { privacyFailure("key_probe", it) }.getOrDefault(false)

    /**
     * 取一把**已经存在**的密钥。别名缺失、查询失败或取 Aead 失败一律 fail-closed 抛
     * [PrivacyKeyUnavailableException],绝不生成、绝不覆盖、绝不删除。
     * `unlock` / 改密 / 读状态只走这里。
     */
    @Synchronized
    fun existing(alias: String): Aead {
        if (!hasKeyOrThrow(alias)) throw PrivacyKeyUnavailableException()
        return try {
            backend.getAead(alias)
        } catch (e: Exception) {
            throw PrivacyKeyUnavailableException(e)
        }
    }

    /**
     * 仅供首次 `setup`(或用户显式 `reset` 之后)补齐缺失的密钥:别名不存在才生成一次并取 Aead;
     * 已存在时只按 [existing] 取用,绝不覆盖;无法确认是否存在、生成或取用失败都 fail-closed。
     */
    @Synchronized
    fun createForSetup(alias: String): Aead {
        if (hasKeyOrThrow(alias)) return existing(alias)
        return try {
            backend.generate(alias)
            backend.getAead(alias)
        } catch (e: Exception) {
            throw PrivacyKeyUnavailableException(e)
        }
    }

    /** 重置(只在用户主动确认后):销毁 DEK 包裹密钥与锁文件密钥(crypto-shredding 的核心一步)。 */
    @Synchronized
    fun deleteKeys() {
        val dek = runCatching { backend.delete(ALIAS_DEK) }.onFailure { privacyFailure("delete_dek", it) }
        val lock = runCatching { backend.delete(ALIAS_LOCK) }.onFailure { privacyFailure("delete_lock", it) }
        dek.getOrThrow()
        lock.getOrThrow()
    }

    /** 策略路径用:查询失败按「不可用」fail-closed,绝不能当成「别名不存在」去生成/覆盖。 */
    private fun hasKeyOrThrow(alias: String): Boolean = try {
        backend.hasKey(alias)
    } catch (e: Exception) {
        throw PrivacyKeyUnavailableException(e)
    }
}
