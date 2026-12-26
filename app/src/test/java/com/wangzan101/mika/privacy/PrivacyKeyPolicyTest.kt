package com.wangzan101.mika.privacy

import androidx.datastore.core.CorruptionException
import com.google.crypto.tink.Aead
import java.io.IOException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 隐私密钥策略(纯 JVM,不碰 Android Keystore / DataStore):
 * - 密钥生成只允许首次 setup(或显式 reset 之后)走 [PrivacyKeystore.createForSetup];
 * - unlock / 改密 / 读状态只走 [PrivacyKeystore.existing]:别名缺失、查不出来或取 Aead 失败一律
 *   fail-closed,绝不生成、覆盖或删除已有别名,且返回值与密码错误严格区分。
 */
class PrivacyKeyPolicyTest {
    private val backend = FakeBackend()

    @Before fun setUp() {
        PrivacySession.deactivate()
        PrivacyKeystore.useBackendForTest(backend)
    }

    @After fun tearDown() {
        PrivacyKeystore.useBackendForTest(null)
        PrivacySession.deactivate()
    }

    // ---------- PrivacyKeystore 策略 ----------

    @Test fun existingKeyMissingAliasFailsClosedWithoutGenerating() {
        for (alias in listOf(PrivacyKeystore.ALIAS_LOCK, PrivacyKeystore.ALIAS_DEK)) {
            assertThrows(PrivacyKeyUnavailableException::class.java) { PrivacyKeystore.existing(alias) }
            assertFalse(PrivacyKeystore.hasKey(alias))
        }
        assertTrue(backend.generated.isEmpty())
        assertTrue(backend.deleted.isEmpty())
        assertTrue(backend.getCalls.isEmpty())
    }

    @Test fun existingKeyReadFailureFailsClosedWithoutOverwrite() {
        backend.present += PrivacyKeystore.ALIAS_DEK
        backend.failGet += PrivacyKeystore.ALIAS_DEK
        assertThrows(PrivacyKeyUnavailableException::class.java) { PrivacyKeystore.existing(PrivacyKeystore.ALIAS_DEK) }
        assertTrue(backend.generated.isEmpty())
        assertTrue(backend.deleted.isEmpty())
        assertTrue(PrivacyKeystore.hasKey(PrivacyKeystore.ALIAS_DEK))
        assertEquals(listOf(PrivacyKeystore.ALIAS_DEK), backend.getCalls)
    }

    @Test fun existingKeyReturnsPresentKeyWithoutGenerating() {
        val aead = FakeAead()
        backend.present += PrivacyKeystore.ALIAS_DEK
        backend.aead = { aead }
        assertEquals(aead, PrivacyKeystore.existing(PrivacyKeystore.ALIAS_DEK))
        assertTrue(backend.generated.isEmpty())
    }

    @Test fun hasKeyQueryFailureIsUnavailableNotMissing() {
        // 查不出来时不能当成「别名不存在」去生成/覆盖
        backend.hasKeyFails = true
        assertThrows(PrivacyKeyUnavailableException::class.java) { PrivacyKeystore.existing(PrivacyKeystore.ALIAS_DEK) }
        assertThrows(PrivacyKeyUnavailableException::class.java) { PrivacyKeystore.createForSetup(PrivacyKeystore.ALIAS_DEK) }
        assertTrue(backend.generated.isEmpty())
        assertFalse(PrivacyKeystore.hasKey(PrivacyKeystore.ALIAS_DEK))
    }

    @Test fun createForSetupGeneratesOnlyWhenAliasIsMissing() {
        val aead = FakeAead()
        backend.aead = { aead }
        assertEquals(aead, PrivacyKeystore.createForSetup(PrivacyKeystore.ALIAS_DEK))
        assertEquals(listOf(PrivacyKeystore.ALIAS_DEK), backend.generated)
        assertEquals(listOf(PrivacyKeystore.ALIAS_DEK), backend.getCalls)
        // 别名已存在:只取,不再生成/覆盖
        assertEquals(aead, PrivacyKeystore.createForSetup(PrivacyKeystore.ALIAS_DEK))
        assertEquals(1, backend.generated.size)
        // 别名在但取不出 Aead:fail-closed,不覆盖、不删除
        backend.failGet += PrivacyKeystore.ALIAS_DEK
        assertThrows(PrivacyKeyUnavailableException::class.java) { PrivacyKeystore.createForSetup(PrivacyKeystore.ALIAS_DEK) }
        assertEquals(1, backend.generated.size)
        assertTrue(backend.deleted.isEmpty())
        assertTrue(PrivacyKeystore.hasKey(PrivacyKeystore.ALIAS_DEK))
    }

