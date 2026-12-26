package com.wangzan101.mika.privacy

/**
 * 连错密码的冷却(纯状态机,便于 JVM 单测):
 * 1–4 次不急;5→30s、6→2m、7→10m、8→30m、9+→60m。先落盘本次失败再跑 KDF,杀进程吃不掉失败。
 * 墙钟回拨:当前时间比上次失败早 5 分钟以上时,按上次失败时刻算剩余,不缩短冷却。
 */
object PrivacyLockout {
    const val FIRST_COOLDOWN = 5
    const val ROLLBACK_TOLERANCE_MS = 5 * 60_000L
    private const val SECOND = 1_000L
    private const val MINUTE = 60 * SECOND

    fun backoffMs(failedAttempts: Int): Long = when {
        failedAttempts >= 9 -> 60 * MINUTE
        failedAttempts == 8 -> 30 * MINUTE
        failedAttempts == 7 -> 10 * MINUTE
        failedAttempts == 6 -> 2 * MINUTE
        failedAttempts == FIRST_COOLDOWN -> 30 * SECOND
        else -> 0L
    }

    /** 记一次失败:返回新的失败次数、最后失败时刻和冷却截止;**不早于上次失败时刻**([nowMs] 回拨不缩短)。 */
    fun nextAfterFailure(state: PrivacyLockState, nowMs: Long): PrivacyLockState {
        val failures = state.failedAttempts.coerceAtLeast(0) + 1
        val base = maxOf(nowMs, state.lastFailedAtMs)
        val backoff = backoffMs(failures)
        return state.copy(
            failedAttempts = failures,
            lastFailedAtMs = base,
            lockedUntilMs = if (backoff > 0) base + backoff else 0L,
        )
    }

    /** 距离下次可尝试还有多久;冷却中返回正数,可尝试返回 0。 */
    fun remainingMs(state: PrivacyLockState, nowMs: Long): Long {
        if (state.failedAttempts <= 0 || state.lockedUntilMs <= 0L) return 0L
        val effectiveNow = if (nowMs < state.lastFailedAtMs - ROLLBACK_TOLERANCE_MS) state.lastFailedAtMs else nowMs
        return (state.lockedUntilMs - effectiveNow).coerceAtLeast(0L)
    }

    fun canAttempt(state: PrivacyLockState, nowMs: Long): Boolean = remainingMs(state, nowMs) <= 0L

    fun cleared(state: PrivacyLockState): PrivacyLockState =
        state.copy(failedAttempts = 0, lockedUntilMs = 0L, lastFailedAtMs = -1L)
}
