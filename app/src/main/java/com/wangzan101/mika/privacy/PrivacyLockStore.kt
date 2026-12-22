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

/**
 * 锁状态的加密持久化:`noBackupFilesDir/privacy/lock.datastore`,由 `datastore-tink` 的 [AeadSerializer]
 * 用 Tink/AndroidKeystore 整体加密+完整性保护。
 *
 * **fail-closed**:不传“损坏时静默重置成默认值”的处理器。AeadSerializer 把解不开/被篡改包装成 [CorruptionException]
 * 抛给调用方,上层显示「隐私密钥不可用」,只允许用户主动重置——绝不静默重建密钥或退回明文。
 */
class PrivacyLockStore private constructor(context: Context, aead: Aead) {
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
                json.decodeFromString<PrivacyLockState>(bytes.decodeToString())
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
    suspend fun read(): PrivacyLockState = dataStore.data.first()

    suspend fun update(transform: (PrivacyLockState) -> PrivacyLockState): PrivacyLockState =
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

        /** 取进程内单例;Keystore 不可用时抛 [PrivacyKeyUnavailableException](由调用方 fail-closed)。 */
        fun get(context: Context): PrivacyLockStore {
            instance?.let { return it }
            synchronized(this) {
                instance?.let { return it }
                val app = context.applicationContext ?: context
                val created = PrivacyLockStore(app, PrivacyKeystore.ensureKey(PrivacyKeystore.ALIAS_LOCK))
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
            runCatching { old?.close() }
            PrivacyKeystore.deleteKeys()
            runCatching { File(app.noBackupFilesDir, DIR_NAME).deleteRecursively() }
        }
    }
}
