package com.wangzan101.mika.core.model

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * Anthropic、Responses 等适配器按密钥池轮换:
 * 每次请求现取一把,被拒(429/401/403)记账换下一把,每把最多试一次;不会把连起来的整串密钥当成一把发出去。
 */
class KeyPoolCoverageTest {
    private val caps = Capabilities(true, false, 32000, false)

    /** 记下每次被拒的密钥和状态、用成功的密钥;池按被拒的密钥返回下一把,和 [KeyPoolManager] 同一套记账。 */
    private class Pool(vararg poolKeys: String) {
        val keys = poolKeys.toMutableList()
        val rejected = mutableListOf<Pair<String, Int>>()
        val accepted = mutableListOf<String>()
        val next = { keys.firstOrNull() }
        val reject = object : KeyLedger {
            override fun rejected(key: String, retryAfterMs: Long?, status: Int) {
                this@Pool.rejected += key to status
                keys.remove(key)
            }
            override fun accepted(key: String) { this@Pool.accepted += key }
        }
    }

    @Test fun `anthropic rotates to the next key when one is rejected`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            server.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"content":[{"type":"text","text":"ok"}],"stop_reason":"end_turn"}"""))
            val pool = Pool("k1", "k2", "k3")
            val model = AnthropicModel(server.url("/").toString(), "", "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            assertEquals(listOf(Part.Text("ok")), model.complete("s", emptyList(), emptyList()).parts)
            assertEquals(listOf("k1" to 401, "k2" to 429), pool.rejected)
            assertEquals(listOf("k3"), pool.accepted)
            assertEquals(listOf("k1", "k2", "k3"), (1..3).map { server.takeRequest(5, TimeUnit.SECONDS)!!.getHeader("x-api-key") })
        } finally { server.shutdown() }
    }

    @Test fun `anthropic streaming rotates before any event is delivered`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(403).setBody("{}"))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                "event: message_start\ndata: {\"type\":\"message_start\",\"message\":{}}\n\n" +
                    "event: content_block_start\ndata: {\"type\":\"content_block_start\",\"index\":0," +
                    "\"content_block\":{\"type\":\"text\",\"text\":\"\"}}\n\n" +
                    "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"index\":0," +
                    "\"delta\":{\"type\":\"text_delta\",\"text\":\"ok\"}}\n\n" +
                    "event: message_delta\ndata: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"}}\n\n" +
                    "event: message_stop\ndata: {\"type\":\"message_stop\"}\n\n",
            ))
            val pool = Pool("k1", "k2")
            val chunks = mutableListOf<String>()
            val model = AnthropicModel(server.url("/").toString(), "", "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            val reply = model.completeStreaming("s", emptyList(), emptyList(), chunks::add)

            assertEquals(listOf(Part.Text("ok")), reply.parts)
            assertEquals("ok", chunks.last())
            assertEquals(listOf("k1" to 403), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(listOf("k1", "k2"), (1..2).map { server.takeRequest(5, TimeUnit.SECONDS)!!.getHeader("x-api-key") })
        } finally { server.shutdown() }
    }

    @Test fun `responses with a fixed key rotates when one is rejected`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                "data: {\"type\":\"response.completed\",\"response\":{\"output\":[" +
                    "{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"ok\"}]}]}}\n\n",
            ))
            val pool = Pool("k1", "k2")
            val model = ResponsesModel(server.url("/v1").toString(), BearerToken.fixed(null), "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            assertEquals(listOf(Part.Text("ok")), model.complete("s", emptyList(), emptyList()).parts)
            assertEquals(listOf("k1" to 401), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(
                listOf("Bearer k1", "Bearer k2"),
                (1..2).map { server.takeRequest(5, TimeUnit.SECONDS)!!.getHeader("Authorization") },
            )
        } finally { server.shutdown() }
    }

    /** 订阅登录、账号登录的 Responses 不接密钥池:令牌被拒照旧报错,不换密钥。 */
    @Test fun `responses without a pool does not rotate`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            val model = ResponsesModel(server.url("/v1").toString(), BearerToken.fixed("fixed"), "m", caps, OkHttpClient())

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue(error is ModelError.Auth)
            assertEquals(1, server.requestCount)
            assertEquals("Bearer fixed", server.takeRequest(5, TimeUnit.SECONDS)!!.getHeader("Authorization"))
        } finally { server.shutdown() }
    }

    @Test fun `a pool with one rejected key reports the failure without retrying it`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            val pool = Pool("only")
            val model = AnthropicModel(server.url("/").toString(), "", "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue(error is ModelError.Auth)
            assertEquals(listOf("only" to 401), pool.rejected)
            assertEquals(1, server.requestCount)
        } finally { server.shutdown() }
    }

    /** 不接池的适配器照旧用构造时给的那把;没给就不发 Key 的头。 */
    @Test fun `adapters without a pool keep sending the single configured key`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"content":[{"type":"text","text":"ok"}],"stop_reason":"end_turn"}"""))
            val model = AnthropicModel(server.url("/").toString(), "single", "m", caps, OkHttpClient())

            model.complete("s", emptyList(), emptyList())

            assertEquals("single", server.takeRequest(5, TimeUnit.SECONDS)!!.getHeader("x-api-key"))
        } finally { server.shutdown() }
    }

    @Test fun `failures that are not key rejections are rethrown without rotating`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(500).setBody("{}"))
            val pool = Pool("k1", "k2")
            val model = AnthropicModel(server.url("/").toString(), "", "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue(error is ModelError.Server)
            assertTrue(pool.rejected.isEmpty())
            assertEquals(1, server.requestCount)
        } finally { server.shutdown() }
    }

    /** 直接把失败抛出来的调用:每把密钥最多试一次,池里没有别的可用密钥就把最后一次的异常原样抛回。 */
    @Test fun `failure based rotation tries each key once and rethrows the last failure`() = runTest {
        val pool = Pool("k1", "k2")
        val sent = mutableListOf<String?>()
        val error = runCatching {
            withKeyRotationOnFailure(pool.next, pool.reject) { key ->
                sent += key
                throw ModelError.Auth()
            }
        }.exceptionOrNull()

        assertTrue(error is ModelError.Auth)
        assertEquals(listOf("k1", "k2"), sent)
        assertEquals(listOf("k1" to 401, "k2" to 401), pool.rejected)
    }

    @Test fun `failure based rotation stops when retrying is no longer allowed`() = runTest {
        val pool = Pool("k1", "k2")
        var retried = false
        val error = runCatching {
            withKeyRotationOnFailure(pool.next, pool.reject, mayRetry = { retried }) { throw ModelError.RateLimited(null) }
        }.exceptionOrNull()

        assertTrue(error is ModelError.RateLimited)
        assertTrue(pool.rejected.isEmpty())
    }

    /**
     * 403 说「这个账号用不了这个模型」:多把 Key 常来自不同账号,这次请求换下一把(另一个账号可能开通了)就成功;
     * 第一把在池里不记账——它对别的模型照样能用。
     */
    @Test fun `403 model not available switches key for this request without marking it`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(403).setBody(
                """{"type":"error","error":{"type":"permission_error","message":"Request denied. Model not available for this organization."}}""",
            ))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"content":[{"type":"text","text":"ok"}],"stop_reason":"end_turn"}""",
            ))
            // 和真池一样轮询:没被记账的那把还在池里
            val keys = listOf("k1", "k2")
            var turn = 0
            val rejected = mutableListOf<Pair<String, Int>>()
            val model = AnthropicModel(server.url("/").toString(), "", "claude-x", caps, OkHttpClient(),
                keySupplier = { keys[turn++ % keys.size] }, keyLedger = { key, _, status -> rejected += key to status })

            assertEquals(listOf(Part.Text("ok")), model.complete("s", emptyList(), emptyList()).parts)
            assertTrue("不该记账:$rejected", rejected.isEmpty())
            assertEquals(listOf("k1", "k2"), (1..2).map { server.takeRequest(5, TimeUnit.SECONDS)!!.getHeader("x-api-key") })
        } finally { server.shutdown() }
    }

    /** 池里每把都没开通这个模型:每把试一次,报最后一个错误,都不记账。 */
    @Test fun `403 model not available on every key reports the last error without marking any`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            repeat(2) {
                server.enqueue(MockResponse().setResponseCode(403).setBody(
                    """{"error":{"code":403,"message":"Your project does not have access to the model gemini-x.","status":"PERMISSION_DENIED"}}""",
                ))
            }
            val keys = listOf("k1", "k2")
            var turn = 0
            val rejected = mutableListOf<Pair<String, Int>>()
            val model = GeminiModel(server.url("/").toString(), "", "gemini-x", caps, OkHttpClient(),
                keySupplier = { keys[turn++ % keys.size] }, keyLedger = { key, _, status -> rejected += key to status })

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue("期望 ModelNotAvailable,实际 $error", error is ModelError.ModelNotAvailable)
            assertTrue("不该记账:$rejected", rejected.isEmpty())
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }

    /** Responses 的 429 说 `insufficient_quota` 是这把 Key 所属账号余额用完:冷却这把,换下一把重发。 */
    @Test fun `responses 429 insufficient quota cools down the key and rotates`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(429).setBody(
                """{"error":{"message":"You exceeded your current quota, please check your plan and billing details.","type":"insufficient_quota","code":"insufficient_quota"}}""",
            ))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                "data: {\"type\":\"response.completed\",\"response\":{\"output\":[" +
                    "{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"ok\"}]}]}}\n\n",
            ))
            val pool = Pool("k1", "k2")
            val model = ResponsesModel(server.url("/v1").toString(), BearerToken.fixed(null), "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            assertEquals(listOf(Part.Text("ok")), model.complete("s", emptyList(), emptyList()).parts)
            assertEquals(listOf("k1" to 429), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }

    /**
     * Gemini 的 429 说这个账号在这个模型上的额度是零(limit: 0):额度按账号算,冷却这把换下一把;
     * 池里都一样时如实报成这个模型用不了,交给备援换模型。
     */
    @Test fun `gemini 429 zero quota for the model cools down the key and rotates`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            repeat(2) {
                server.enqueue(MockResponse().setResponseCode(429).setBody(
                    """{"error":{"code":429,"message":"Quota exceeded for metric: generativelanguage.googleapis.com/generate_content_free_tier_requests, limit: 0, model: gemini-x","status":"RESOURCE_EXHAUSTED"}}""",
                ))
            }
            val pool = Pool("k1", "k2")
            val model = GeminiModel(server.url("/").toString(), "", "gemini-x", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue("期望 ModelNotAvailable,实际 $error", error is ModelError.ModelNotAvailable)
            assertEquals(listOf("k1" to 429, "k2" to 429), pool.rejected)
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }

    /** Gemini 对失效 Key 回 HTTP 400 + API_KEY_INVALID:坏 Key 耗尽,换下一把健康 Key 重发并成功。 */
    @Test fun `gemini http 400 api key invalid exhausts that key and rotates`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(400).setBody(
                """{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT","details":[{"@type":"type.googleapis.com/google.rpc.ErrorInfo","reason":"API_KEY_INVALID","domain":"googleapis.com"}]}}""",
            ))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"candidates":[{"content":{"parts":[{"text":"ok"}]},"finishReason":"STOP"}]}"""))
            val pool = Pool("bad", "good")
            val model = GeminiModel(server.url("/").toString(), "", "gemini-x", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            assertEquals(listOf(Part.Text("ok")), model.complete("s", emptyList(), emptyList()).parts)
            // 记账带上游原样的 400:池按 429 之外的状态同样把坏密钥标耗尽
            assertEquals(listOf("bad" to 400), pool.rejected)
            assertEquals(listOf("bad", "good"), (1..2).map { server.takeRequest(5, TimeUnit.SECONDS)!!.getHeader("x-goog-api-key") })
        } finally { server.shutdown() }
    }

    /** 普通的 400(参数写错)不是 Key 的事:立刻失败,既不耗尽 Key 也不换 Key 重发。 */
    @Test fun `gemini plain 400 fails without burning or rotating the key`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(400).setBody(
                """{"error":{"code":400,"message":"Invalid JSON payload received. Unknown name at 'contents'.","status":"INVALID_ARGUMENT"}}""",
            ))
            val pool = Pool("k1", "k2")
            val model = GeminiModel(server.url("/").toString(), "", "gemini-x", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue("期望 400 的失败,实际 $error", error is ModelError.Server && error.status == 400)
            assertTrue("不该记账:${pool.rejected}", pool.rejected.isEmpty())
            assertEquals(1, server.requestCount)
        } finally { server.shutdown() }
    }

}
