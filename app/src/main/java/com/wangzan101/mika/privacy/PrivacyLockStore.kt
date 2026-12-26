package com.wangzan101.mika.privacy

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.tink.AeadSerializer
import com.google.crypto.tink.Aead
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 锁状态的读写口子:生产是 [PrivacyLockStore],纯 JVM 单测可用内存替身。 */
interface PrivacyLockStateStore {
    suspend fun read(): PrivacyLockState

    suspend fun update(transform: (PrivacyLockState) -> PrivacyLockState): PrivacyLockState
}

/**
 * 锁状态的加密持久化:`noBackupFilesDir/privacy/lock.datastore`,由 `datastore-tink` 的 [AeadSerializer]
 * 用 Tink/AndroidKeystore 整体加密+完整性保护。
 *
 * **fail-closed**:
 * - 不传“损坏时静默重置成默认值”的处理器。AeadSerializer 把解不开/被篡改包装成 [CorruptionException]
 *   抛给调用方,上层显示「隐私密钥不可用」,只允许用户主动重置——绝不静默重建密钥或退回明文。
 * - 锁密钥只在首次 setup(锁状态文件还不存在)经 [getForSetup] 生成;文件已存在(以及 [get] 的所有调用)
 *   只用 [PrivacyKeystore.existing] 取已有密钥,缺失或取不出就抛 [PrivacyKeyUnavailableException],
 *   绝不在已有数据上重建/覆盖别名。
 */
class PrivacyLockStore private constructor(context: Context, aead: Aead) : PrivacyLockStateStore {
    private val app = context.applicationContext ?: context
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val plainSerializer = object : Serializer<PrivacyLockState> {
        override val defaultValue: PrivacyLockState = PrivacyLockState()

        override suspend fun readFrom(input: InputStream): PrivacyLockState {
            val bytes = try {
                input.readBytes()
            } catch (e: Exception) {
                throw CorruptionException("privacy lock state is unreadable", e)
            }
            return try {
                json.decodeFromString<PrivacyLockState>(bytes.decodeToString()).also { state ->
                    // An existing file must never be treated as a fresh install.
                    require(state.initialized && state.iterations > 0 && state.schemaVersion == 1)
                    require(PrivacyEnvelope.unb64(state.verifierB64).size == PrivacyKdf.KEY_BYTES)
                    require(PrivacyEnvelope.unb64(state.saltB64).size == PrivacyKdf.SALT_BYTES)
                    require(PrivacyEnvelope.unb64(state.wrappedDeviceB64).isNotEmpty())
                }
            } catch (e: Exception) {
                throw CorruptionException("privacy lock state is not valid", e)
            }
        }

        override suspend fun writeTo(t: PrivacyLockState, output: OutputStream) {
            output.write(json.encodeToString(t).encodeToByteArray())
        }
    }

    private val dataStore: DataStore<PrivacyLockState> = DataStoreFactory.create(
        serializer = AeadSerializer(
            aead = aead,
            wrappedSerializer = plainSerializer,
            associatedData = AAD,
        ),
        corruptionHandler = null,
        scope = scope,
        produceFile = {
            File(app.noBackupFilesDir, "$DIR_NAME/$LOCK_FILE").also { it.parentFile?.mkdirs() }
        },
    )

    /** 读当前锁状态;文件不存在时是默认值(未设密);密文解不开/被篡改抛 [CorruptionException]。 */
    override suspend fun read(): PrivacyLockState = dataStore.data.first()

    override suspend fun update(transform: (PrivacyLockState) -> PrivacyLockState): PrivacyLockState =
        dataStore.updateData { transform(it) }

    /** 关闭后台 DataStore 作用域(重置/退出时先停写,再删文件与 Keystore 密钥)。 */
    fun close() {
        scope.cancel()
    }

    companion object {
        const val DIR_NAME = "privacy"
        const val LOCK_FILE = "lock.datastore"
        internal val AAD = "mika/privacy/lock/v1".toByteArray(Charsets.UTF_8)

        @Volatile
        private var instance: PrivacyLockStore? = null

        private fun lockFile(context: Context): File {
            val app = context.applicationContext ?: context
            return File(app.noBackupFilesDir, "$DIR_NAME/$LOCK_FILE")
        }

        /** 锁状态文件是否已存在:不存在=从未设密(只有这时首次 setup 才允许生成锁密钥)。 */
        fun hasLockState(context: Context): Boolean = lockFile(context).isFile

        /**
         * 取进程内单例(已有路径):只用已存在的锁密钥,别名缺失或取 Aead 失败抛
         * [PrivacyKeyUnavailableException](由调用方 fail-closed),绝不生成/覆盖。
         */
        fun get(context: Context): PrivacyLockStore = obtain(context, setup = false)

        /**
         * 首次 setup 专用:锁状态文件还不存在时才允许补齐/生成锁密钥;
         * 文件已存在(即使处于异常状态)只按已有密钥打开,缺失就 fail-closed,绝不在已有数据上重建。
         */
        fun getForSetup(context: Context): PrivacyLockStore = obtain(context, setup = true)

        private fun obtain(context: Context, setup: Boolean): PrivacyLockStore {
            instance?.let { cached ->
                // 已有实例也确认锁密钥仍可用:KeyStore 别名在进程内消失/失效时仍 fail-closed,不读缓存状态、绝不生成。
                PrivacyKeystore.existing(PrivacyKeystore.ALIAS_LOCK)
                return cached
            }
            synchronized(this) {
                instance?.let { cached ->
                    PrivacyKeystore.existing(PrivacyKeystore.ALIAS_LOCK)
                    return cached
                }
                val app = context.applicationContext ?: context
                val aead = if (setup && !lockFile(app).isFile) {
                    PrivacyKeystore.createForSetup(PrivacyKeystore.ALIAS_LOCK)
                } else {
                    PrivacyKeystore.existing(PrivacyKeystore.ALIAS_LOCK)
                }
                val created = PrivacyLockStore(app, aead)
                instance = created
                return created
            }
        }

        /** 用户主动重置:停掉 DataStore、销毁 Keystore 密钥、删除整个隐私目录(crypto-shredding)。 */
        fun reset(context: Context) {
            val app = context.applicationContext ?: context
            val old = synchronized(this) {
                val cur = instance
                instance = null
                cur
            }
            old?.close()
            PrivacyKeystore.deleteKeys()
            check(File(app.noBackupFilesDir, DIR_NAME).deleteRecursively())
        }
    }
}