    @Test fun createForSetupGenerationFailureStaysClosed() {
        backend.failGenerate += PrivacyKeystore.ALIAS_LOCK
        assertThrows(PrivacyKeyUnavailableException::class.java) { PrivacyKeystore.createForSetup(PrivacyKeystore.ALIAS_LOCK) }
        assertFalse(PrivacyKeystore.hasKey(PrivacyKeystore.ALIAS_LOCK))
        assertTrue(backend.getCalls.isEmpty())
    }

    @Test fun explicitResetDeletesKeysAndAllowsFirstSetupToGenerateAgain() {
        backend.present += PrivacyKeystore.ALIAS_LOCK
        backend.present += PrivacyKeystore.ALIAS_DEK
        PrivacyKeystore.deleteKeys()
        assertEquals(setOf(PrivacyKeystore.ALIAS_DEK, PrivacyKeystore.ALIAS_LOCK), backend.deleted.toSet())
        assertTrue(backend.present.isEmpty())
        PrivacyKeystore.createForSetup(PrivacyKeystore.ALIAS_LOCK)
        PrivacyKeystore.createForSetup(PrivacyKeystore.ALIAS_DEK)
        assertEquals(setOf(PrivacyKeystore.ALIAS_DEK, PrivacyKeystore.ALIAS_LOCK), backend.generated.toSet())
    }

    // ---------- PrivacyController 解锁路径:fail-closed 且与密码错误区分 ----------

    @Test fun unlockWithMissingDekAliasIsKeyUnavailableNotWrongPassword() = runTest {
        val store = FakeStateStore(initialized(FakeAead()))
        val controller = controller(store)
        val result = controller.unlock(PASSWORD.toCharArray())
        assertEquals(PrivacyAuthResult.Unavailable("key_unavailable"), result)
        assertFalse(result is PrivacyAuthResult.WrongPassword)
        assertTrue(backend.generated.isEmpty())
        assertTrue(backend.deleted.isEmpty())
        assertEquals(0, store.writes) // 不记成密码错误、不推进冷却
        assertFalse(PrivacySession.active)
    }

    @Test fun unlockWithUnreadableDekKeyIsKeyUnavailableNotWrongPassword() = runTest {
        val aead = FakeAead()
        backend.present += PrivacyKeystore.ALIAS_DEK
        backend.failGet += PrivacyKeystore.ALIAS_DEK
        backend.aead = { aead }
        val store = FakeStateStore(initialized(aead))
        val controller = controller(store)
        val result = controller.unlock(PASSWORD.toCharArray())
        assertEquals(PrivacyAuthResult.Unavailable("key_unavailable"), result)
        assertFalse(result is PrivacyAuthResult.WrongPassword)
        assertTrue(backend.generated.isEmpty())
        assertTrue(backend.deleted.isEmpty())
        assertTrue(PrivacyKeystore.hasKey(PrivacyKeystore.ALIAS_DEK))
        assertEquals(0, store.writes)
        assertFalse(PrivacySession.active)
    }

    @Test fun unlockWithWrongPasswordAndMissingDekKeyStillReportsKeyUnavailable() = runTest {
        // 设备层密钥不可用优先于口令校验:即便口令也错,也不能报成「密码错误」或记一次失败
        val store = FakeStateStore(initialized(FakeAead()))
        val controller = controller(store)
        val result = controller.unlock("wrong password!!".toCharArray())
        assertEquals(PrivacyAuthResult.Unavailable("key_unavailable"), result)
        assertFalse(result is PrivacyAuthResult.WrongPassword)
        assertTrue(backend.generated.isEmpty())
        assertEquals(0, store.writes)
        assertFalse(PrivacySession.active)
    }

