package com.wangzan101.mika.privacy

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 隐私模型策略(纯 JVM):地址白名单、云端确认指纹、中转识别、思考档清洗、上下文裁剪、Key 不序列化。 */
class PrivacyModelPolicyTest {
    private fun local(
        url: String = PrivacyModelPolicy.DEFAULT_LOCAL_BASE,
        model: String = "qwen2.5:7b",
        effort: String? = null,
    ) = PrivacyModelBinding(
        mode = PrivacyModelMode.LocalOllama, protocol = PrivacyModelProtocol.ChatCompletions,
        baseUrl = url, model = model, reasoningEffort = effort,
    )

    private fun cloud(
        url: String = PrivacyModelPolicy.OPEN_KODO_BASE,
        model: String = "MiniMax-M4",
        key: String? = "ok_live_test",
        ack: String? = null,
        effort: String? = null,
    ) = PrivacyModelBinding(
        mode = PrivacyModelMode.Cloud, protocol = PrivacyModelProtocol.ChatCompletions,
        baseUrl = url, model = model, apiKey = key, cloudAckFingerprint = ack, reasoningEffort = effort,
    )

    @Test fun localOnlyAllowsPrivateOrMeshHosts() {
        assertNull(PrivacyModelPolicy.validate(local("http://192.168.1.20:11434/v1")))
        assertNull(PrivacyModelPolicy.validate(local("http://10.0.0.8:11434/v1")))
        assertNull(PrivacyModelPolicy.validate(local("http://127.0.0.1:11434/v1")))
        assertNull(PrivacyModelPolicy.validate(local("http://192.168.1.20:11434/v1/")))
        // 公网地址(不论 http/https)不能放在“本地”模式里,防误发到云
        assertEquals("local_requires_private_host", PrivacyModelPolicy.validate(local("http://api.openkodo.ai/v1")))
        assertEquals("local_requires_private_host", PrivacyModelPolicy.validate(local("https://example.com/v1")))
    }

    @Test fun urlShapeAndModelAreValidated() {
        assertEquals("model_missing", PrivacyModelPolicy.validate(local(model = "  ")))
        assertEquals("invalid_url", PrivacyModelPolicy.validate(local("not a url")))
        assertEquals("invalid_url", PrivacyModelPolicy.validate(local("http://user:pass@192.168.1.2:11434/v1")))
        assertEquals("invalid_url", PrivacyModelPolicy.validate(local("http://192.168.1.2:11434/v1?key=1")))
        assertEquals("invalid_url", PrivacyModelPolicy.validate(local("http://192.168.1.2:11434/v1#frag")))
        assertEquals("unsupported_protocol", PrivacyModelPolicy.validate(
            local().copy(protocol = PrivacyModelProtocol.Responses),
        ))
    }

    @Test fun cloudRequiresHttpsKeyAndExplicitAckWithCurrentFingerprint() {
        assertEquals("cloud_requires_https", PrivacyModelPolicy.validate(cloud(url = "http://api.openkodo.ai/v1")))
        assertEquals("cloud_key_missing", PrivacyModelPolicy.validate(cloud(key = null)))
        assertEquals("cloud_key_missing", PrivacyModelPolicy.validate(cloud(key = "   ")))
        // 没确认:必须显式确认
        assertEquals("cloud_ack_required", PrivacyModelPolicy.validate(cloud(ack = null)))
        // 确认指纹绑定 host+baseUrl+model+协议;换模型/换地址后旧确认失效
        val confirmed = cloud()
        val ack = PrivacyModelPolicy.ackFingerprint(confirmed)
        assertNull(PrivacyModelPolicy.validate(confirmed.copy(cloudAckFingerprint = ack)))
        assertEquals("cloud_ack_required", PrivacyModelPolicy.validate(confirmed.copy(cloudAckFingerprint = ack, model = "Claude-Sonnet-4")))
        assertEquals("cloud_ack_required", PrivacyModelPolicy.validate(confirmed.copy(cloudAckFingerprint = ack, baseUrl = "https://api.anthropic.com/v1")))
        assertEquals("cloud_ack_required", PrivacyModelPolicy.validate(confirmed.copy(cloudAckFingerprint = ack, protocol = PrivacyModelProtocol.AnthropicMessages)))
        // 中转(OpenKodo)要被识别出来,UI 才能显示中转提示
        assertTrue(PrivacyModelPolicy.isRelayHost(confirmed))
        assertTrue(PrivacyModelPolicy.isRelayHost(confirmed.copy(baseUrl = PrivacyModelPolicy.OPEN_KODO_BASE_LEGACY)))
        assertFalse(PrivacyModelPolicy.isRelayHost(confirmed.copy(baseUrl = "https://api.openai.com/v1")))
    }

    @Test fun requestUrlFollowsProtocolAndNeverAddsGlobalEndpoints() {
        assertEquals("http://192.168.1.20:11434/v1/chat/completions", PrivacyModelPolicy.requestUrl(local()))
        assertEquals("https://api.openkodo.ai/v1/chat/completions", PrivacyModelPolicy.requestUrl(cloud()))
        assertEquals(
            "https://api.anthropic.com/v1/messages",
            PrivacyModelPolicy.requestUrl(cloud(url = "https://api.anthropic.com/v1", model = "claude-sonnet-4").copy(protocol = PrivacyModelProtocol.AnthropicMessages)),
        )
        // OpenKodo 主域固定为 api.openkodo.ai;.dev 只作备用常量
        assertEquals("https://api.openkodo.ai/v1", PrivacyModelPolicy.OPEN_KODO_BASE)
        assertEquals("https://api.openkodo.dev/v1", PrivacyModelPolicy.OPEN_KODO_BASE_LEGACY)
    }

    @Test fun forcedThinkingModelsNeverSendNoneOrUnknownEffort() {
        // MiniMax 强制思考:关闭/未知档一律不发
        assertNull(PrivacyModelPolicy.sanitizedEffort(local(model = "MiniMax-M4", effort = "none")))
        assertNull(PrivacyModelPolicy.sanitizedEffort(local(model = "minimax/MiniMax-M4", effort = "off")))
        assertEquals("high", PrivacyModelPolicy.sanitizedEffort(local(model = "MiniMax-M4", effort = "high")))
        // 普通模型保留原有能力(如 deepseek 的 none),原样返回
        assertEquals("none", PrivacyModelPolicy.sanitizedEffort(local(model = "deepseek-chat", effort = "none")))
        assertNull(PrivacyModelPolicy.sanitizedEffort(local(model = "qwen2.5:7b", effort = "  ")))
    }

    @Test fun historyIsTrimmedAndApiKeyIsTransient() {
        val turns = (1..60).map { PrivacyChatTurn(if (it % 2 == 0) "assistant" else "user", "m$it") }
        val trimmed = PrivacyModelPolicy.trimHistory(turns)
        assertEquals(PrivacyModelPolicy.MAX_MESSAGES_CONTEXT, trimmed.size)
        assertEquals("m21", trimmed.first().content)
        assertEquals("m60", trimmed.last().content)

        val binding = cloud(key = "sk-super-secret") .copy(reasoningEffort = "high")
        val json = Json { encodeDefaults = true }.encodeToString(binding)
        assertFalse("明文 API Key 不能序列化进锁状态/日志", json.contains("sk-super-secret"))
        val decoded = Json { ignoreUnknownKeys = true }.decodeFromString<PrivacyModelBinding>(json)
        assertNull(decoded.apiKey)
        assertEquals(binding.keySealedB64, decoded.keySealedB64)
        assertEquals("high", decoded.reasoningEffort)
    }
}
