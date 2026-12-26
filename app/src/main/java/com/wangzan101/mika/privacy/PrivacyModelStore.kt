package com.wangzan101.mika.privacy

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 隐私模型绑定的读写:绑定 JSON 存在锁状态里(整份由 Tink/Keystore 加密);
 * 云端 API Key 另用当前会话 DEK 做 AES-GCM 后再写入 [PrivacyModelBinding.keySealedB64],明文 Key 不落盘。
 * 只读写隐私 LockState,不碰全局 ProviderStore/KeyPool/NetProxy/usage。
 */
class PrivacyModelStore(private val controller: PrivacyController) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** 读绑定;没有或解不开 Key 时返回不带 apiKey 的绑定(需要用户重新填 Key)。 */
    suspend fun load(dek: ByteArray): PrivacyModelBinding? {
        val raw = controller.readState()?.modelBindingJson ?: return null
        val stored = runCatching { json.decodeFromString<PrivacyModelBinding>(raw) }
            .onFailure { privacyFailure("binding_decode", it) }.getOrNull() ?: return null
        val key = stored.keySealedB64?.let { sealed ->
            PrivacySecretBox.open(dek, sealed, KEY_AAD)?.toString(Charsets.UTF_8)
        }
        return stored.copy(apiKey = key)
    }

    /** 保存绑定;把内存里的明文 Key 用 DEK 封好再写,返回是否落盘。 */
    suspend fun save(binding: PrivacyModelBinding, dek: ByteArray): Boolean {
        val sealed = binding.apiKey?.takeIf { it.isNotBlank() }?.let { key ->
            PrivacySecretBox.seal(dek, key.toByteArray(Charsets.UTF_8), KEY_AAD)
        }
        val stored = binding.copy(keySealedB64 = sealed, apiKey = null)
        return controller.updateModelBindingJson(json.encodeToString(stored))
    }

    suspend fun clear(): Boolean = controller.updateModelBindingJson(null)

    companion object {
        private const val KEY_AAD = "mika/privacy/model-key/v1"
    }
}