    @Test fun unlockWithUnreadableLockKeyIsKeyUnavailableAndTouchesNothing() = runTest {
        backend.present += PrivacyKeystore.ALIAS_LOCK
        backend.failGet += PrivacyKeystore.ALIAS_LOCK
        val store = FakeStateStore(initialized(FakeAead()))
        val controller = PrivacyController(
            openStore = { PrivacyKeystore.existing(PrivacyKeystore.ALIAS_LOCK); error("unreachable") },
            openStoreForSetup = { error("unlock must not use the setup opener") },
            dekAead = { error("must not be reached when the lock key is unreadable") },
            dekAeadForSetup = { error("unlock must never generate") },
            hasLockState = { true },
            iterations = ITERATIONS,
        )
        val result = controller.unlock(PASSWORD.toCharArray())
        assertEquals(PrivacyAuthResult.Unavailable("key_unavailable"), result)
        assertFalse(result is PrivacyAuthResult.WrongPassword)
        assertTrue(backend.generated.isEmpty())
        assertTrue(backend.deleted.isEmpty())
        assertTrue(PrivacyKeystore.hasKey(PrivacyKeystore.ALIAS_LOCK))
        assertEquals(0, store.writes)
        assertFalse(PrivacySession.active)
    }

    @Test fun unlockWithUnavailableLockKeyIsKeyUnavailableAndTouchesNothing() = runTest {
        val store = FakeStateStore(initialized(FakeAead()))
        val controller = PrivacyController(
            openStore = { throw PrivacyKeyUnavailableException() },
            openStoreForSetup = { error("unlock must not use the setup opener") },
            dekAead = { error("must not be reached when the lock key is unavailable") },
            dekAeadForSetup = { error("unlock must never generate") },
            hasLockState = { true },
            iterations = ITERATIONS,
        )
        val result = controller.unlock(PASSWORD.toCharArray())
        assertEquals(PrivacyAuthResult.Unavailable("key_unavailable"), result)
        assertTrue(backend.generated.isEmpty())
        assertTrue(backend.deleted.isEmpty())
        assertEquals(0, store.writes)
    }

    @Test fun wrongPasswordIsDistinctFromKeyUnavailable() = runTest {
        val aead = FakeAead()
        backend.present += PrivacyKeystore.ALIAS_DEK
        backend.aead = { aead }
        val store = FakeStateStore(initialized(aead))
        val controller = controller(store)

        val wrong = controller.unlock("wrong password!!".toCharArray())
        assertTrue(wrong is PrivacyAuthResult.WrongPassword)
        assertFalse(wrong is PrivacyAuthResult.Unavailable)
        assertEquals(1, store.writes) // 密码错误才记失败
        assertEquals(1, store.state.failedAttempts)
        assertTrue(backend.generated.isEmpty())
        assertFalse(PrivacySession.active)

        // 距离阈值还远,同一次失败后正确口令仍可解锁并清零计数
        val ok = controller.unlock(PASSWORD.toCharArray())
        assertTrue(ok is PrivacyAuthResult.Unlocked)
        assertEquals(0, store.state.failedAttempts)
        assertTrue(PrivacySession.active)
    }

    // ---------- PrivacyController 设密/改密:生成只在首次 setup 或 reset 之后 ----------

