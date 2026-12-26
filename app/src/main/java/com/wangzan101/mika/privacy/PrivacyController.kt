package com.wangzan101.mika.privacy

import android.content.Context
import com.google.crypto.tink.Aead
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
    val reason: String? = null,
)

sealed interface PrivacyAuthResult {
    data class Unlocked(val dek: ByteArray) : PrivacyAuthResult
    data class WrongPassword(val remainingMs: Long, val attemptsLeft: Int) : PrivacyAuthResult
    data class LockedOut(val remainingMs: Long) : PrivacyAuthResult
    data object NeedsSetup : PrivacyAuthResult
    data class Unavailable(val reason: String) : PrivacyAuthResult
    data object PasswordTooShort : PrivacyAuthResult
    data object AlreadyConfigured : PrivacyAuthResult
}

/**
 * 设密/解锁/改密/重置的唯一入口。所有 KDF 在 IO 线程上跑([Mutex] 串行化并发提交);
 * 失败先落盘(attempts+1 与冷却)再跑 KDF;成功后清零计数。口令由调用方在用完后清空。
 *
 * 密钥生成只发生在首次 [setup](锁状态文件还不存在、别名也缺失)或用户显式 [reset] 之后:
 * - [setup] 走 [openStoreForSetup]/[dekAeadForSetup],已设密时先返回 [PrivacyAuthResult.AlreadyConfigured],
 *   不会走到密钥生成;
 * - [unlock]/[changePassword]/[status]/[readState] 只走 [openStore]/[dekAead](即 [PrivacyKeystore.existing]):
 *   别名缺失或取 Aead 失败一律 fail-closed 返回 [PrivacyAuthResult.Unavailable]("key_unavailable"),
 *   不生成、不覆盖、不计为密码错误,与 [PrivacyAuthResult.WrongPassword] 严格区分。
 */
