package com.wangzan101.mika.privacy

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 隐私对话的模型来源:默认局域网 Ollama;云端必须显式确认。 */
@Serializable
enum class PrivacyModelMode { LocalOllama, Cloud }

/** 隐私只支持直接协议;Responses 预留给后续版本(当前会明确拒绝,不偷偷改走全局模型)。 */
@Serializable
enum class PrivacyModelProtocol { ChatCompletions, AnthropicMessages, Responses }

/** 隐私自己的模型绑定(不写全局 providers.json / provider-keys.json / KeyPool / usage)。 */
@Serializable
data class PrivacyModelBinding(
    val mode: PrivacyModelMode = PrivacyModelMode.LocalOllama,
    val protocol: PrivacyModelProtocol = PrivacyModelProtocol.ChatCompletions,
    val baseUrl: String = PrivacyModelPolicy.DEFAULT_LOCAL_BASE,
    val model: String = "",
    /** 云端 Key 用 DEK 加密后的密文(base64);明文 Key 不落盘。 */
    val keySealedB64: String? = null,
    val reasoningEffort: String? = null,
    /** 用户显式确认云端发送时记下的指纹(host+baseUrl+model+协议);变了必须重新确认。 */
    val cloudAckFingerprint: String? = null,
    val cloudAckAtMs: Long? = null,
    /** 仅内存:解出来的 API Key,不序列化、不写日志/状态;在构造/复制里带上,但绝不落盘。 */
    @Transient
    val apiKey: String? = null,
)

/** 隐私模型策略(纯函数,便于 JVM 单测):地址校验、云端确认指纹、请求地址、思考档清洗。 */
object PrivacyModelPolicy {
    const val OPEN_KODO_BASE = "https://api.openkodo.ai/v1"
    const val OPEN_KODO_BASE_LEGACY = "https://api.openkodo.dev/v1"
    const val DEFAULT_LOCAL_BASE = "http://192.168.1.20:11434/v1"
    const val MAX_MESSAGES_CONTEXT = 40

    /**
     * 隐私固定最小 system prompt:不读全局人设/记忆/技能/知识/项目/屏幕;无工具定义。
     */
    const val PRIVACY_SYSTEM_PROMPT =
        "You are Mika in private chat mode. Answer in the user's language. " +
            "You have no tools, no file access and no memory outside this encrypted conversation. " +
            "Do not claim to have performed actions. Keep answers direct and concise."

    fun normalizeBase(raw: String): String = raw.trim().trimEnd('/')

    /** 云端确认指纹:host + baseUrl + model + 协议;任何一项变化都必须重新确认。 */
    fun ackFingerprint(binding: PrivacyModelBinding): String =
        "${binding.mode.name}|${binding.protocol.name}|${normalizeBase(binding.baseUrl)}|${binding.model.trim()}"

    fun isCloudAcknowledged(binding: PrivacyModelBinding): Boolean =
        binding.mode == PrivacyModelMode.Cloud &&
            !binding.cloudAckFingerprint.isNullOrBlank() &&
            binding.cloudAckFingerprint == ackFingerprint(binding)

    /**
     * 校验绑定;返回 null 表示可用,否则返回固定错误码(调用方按码显示文案,不把 URL/Key 写日志):
     * model_missing / invalid_url / unsupported_protocol / local_requires_private_host / cloud_requires_https /
     * cloud_key_missing / cloud_ack_required。
     */
    fun validate(binding: PrivacyModelBinding): String? {
        if (binding.model.isBlank()) return "model_missing"
        if (binding.protocol == PrivacyModelProtocol.Responses) return "unsupported_protocol"
        val url = normalizeBase(binding.baseUrl).toHttpUrlOrNull() ?: return "invalid_url"
        if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.encodedUsername.isNotEmpty() ||
            url.encodedPassword.isNotEmpty() || url.query != null || url.fragment != null
        ) return "invalid_url"
        val host = url.host.lowercase()
        return when (binding.mode) {
            PrivacyModelMode.LocalOllama -> when {
                // 本地模式只发往私网/本机/.local:公网 http/https 都拒绝,防误把“局域网”配置成云地址
                !com.wangzan101.mika.core.net.LocalHosts.isPrivateOrMesh(host) -> "local_requires_private_host"
                else -> null
            }
            PrivacyModelMode.Cloud -> when {
                url.scheme != "https" -> "cloud_requires_https"
                binding.apiKey.isNullOrBlank() -> "cloud_key_missing"
                !isCloudAcknowledged(binding) -> "cloud_ack_required"
                else -> null
            }
        }
    }

    /** 实际请求地址(只做字符串拼接;调用前必须 [validate] 通过)。 */
    fun requestUrl(binding: PrivacyModelBinding): String {
        val base = normalizeBase(binding.baseUrl)
        return when (binding.protocol) {
            PrivacyModelProtocol.ChatCompletions -> "$base/chat/completions"
            PrivacyModelProtocol.AnthropicMessages -> "$base/messages"
            PrivacyModelProtocol.Responses -> "$base/responses"
        }
    }

    /** 是否第三方中转(OpenKodo 官方/备用域):UI 必须给出“中转可见提示与回复”的克制提示。 */
    fun isRelayHost(binding: PrivacyModelBinding): Boolean {
        val host = normalizeBase(binding.baseUrl).toHttpUrlOrNull()?.host?.lowercase() ?: return false
        return host == "api.openkodo.ai" || host == "api.openkodo.dev"
    }

    /** 真正发送的思考档:强制思考模型不发送关闭/不支持档(复用全局 [ThinkingPolicy]),其余原样。 */
    fun sanitizedEffort(binding: PrivacyModelBinding): String? {
        val requested = binding.reasoningEffort?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return com.wangzan101.mika.core.model.ThinkingPolicy.sanitizeEffort(binding.model, requested)
    }

    /** 只保留最近 [MAX_MESSAGES_CONTEXT] 条,避免上下文无限增大。 */
    fun trimHistory(turns: List<PrivacyChatTurn>): List<PrivacyChatTurn> =
        if (turns.size <= MAX_MESSAGES_CONTEXT) turns else turns.takeLast(MAX_MESSAGES_CONTEXT)
}

/** 一次隐私对话消息(只存在于隐私 UI/DB,不进全局模型/会话)。 */
data class PrivacyChatTurn(val role: String, val content: String)
