package com.wangzan101.mika.privacy

import android.content.Context
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 隐私锁的对外状态(不含任何内容/密码)。 */
data class PrivacyStatus(
    val initialized: Boolean,
    val active: Boolean,
    val failedAttempts: Int,
    val remainingMs: Long,
    /** 锁状态/设备密钥读不出来:fail-closed,只能用户主动重置。 */
    val unavailable: Boolean,
    val corrupt: Boolean,
)

sealed interface PrivacyAuthResult {
    data class Unlocked(val dek: ByteArray) : PrivacyAuthResult
    data class WrongPassword(val remainingMs: Long) : PrivacyAuthResult
    data class LockedOut(val remainingMs: Long) : PrivacyAuthResult
    data object NeedsSetup : PrivacyAuthResult
    data class Unavailable(val reason: String) : PrivacyAuthResult
    data object PasswordTooShort : PrivacyAuthResult
    data object AlreadyConfigured : PrivacyAuthResult
}

/**
 * 设密/解锁/改密/重置的唯一入口。所有 KDF 在 IO 线程上跑([Mutex] 串行化并发提交);
 * 失败先落盘(attempts+1 与冷却)再跑 KDF;成功后清零计数。口令由调用方在用完后清空。
 */
class PrivacyController(
    context: Context,
    private val clock: () -> Long = System::currentTimeMillis,
    /** 生产固定 [PrivacyKdf.ITERATIONS];测试可注入低迭代(仅在首次设密写入,解锁读状态里的值)。 */
    private val iterations: Int = PrivacyKdf.ITERATIONS,
    private val openStore: () -> PrivacyLockStore = { PrivacyLockStore.get(context.applicationContext ?: context) },
    private val dekAead: () -> com.google.crypto.tink.Aead = { PrivacyKeystore.ensureKey(PrivacyKeystore.ALIAS_DEK) },
) {
    private val mutex = Mutex()

    suspend fun status(): PrivacyStatus {
        val state = try {
            openStore().read()
        } catch (e: Exception) {
            val corrupt = e is androidx.datastore.core.CorruptionException || e.cause is androidx.datastore.core.CorruptionException
            return PrivacyStatus(
                initialized = false, active = PrivacySession.active, failedAttempts = 0, remainingMs = 0L,
                unavailable = true, corrupt = corrupt,
            )
        }
        val remaining = PrivacyLockout.remainingMs(state, clock())
        return PrivacyStatus(
            initialized = state.initialized,
            active = PrivacySession.active,
            failedAttempts = state.failedAttempts,
            remainingMs = remaining,
            unavailable = false,
            corrupt = false,
        )
    }

    suspend fun setup(password: CharArray): PrivacyAuthResult = mutex.withLock {
        if (password.size < MIN_PASSWORD_LENGTH) return PrivacyAuthResult.PasswordTooShort
        val store = try {
            openStore()
        } catch (e: Exception) {
            return PrivacyAuthResult.Unavailable("key_unavailable")
        }
        val current = try {
            store.read()
        } catch (e: Exception) {
            return PrivacyAuthResult.Unavailable("data_corrupt")
        }
        if (current.initialized) return PrivacyAuthResult.AlreadyConfigured
        val now = clock()
        val created = try {
            PrivacyEnvelope.create(password, iterations, dekAead(), now)
        } catch (e: Exception) {
            return PrivacyAuthResult.Unavailable("key_unavailable")
        }
        val (state, dek) = created
        try {
            store.update { old -> state.copy(modelBindingJson = old.modelBindingJson) }
        } catch (e: Exception) {
            PrivacyKdf.wipe(dek)
            return PrivacyAuthResult.Unavailable("state_unwritable")
        }
        PrivacySession.activate(dek)
        PrivacyAuthResult.Unlocked(dek)
    }

    suspend fun unlock(password: CharArray): PrivacyAuthResult = mutex.withLock {
        val store = try {
            openStore()
        } catch (e: Exception) {
            return PrivacyAuthResult.Unavailable("key_unavailable")
        }
        val state = try {
            store.read()
        } catch (e: Exception) {
            return PrivacyAuthResult.Unavailable("data_corrupt")
        }
        if (!state.initialized) return PrivacyAuthResult.NeedsSetup
        val now = clock()
        val remaining = PrivacyLockout.remainingMs(state, now)
        if (remaining > 0L) return PrivacyAuthResult.LockedOut(remaining)

        // 先落盘本次失败(次数+阈值冷却),再跑 KDF:进程被杀/强停也吃不掉这次失败。
        val failed = PrivacyLockout.nextAfterFailure(state, now)
        runCatching {
            store.update { current ->
                if (current.initialized) current.copy(
                    failedAttempts = failed.failedAttempts,
                    lockedUntilMs = failed.lockedUntilMs,
                    lastFailedAtMs = failed.lastFailedAtMs,
                ) else current
            }
        }
        val aead = try {
            dekAead()
        } catch (e: Exception) {
            return PrivacyAuthResult.Unavailable("key_unavailable")
        }
        val dek = try {
            PrivacyEnvelope.unlock(password, state, aead)
        } catch (e: WrongPasswordException) {
            return PrivacyAuthResult.WrongPassword(PrivacyLockout.remainingMs(failed, now))
        } catch (e: Exception) {
            return PrivacyAuthResult.Unavailable("key_unavailable")
        }
        runCatching { store.update { PrivacyLockout.cleared(it) } }
        PrivacySession.activate(dek)
        PrivacyAuthResult.Unlocked(dek)
    }

    /** 改密:旧密码验证通过后重新包 DEK(数据库不用重加密);失败不改状态。 */
    suspend fun changePassword(oldPassword: CharArray, newPassword: CharArray): Boolean = mutex.withLock {
        if (newPassword.size < MIN_PASSWORD_LENGTH) return false
        val store = try {
            openStore()
        } catch (e: Exception) {
            return false
        }
        val state = try {
            store.read()
        } catch (e: Exception) {
            return false
        }
        if (!state.initialized) return false
        val now = clock()
        if (!PrivacyLockout.canAttempt(state, now)) return false
        val updated = try {
            PrivacyEnvelope.changePassword(oldPassword, newPassword, state, dekAead(), now)
        } catch (e: Exception) {
            return false
        }
        runCatching { store.update { updated } }.isSuccess
    }

    /** 立即上锁:清 DEK、置 Session 非激活;不删数据、不弹通知。 */
    fun lock() {
        PrivacySession.deactivate()
    }

    /** 用户主动重置(先确认):销毁密钥再删隐私目录。 */
    suspend fun reset(context: Context) = mutex.withLock {
        PrivacySession.deactivate()
        PrivacyLockStore.reset(context)
    }

    suspend fun readState(): PrivacyLockState? = try {
        openStore().read()
    } catch (e: Exception) {
        null
    }

    /** 保存/清空隐私模型绑定(由 [PrivacyModelStore] 加密 Key 后调用)。 */
    suspend fun updateModelBindingJson(json: String?): Boolean = try {
        openStore().update { it.copy(modelBindingJson = json) }
        true
    } catch (e: Exception) {
        false
    }

    companion object {
        const val MIN_PASSWORD_LENGTH = 8
    }
}
