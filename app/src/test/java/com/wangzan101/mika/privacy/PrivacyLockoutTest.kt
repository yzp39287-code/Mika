package com.wangzan101.mika.privacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 连错冷却:5→30s、6→2m、7→10m、8→30m、9+→60m;杀进程不丢(状态由调用方落盘);墙钟回拨不缩短。 */
class PrivacyLockoutTest {
    private val base = 1_700_000_000_000L

    @Test fun backoffTableMatchesDesign() {
        assertEquals(0L, PrivacyLockout.backoffMs(1))
        assertEquals(0L, PrivacyLockout.backoffMs(4))
        assertEquals(30_000L, PrivacyLockout.backoffMs(5))
        assertEquals(120_000L, PrivacyLockout.backoffMs(6))
        assertEquals(600_000L, PrivacyLockout.backoffMs(7))
        assertEquals(1_800_000L, PrivacyLockout.backoffMs(8))
        assertEquals(3_600_000L, PrivacyLockout.backoffMs(9))
        assertEquals(3_600_000L, PrivacyLockout.backoffMs(50))
    }

    @Test fun failuresOneToFourHaveNoCooldownButAccumulate() {
        var state = PrivacyLockState(lastFailedAtMs = -1L)
        for (i in 1..4) {
            state = PrivacyLockout.nextAfterFailure(state, base + i)
            assertEquals(i, state.failedAttempts)
            assertEquals(0L, state.lockedUntilMs)
            assertEquals(0L, PrivacyLockout.remainingMs(state, base + i))
            assertTrue(PrivacyLockout.canAttempt(state, base + i))
        }
        // 第 5 次:30 秒冷却,期间不能尝试
        state = PrivacyLockout.nextAfterFailure(state, base + 5)
        assertEquals(5, state.failedAttempts)
        assertEquals(base + 5 + 30_000L, state.lockedUntilMs)
        assertEquals(30_000L, PrivacyLockout.remainingMs(state, base + 5))
        assertFalse(PrivacyLockout.canAttempt(state, base + 5 + 29_999L))
        assertTrue(PrivacyLockout.canAttempt(state, base + 5 + 30_000L))
        // 第 6..9 次冷却依次延长,9 次以后封顶 60 分钟
        state = PrivacyLockout.nextAfterFailure(state, base + 100_000L)
        assertEquals(120_000L, state.lockedUntilMs - (base + 100_000L))
        state = PrivacyLockout.nextAfterFailure(state, base + 300_000L)
        assertEquals(600_000L, state.lockedUntilMs - (base + 300_000L))
        state = PrivacyLockout.nextAfterFailure(state, base + 1_000_000L)
        assertEquals(1_800_000L, state.lockedUntilMs - (base + 1_000_000L))
        state = PrivacyLockout.nextAfterFailure(state, base + 2_000_000L)
        assertEquals(3_600_000L, state.lockedUntilMs - (base + 2_000_000L))
        state = PrivacyLockout.nextAfterFailure(state, base + 3_000_000L)
        assertEquals(3_600_000L, state.lockedUntilMs - (base + 3_000_000L))
    }

    @Test fun successClearsCounterAndCooldown() {
        var state = PrivacyLockState(failedAttempts = 6, lockedUntilMs = base + 120_000L, lastFailedAtMs = base)
        assertEquals(120_000L, PrivacyLockout.remainingMs(state, base))
        state = PrivacyLockout.cleared(state)
        assertEquals(0, state.failedAttempts)
        assertEquals(0L, state.lockedUntilMs)
        assertEquals(-1L, state.lastFailedAtMs)
        assertEquals(0L, PrivacyLockout.remainingMs(state, base))
    }

    @Test fun wallClockRollbackDoesNotShortenCooldown() {
        val failedAt = base + 10_000_000L
        val state = PrivacyLockState(failedAttempts = 9, lastFailedAtMs = failedAt, lockedUntilMs = failedAt + 3_600_000L)
        // 正常流逝 10 分钟:还剩 50 分钟
        assertEquals(50 * 60_000L, PrivacyLockout.remainingMs(state, failedAt + 600_000L))
        // 墙钟被回拨 2 小时(远超 5 分钟容差):按上次失败时刻算,至少仍要等完整冷却,不能变短
        assertEquals(3_600_000L, PrivacyLockout.remainingMs(state, failedAt - 7_200_000L))
        assertFalse(PrivacyLockout.canAttempt(state, failedAt - 7_200_000L))
        // 小幅回拨(<5 分钟容差)仍按当前时间算:回拨 1 分钟后剩 51 分钟
        assertEquals(51 * 60_000L, PrivacyLockout.remainingMs(state, failedAt + 540_000L))
        // 新的失败不会把最后失败时刻记到更早
        val next = PrivacyLockout.nextAfterFailure(state, failedAt - 7_200_000L)
        assertEquals(failedAt, next.lastFailedAtMs)
        assertEquals(failedAt + 3_600_000L, next.lockedUntilMs)
    }

    @Test fun remainingNeverNegative() {
        val state = PrivacyLockState(failedAttempts = 5, lastFailedAtMs = base, lockedUntilMs = base + 30_000L)
        assertEquals(0L, PrivacyLockout.remainingMs(state, base + 60_000L))
        assertTrue(PrivacyLockout.canAttempt(state, base + 60_000L))
    }
}