    @Test fun firstSetupGeneratesKeysAndRepeatedSetupNeverDoes() = runTest {
        val aead = FakeAead()
        backend.aead = { aead }
        val store = FakeStateStore()
        var lockFileExists = false
        fun openForSetup(): PrivacyLockStateStore {
            if (lockFileExists) {
                PrivacyKeystore.existing(PrivacyKeystore.ALIAS_LOCK)
            } else {
                PrivacyKeystore.createForSetup(PrivacyKeystore.ALIAS_LOCK)
            }
            return store
        }
        val first = PrivacyController(
            openStore = { error("setup must use openStoreForSetup") },
            openStoreForSetup = { openForSetup() },
            dekAead = { error("setup must use dekAeadForSetup") },
            dekAeadForSetup = { PrivacyKeystore.createForSetup(PrivacyKeystore.ALIAS_DEK) },
            hasLockState = { lockFileExists },
            iterations = ITERATIONS,
        )
        val created = first.setup(PASSWORD.toCharArray())
        assertTrue(created is PrivacyAuthResult.Unlocked)
        assertEquals(setOf(PrivacyKeystore.ALIAS_LOCK, PrivacyKeystore.ALIAS_DEK), backend.generated.toSet())
        assertTrue(store.state.initialized)
        assertEquals(1, store.writes)
        assertTrue(PrivacySession.active)
        lockFileExists = true
        PrivacySession.deactivate()

        // 已设密后再次 setup:先返回 AlreadyConfigured,不生成/不覆盖/不写状态
        val generatedBefore = backend.generated.toList()
        val writesBefore = store.writes
        val again = PrivacyController(
            openStore = { store },
            openStoreForSetup = { PrivacyKeystore.existing(PrivacyKeystore.ALIAS_LOCK); store },
            dekAead = { error("must not be called") },
            dekAeadForSetup = { error("repeated setup must never generate") },
            hasLockState = { lockFileExists },
            iterations = ITERATIONS,
        )
        assertEquals(PrivacyAuthResult.AlreadyConfigured, again.setup("another password".toCharArray()))
        assertEquals(generatedBefore, backend.generated)
        assertEquals(writesBefore, store.writes)
        assertFalse(PrivacySession.active)
    }

    @Test fun setupWithExistingStateFileButMissingLockKeyFailsClosed() = runTest {
        val store = FakeStateStore(initialized(FakeAead()))
        val controller = PrivacyController(
            openStore = { store },
            openStoreForSetup = { PrivacyKeystore.existing(PrivacyKeystore.ALIAS_LOCK); store },
            dekAead = { error("unused") },
            dekAeadForSetup = { error("must never generate when a lock state file already exists") },
            hasLockState = { true },
            iterations = ITERATIONS,
        )
        assertEquals(PrivacyAuthResult.Unavailable("key_unavailable"), controller.setup(PASSWORD.toCharArray()))
        assertTrue(backend.generated.isEmpty())
        assertTrue(backend.deleted.isEmpty())
        assertEquals(0, store.writes)
        assertFalse(PrivacySession.active)
    }

    @Test fun setupAfterExplicitResetMayGenerateKeysAgain() = runTest {
        val aead = FakeAead()
        backend.aead = { aead }
        backend.present += PrivacyKeystore.ALIAS_LOCK
        backend.present += PrivacyKeystore.ALIAS_DEK
        // 显式 reset 的密钥销毁部分(目录删除随 PrivacyLockStore.reset 一起做)
        PrivacyKeystore.deleteKeys()
        assertTrue(backend.present.isEmpty())
        val store = FakeStateStore()
        val controller = PrivacyController(
            openStore = { error("setup must use openStoreForSetup") },
            openStoreForSetup = { PrivacyKeystore.createForSetup(PrivacyKeystore.ALIAS_LOCK); store },
            dekAead = { error("setup must use dekAeadForSetup") },
            dekAeadForSetup = { PrivacyKeystore.createForSetup(PrivacyKeystore.ALIAS_DEK) },
            hasLockState = { false },
            iterations = ITERATIONS,
        )
        assertTrue(controller.setup(PASSWORD.toCharArray()) is PrivacyAuthResult.Unlocked)
        assertEquals(setOf(PrivacyKeystore.ALIAS_LOCK, PrivacyKeystore.ALIAS_DEK), backend.generated.toSet())
        assertTrue(store.state.initialized)
        assertTrue(PrivacySession.active)
    }

    @Test fun changePasswordNeverGeneratesKeys() = runTest {
        val store = FakeStateStore(initialized(FakeAead()))
        val controller = controller(store)
        assertFalse(controller.changePassword(PASSWORD.toCharArray(), "new password".toCharArray()))
        assertTrue(backend.generated.isEmpty())
        assertTrue(backend.deleted.isEmpty())
        assertEquals(0, store.writes)
    }

    // ---------- 未设密的干净状态(不因缺密钥被误判为不可用) ----------