class PrivacyController internal constructor(
    private val openStore: () -> PrivacyLockStateStore,
    private val openStoreForSetup: () -> PrivacyLockStateStore,
    private val dekAead: () -> Aead,
    private val dekAeadForSetup: () -> Aead,
    private val hasLockState: () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
    private val iterations: Int = PrivacyKdf.ITERATIONS,
) {
    /** 生产入口:Keystore / DataStore 用默认实现;测试可用 internal 构造注入内存替身。 */
    constructor(
        context: Context,
        clock: () -> Long = System::currentTimeMillis,
        /** 生产固定 [PrivacyKdf.ITERATIONS];测试可注入低迭代(仅在首次设密写入,解锁读状态里的值)。 */
        iterations: Int = PrivacyKdf.ITERATIONS,
        openStore: () -> PrivacyLockStore = { PrivacyLockStore.get(context.applicationContext ?: context) },
        dekAead: () -> Aead = { PrivacyKeystore.existing(PrivacyKeystore.ALIAS_DEK) },
    ) : this(
        openStore = openStore,
        openStoreForSetup = { PrivacyLockStore.getForSetup(context.applicationContext ?: context) },
        dekAead = dekAead,
        dekAeadForSetup = { PrivacyKeystore.createForSetup(PrivacyKeystore.ALIAS_DEK) },
        hasLockState = { PrivacyLockStore.hasLockState(context.applicationContext ?: context) },
        clock = clock,
        iterations = iterations,
    )

    private val mutex = Mutex()

    /** 锁状态文件是否已存在;检查本身出错时按「存在」处理,继续走只取已有密钥的 fail-closed 路径。 */
    private fun lockStateExists(): Boolean = runCatching { hasLockState() }.onFailure { privacyFailure("state_probe", it) }.getOrDefault(true)

    private fun unavailable(operation: String, error: Exception, fallback: String): PrivacyAuthResult.Unavailable {
        privacyFailure(operation, error)
        return PrivacyAuthResult.Unavailable(failureReason(error, fallback))
    }

    private fun activate(generation: Long, dek: ByteArray): PrivacyAuthResult {
        if (PrivacySession.activateIfCurrent(generation, dek)) return PrivacyAuthResult.Unlocked(dek)
        PrivacyKdf.wipe(dek)
        return PrivacyAuthResult.Unavailable("session_locked")
    }

    suspend fun status(): PrivacyStatus = mutex.withLock {
        if (!lockStateExists()) {
            // 从未设密:不读 Keystore、不生成密钥,让界面进「首次设密」。
            return PrivacyStatus(
                initialized = false, active = PrivacySession.active, failedAttempts = 0, remainingMs = 0L,
                unavailable = false, corrupt = false,
            )
        }
        val state = try {
            openStore().read()
        } catch (e: Exception) {
            val reason = unavailable("status_read", e, "state_read_failed").reason
            return PrivacyStatus(
                initialized = false, active = PrivacySession.active, failedAttempts = 0, remainingMs = 0L,
                unavailable = true, corrupt = reason == "data_corrupt", reason = reason,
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

    suspend fun setup(password: CharArray, generation: Long = PrivacySession.generation): PrivacyAuthResult = mutex.withLock {
        if (password.size < MIN_PASSWORD_LENGTH) return PrivacyAuthResult.PasswordTooShort
        // 首次 setup(锁状态文件不存在且别名缺失)才允许补齐/生成锁密钥;文件已存在只取已有密钥。
        val store = try {
            openStoreForSetup()
        } catch (e: Exception) {
            return unavailable("setup_store", e, "key_unavailable")
        }
        val current = try {
            store.read()
        } catch (e: Exception) {
            return unavailable("setup_read", e, "data_corrupt")
        }
        // 已设密:在生成任何 DEK 之前退出(重复 setup 绝不生成/覆盖)。
        if (current.initialized) return PrivacyAuthResult.AlreadyConfigured
        val now = clock()
        val created = try {
            PrivacyEnvelope.create(password, iterations, dekAeadForSetup(), now)
        } catch (e: Exception) {
            return unavailable("setup_envelope", e, "key_unavailable")
        }
        val (state, dek) = created
        try {
            store.update { old -> state.copy(modelBindingJson = old.modelBindingJson) }
        } catch (e: Exception) {
            PrivacyKdf.wipe(dek)
            return unavailable("setup_write", e, "state_unwritable")
        }
        activate(generation, dek)
    }

    suspend fun unlock(password: CharArray, generation: Long = PrivacySession.generation): PrivacyAuthResult = mutex.withLock {
        if (!lockStateExists()) return PrivacyAuthResult.NeedsSetup
        // 已有数据:只用已经存在的锁密钥,缺失或取不出就 fail-closed,绝不生成/覆盖。
        val store = try {
            openStore()
        } catch (e: Exception) {
            return unavailable("unlock_store", e, "key_unavailable")
        }
        val state = try {
            store.read()
        } catch (e: Exception) {
            return unavailable("unlock_read", e, "data_corrupt")
        }
        if (!state.initialized) return PrivacyAuthResult.NeedsSetup
        val now = clock()
        val remaining = PrivacyLockout.remainingMs(state, now)
        if (remaining > 0L) return PrivacyAuthResult.LockedOut(remaining)

        // 先确认设备层密钥可用(只取已有密钥,绝不生成/覆盖):拿不到就是「密钥不可用」fail-closed,
        // 不记为一次密码错误、不推进冷却,与下面的密码错误路径严格分开。
        val aead = try {
            dekAead()
        } catch (e: Exception) {
            return unavailable("unlock_key", e, "key_unavailable")
        }

        // 先落盘本次失败(次数+阈值冷却),再跑 KDF:进程被杀/强停也吃不掉这次失败。
        val failed = PrivacyLockout.nextAfterFailure(state, now)
        try {
            store.update { current ->
                if (current.initialized) current.copy(
                    failedAttempts = failed.failedAttempts,
                    lockedUntilMs = failed.lockedUntilMs,
                    lastFailedAtMs = failed.lastFailedAtMs,
                ) else current
            }
        } catch (e: Exception) {
            return unavailable("attempt_write", e, "state_unwritable")
        }
        val dek = try {
            PrivacyEnvelope.unlock(password, state, aead)
        } catch (e: WrongPasswordException) {
            privacyFailure("wrong_password", e)
            return PrivacyAuthResult.WrongPassword(
                PrivacyLockout.remainingMs(failed, now),
                (PrivacyLockout.FIRST_COOLDOWN - failed.failedAttempts).coerceAtLeast(0),
            )
        } catch (e: Exception) {
            // Device decryption failed after verification. Undo only our provisional attempt.
            val result = unavailable("unlock_envelope", e, "key_unavailable")
            try {
                store.update { current ->
                    if (current == failed) state else current
                }
            } catch (write: Exception) {
                return unavailable("attempt_restore", write, "state_unwritable")
            }
            return result
        }
        try {
            store.update { PrivacyLockout.cleared(it) }
        } catch (e: Exception) {
            PrivacyKdf.wipe(dek)
            return unavailable("attempt_clear", e, "state_unwritable")
        }
        activate(generation, dek)
    }

    /** 改密:旧密码验证通过后重新包 DEK(数据库不用重加密);失败不改状态,只取已有密钥、绝不生成。 */
    suspend fun changePassword(oldPassword: CharArray, newPassword: CharArray): Boolean = mutex.withLock {
        if (newPassword.size < MIN_PASSWORD_LENGTH) return false
        if (!lockStateExists()) return false
        val store = try {
            openStore()
        } catch (e: Exception) {
            privacyFailure("change_password", e)
            return false
        }
        val state = try {
            store.read()
        } catch (e: Exception) {
            privacyFailure("change_password", e)
            return false
        }
        if (!state.initialized) return false
        val now = clock()
        if (!PrivacyLockout.canAttempt(state, now)) return false
        val updated = try {
            PrivacyEnvelope.changePassword(oldPassword, newPassword, state, dekAead(), now)
        } catch (e: Exception) {
            privacyFailure("change_password", e)
            return false
        }
        runCatching { store.update { updated } }.onFailure { privacyFailure("change_write", it) }.isSuccess
    }

    /** 立即上锁:清 DEK、置 Session 非激活;不删数据、不弹通知。 */
    fun lock() {
        PrivacySession.deactivate()
    }

    /** 用户主动重置(先确认):销毁密钥再删隐私目录;之后只能经首次 setup 重新生成密钥。 */
    suspend fun reset(context: Context) = mutex.withLock {
        PrivacySession.deactivate()
        PrivacyLockStore.reset(context)
    }

    suspend fun readState(): PrivacyLockState? {
        if (!lockStateExists()) return null
        return try {
            openStore().read()
        } catch (e: Exception) {
            privacyFailure("state_read", e)
            throw PrivacyStateReadException(e)
        }
    }

    /** 保存/清空隐私模型绑定(由 [PrivacyModelStore] 加密 Key 后调用);只取已有密钥,绝不生成。 */
    suspend fun updateModelBindingJson(json: String?): Boolean {
        if (!lockStateExists()) return false
        return try {
            openStore().update { it.copy(modelBindingJson = json) }
            true
        } catch (e: Exception) {
            privacyFailure("binding_write", e)
            false
        }
    }

    companion object {
        const val MIN_PASSWORD_LENGTH = 8
    }
}
