package com.wangzan101.mika.privacy

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.Proxy

/** 隐私模型调用的固定错误码(不包含响应正文/Key/地址;UI 按码显示文案)。 */
class PrivacyModelException(val code: String) : Exception(code)

/**
 * 隐私专用模型客户端:
 * - 自建 OkHttp:Proxy.NO_PROXY、禁重定向、不共享全局连接池、不走 NetProxy;
 * - 只发隐私会话消息与固定最小 system prompt;无工具、无 `prompt_cache_key`、无全局会话头、无 temperature/top_p/service_tier;
 * - 失败直接报错,不自动切全局/备援/其它模型;
 * - 不写 usage/运行记录/MikaLog 正文。
 */
class PrivacyModelClient(private val client: OkHttpClient = newClient()) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun complete(binding: PrivacyModelBinding, history: List<PrivacyChatTurn>): String = withContext(Dispatchers.IO) {
        val problem = PrivacyModelPolicy.validate(binding)
        if (problem != null) throw PrivacyModelException(problem)
        val url = PrivacyModelPolicy.requestUrl(binding)
        val payload = buildPayload(binding, PrivacyModelPolicy.trimHistory(history)).toString()
        val media = "application/json; charset=utf-8".toMediaType()
        val builder = Request.Builder().url(url).post(payload.toRequestBody(media))
            .header("Accept", "application/json")
        if (binding.protocol == PrivacyModelProtocol.AnthropicMessages) {
            builder.header("x-api-key", binding.apiKey.orEmpty())
            builder.header("anthropic-version", "2023-06-01")
        } else if (!binding.apiKey.isNullOrBlank()) {
            builder.header("Authorization", "Bearer ${binding.apiKey}")
        }
        val request = builder.build()
        // 用 enqueue + suspendCancellableCoroutine:上锁/退出时取消协程会同时取消底层 HTTP 调用
        return@withContext kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation { runCatching { call.cancel() } }
            call.enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(PrivacyModelException("network"))
                }

                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                    try {
                        response.use { r ->
                            if (!r.isSuccessful) {
                                if (cont.isActive) cont.resumeWithException(PrivacyModelException("http_${r.code}"))
                                return
                            }
                            val body = r.body?.string().orEmpty()
                            val content = parseContent(binding.protocol, body)
                            if (cont.isActive) cont.resume(content)
                        }
                    } catch (e: PrivacyModelException) {
                        if (cont.isActive) cont.resumeWithException(e)
                    } catch (e: Exception) {
                        if (cont.isActive) cont.resumeWithException(PrivacyModelException("response_unreadable"))
                    }
                }
            })
        }
    }

    private fun buildPayload(binding: PrivacyModelBinding, history: List<PrivacyChatTurn>) = buildJsonObject {
        put("model", binding.model.trim())
        when (binding.protocol) {
            PrivacyModelProtocol.AnthropicMessages -> {
                put("max_tokens", 2048)
                put("system", PrivacyModelPolicy.PRIVACY_SYSTEM_PROMPT)
                putJsonArray("messages") {
                    history.forEach { turn ->
                        addJsonObject {
                            put("role", if (turn.role == "assistant") "assistant" else "user")
                            put("content", turn.content)
                        }
                    }
                }
            }
            else -> {
                put("stream", false)
                putJsonArray("messages") {
                    addJsonObject {
                        put("role", "system")
                        put("content", PrivacyModelPolicy.PRIVACY_SYSTEM_PROMPT)
                    }
                    history.forEach { turn ->
                        addJsonObject {
                            put("role", if (turn.role == "assistant") "assistant" else "user")
                            put("content", turn.content)
                        }
                    }
                }
                PrivacyModelPolicy.sanitizedEffort(binding)?.let { put("reasoning_effort", it) }
            }
        }
    }

    private fun parseContent(protocol: PrivacyModelProtocol, body: String): String {
        val root = try {
            json.parseToJsonElement(body).jsonObject
        } catch (e: Exception) {
            throw PrivacyModelException("response_unreadable")
        }
        val text = when (protocol) {
            PrivacyModelProtocol.AnthropicMessages -> contentText(root["content"])
            else -> root["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonObject?.get("content")
                ?.let { contentText(it) }
        }
        return text?.takeIf { it.isNotBlank() } ?: throw PrivacyModelException("empty_response")
    }

    /** 兼容字符串内容与分段数组([{type:text,text:...}])。 */
    private fun contentText(element: kotlinx.serialization.json.JsonElement?): String? {
        if (element == null) return null
        return when (element) {
            is JsonPrimitive -> if (element.isString) element.content else null
            is JsonArray -> element.mapNotNull { part ->
                val obj = runCatching { part.jsonObject }.getOrNull() ?: return@mapNotNull null
                val type = runCatching { obj["type"]?.jsonPrimitive?.content }.getOrNull()
                if (type == null || type == "text" || type == "output_text") {
                    runCatching { obj["text"]?.jsonPrimitive?.content }.getOrNull()
                } else null
            }.joinToString("").ifBlank { null }
            else -> null
        }
    }

    companion object {
        fun newClient(): OkHttpClient = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(240, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