    @Test fun freshInstallReportsSetupWithoutTouchingKeysOrStore() = runTest {
        val store = FakeStateStore()
        var opened = 0
        val controller = PrivacyController(
            openStore = { opened++; store },
            openStoreForSetup = { error("status/unlock must not create keys") },
            dekAead = { error("status/unlock must not read keys") },
            dekAeadForSetup = { error("must not generate") },
            hasLockState = { false },
            iterations = ITERATIONS,
        )
        val status = controller.status()
        assertFalse(status.initialized)
        assertFalse(status.unavailable)
        assertFalse(status.corrupt)
        assertEquals(0, opened)
        assertEquals(PrivacyAuthResult.NeedsSetup, controller.unlock("whatever password".toCharArray()))
        assertFalse(controller.changePassword("old password".toCharArray(), "new password".toCharArray()))
        assertNull(controller.readState())
        assertFalse(controller.updateModelBindingJson("{}"))
        assertEquals(0, opened)
        assertEquals(0, store.reads)
        assertTrue(backend.generated.isEmpty())
        assertTrue(backend.getCalls.isEmpty())
        assertFalse(PrivacySession.active)
    }

    @Test fun statusWithMissingLockKeyIsUnavailableAndDoesNotGenerate() = runTest {
        val controller = PrivacyController(
            openStore = { throw PrivacyKeyUnavailableException() },
            openStoreForSetup = { error("status must not generate") },
            dekAead = { error("unused") },
            dekAeadForSetup = { error("status must never generate") },
            hasLockState = { true },
            iterations = ITERATIONS,
        )
        val status = controller.status()
        assertTrue(status.unavailable)
        assertFalse(status.corrupt)
        assertTrue(backend.generated.isEmpty())
    }

    @Test fun setupActivatesAndReopenedControllerReadsSameEnvelope() = runTest {
        val password = "  密碼 abc  ".toCharArray()
        val store = FakeStateStore()
        val first = PrivacyController(
            openStore = { store },
            openStoreForSetup = { store },
            dekAead = { FakeAead() },
            dekAeadForSetup = { FakeAead() },
            hasLockState = { store.writes > 0 },
            iterations = ITERATIONS,
        )
        assertFalse(first.status().initialized)
        val created = first.setup(password) as PrivacyAuthResult.Unlocked
        assertTrue(first.status().active)
        assertArrayEquals(created.dek, PrivacySession.dekCopy())
        first.lock()
        val immediate = first.unlock(password) as PrivacyAuthResult.Unlocked
        assertArrayEquals(created.dek, immediate.dek)
        first.lock()

        val disk = Json.encodeToString(store.state)
        val restored = FakeStateStore(Json.decodeFromString<PrivacyLockState>(disk))
        backend.present += PrivacyKeystore.ALIAS_DEK
        val reopened = controller(restored)
        assertTrue(reopened.status().initialized)
        assertFalse(reopened.status().active)
        val unlocked = reopened.unlock(password) as PrivacyAuthResult.Unlocked
        assertArrayEquals(created.dek, unlocked.dek)
        assertTrue(reopened.status().active)
        assertTrue(backend.generated.isEmpty())
    }

    @Test fun wrongPasswordReportsAttemptsThenPersistedCooldown() = runTest {
        backend.present += PrivacyKeystore.ALIAS_DEK
        val store = FakeStateStore(initialized(FakeAead()))
        val auth = controller(store)
        repeat(4) { index ->
            assertEquals(PrivacyAuthResult.WrongPassword(0L, 4 - index), auth.unlock("wrong".toCharArray()))
        }
        assertEquals(PrivacyAuthResult.WrongPassword(30_000L, 0), auth.unlock("wrong".toCharArray()))
        assertEquals(30_000L, controller(store).status().remainingMs)
        assertEquals(PrivacyAuthResult.LockedOut(30_000L), auth.unlock(PASSWORD.toCharArray()))
        assertFalse(PrivacySession.active)
    }

    @Test fun wrappedCorruptionSurvivesStatusAndUnlockWithoutWriting() = runTest {
        val store = FakeStateStore()
        store.readError = IOException("read", CorruptionException("bad ciphertext"))
        val auth = controller(store)
        val status = auth.status()
        assertTrue(status.corrupt && status.unavailable)
        assertEquals("data_corrupt", status.reason)
        assertEquals(PrivacyAuthResult.Unavailable("data_corrupt"), auth.unlock(PASSWORD.toCharArray()))
        assertEquals(0, store.writes)
        assertTrue(backend.generated.isEmpty())
    }

    @Test fun bothAttemptWriteFailuresBlockActivation() = runTest {
        backend.present += PrivacyKeystore.ALIAS_DEK
        for (write in 1..2) {
            val store = FakeStateStore(initialized(FakeAead()))
            store.failWrite = write
            assertEquals(PrivacyAuthResult.Unavailable("state_unwritable"), controller(store).unlock(PASSWORD.toCharArray()))
            assertFalse(PrivacySession.active)
        }
    }

    @Test fun deviceFailureRestoresAttemptsAndLockInvalidatesPendingUnlock() = runTest {
        backend.present += PrivacyKeystore.ALIAS_DEK
        val aead = FakeAead()
        backend.aead = { aead }
        val store = FakeStateStore(initialized(aead))
        val auth = controller(store)
        aead.failDecrypt = true
        assertEquals(PrivacyAuthResult.Unavailable("key_unavailable"), auth.unlock(PASSWORD.toCharArray()))
        assertEquals(0, store.state.failedAttempts)
        aead.failDecrypt = false
        val generation = PrivacySession.generation
        auth.lock()
        assertEquals(PrivacyAuthResult.Unavailable("session_locked"), auth.unlock(PASSWORD.toCharArray(), generation))
        assertFalse(PrivacySession.active)
        assertNull(PrivacySession.dekCopy())
    }

    @Test fun databaseErrorsKeepSpecificCodes() {
        for (code in listOf("sqlcipher_unavailable", "db_corrupt", "db_open_failed", "db_schema_failed", "db_error")) {
            assertEquals(code, failureReason(PrivacyDbException(code), "key_unavailable"))
        }
    }

    // ---------- 替身与工具 ----------

    private fun controller(store: FakeStateStore): PrivacyController = PrivacyController(
        clock = { NOW },
        openStore = { store },
        openStoreForSetup = { error("unlock/changePassword must not use the setup opener") },
        dekAead = { PrivacyKeystore.existing(PrivacyKeystore.ALIAS_DEK) },
        dekAeadForSetup = { error("unlock/changePassword must never generate") },
        hasLockState = { true },
        iterations = ITERATIONS,
    )

    private fun initialized(aead: Aead, password: String = PASSWORD): PrivacyLockState =
        PrivacyEnvelope.create(password.toCharArray(), ITERATIONS, aead, NOW).first

    private class FakeBackend : PrivacyKeystore.Backend {
        val present = mutableSetOf<String>()
        val generated = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        val getCalls = mutableListOf<String>()
        val failGet = mutableSetOf<String>()
        val failGenerate = mutableSetOf<String>()
        var hasKeyFails = false
        var aead: (String) -> Aead = { FakeAead() }

        override fun hasKey(alias: String): Boolean {
            if (hasKeyFails) throw IllegalStateException("keystore unreadable")
            return alias in present
        }

        override fun getAead(alias: String): Aead {
            getCalls += alias
            if (alias in failGet) throw IllegalStateException("key entry unreadable")
            return aead(alias)
        }

        override fun generate(alias: String) {
            generated += alias
            if (alias in failGenerate) throw IllegalStateException("generate failed")
            present += alias
        }

        override fun delete(alias: String) {
            deleted += alias
            present -= alias
        }
    }

    private class FakeStateStore(var state: PrivacyLockState = PrivacyLockState()) : PrivacyLockStateStore {
        var readError: Exception? = null
        var failWrite = -1
        var reads = 0
        var writes = 0

        override suspend fun read(): PrivacyLockState {
            reads++
            readError?.let { throw it }
            return state
        }

        override suspend fun update(transform: (PrivacyLockState) -> PrivacyLockState): PrivacyLockState {
            writes++
            if (writes == failWrite) throw IOException("write")
            state = transform(state)
            return state
        }
    }

    private companion object {
        const val PASSWORD = "correct horse battery"
        const val ITERATIONS = 50
        const val NOW = 1_700_000_000_000L
    }
}
