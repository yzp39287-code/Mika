package com.wangzan101.mika.core.model

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/** OpenKodo 目录驱动路由:只按公开目录的 provider/capabilities 选协议,不按模型名猜。 */
class OpenKodoCatalogTest {
    private lateinit var server: MockWebServer
    private val http = OkHttpClient()
    private val root get() = server.url("/").toString().trimEnd('/')
    private val openaiBase get() = "$root/v1"
    private val publicUrl get() = server.url("/api/public/models").toString()
    private val base get() = "$root/v1"

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    private fun q(s: String) = JsonPrimitive(s).toString()
    private fun ok(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private fun account(vararg ids: String) =
        """{"object":"list","data":[${ids.joinToString(",") { """{"id":${q(it)},"object":"model","owned_by":"openkodo"}""" }}]}"""

    private fun publicModel(
        code: String,
        provider: String,
        capabilities: List<String> = listOf("text", "reasoning", "tools", "json", "streaming"),
        id: String = "uuid-$code",
        name: String = code,
        efforts: List<String>? = listOf("low", "high"),
        modalities: List<String> = listOf("text"),
        context: Int? = 128_000,
        maxOutput: Int? = 4096,
        kind: String = "chat",
        active: Boolean = true,
        soon: Boolean = false,
    ): String = buildString {
        append("""{"id":${q(id)},"code":${q(code)},"name":${q(name)},"provider":${q(provider)},"kind":${q(kind)},"is_active":$active,"coming_soon":$soon""")
        append(""","capabilities":[${capabilities.joinToString(",") { q(it) }}]""")
        append(""","architecture":{"input_modalities":[${modalities.joinToString(",") { q(it) }}]}""")
        if (efforts != null) append(""","reasoning_efforts":[${efforts.joinToString(",") { q(it) }}],"reasoning":{"supported":true,"efforts":[${efforts.joinToString(",") { q(it) }}]}""")
        if (context != null) append(""","context_window":$context""")
        if (maxOutput != null) append(""","max_output":$maxOutput""")
        append("}")
    }

    private fun catalog(vararg entries: String) = """{"models":[${entries.joinToString(",")}]}"""

    private fun models(r: ModelListResult) = (r as ModelListResult.Ok).models

    @Test fun routesEachModelByProviderAndCapabilities() = runTest {
        server.enqueue(ok(account(
            "MiniMax-M4", "claude-sonnet-5-5", "gpt-6.2-sol", "gpt-chat-only", "glm-5.3",
            "deepseek-v4.1-flash-1214", "claude-ish", "foo", "public-id-only", "unmatched-model",
        )))
        server.enqueue(ok(catalog(
            publicModel(
                "MiniMax-M4", "minimax",
                capabilities = listOf("text", "reasoning", "vision", "tools", "json", "streaming"),
                efforts = listOf("low", "medium", "high", "max"), modalities = listOf("text", "image"),
                context = 1_000_000, maxOutput = 131_072,
            ),
            publicModel(
                "claude-sonnet-5-5", "anthropic",
                capabilities = listOf("text", "reasoning", "vision", "tools", "json", "streaming", "anthropic", "cache", "structured"),
                efforts = listOf("low", "medium", "high"), modalities = listOf("text", "image"),
                context = 1_000_000, maxOutput = 64_000,
            ),
            publicModel(
                "gpt-6.2-sol", "openai",
                capabilities = listOf("text", "reasoning", "vision", "tools", "json", "streaming", "responses", "cache", "structured"),
                efforts = listOf("low", "medium", "high", "xhigh", "max"), modalities = listOf("text", "image"),
                context = 1_052_672, maxOutput = 128_000,
            ),
            // openai 但没有 responses 能力:仍走 Chat Completions
            publicModel("gpt-chat-only", "openai", capabilities = listOf("text", "tools"), efforts = listOf("low")),
            // 非 openai 厂商即使能力里写了 responses,也按其他厂商走 Chat Completions(不猜)
            publicModel(
                "glm-5.3", "glm",
                capabilities = listOf("text", "reasoning", "tools", "json", "streaming", "cache", "structured", "mcp", "vision", "responses"),
                efforts = listOf("low", "medium", "high"),
            ),
            // deepseek 也带 responses/anthropic 能力,但 provider 不是 openai/anthropic:Chat Completions
            publicModel(
                "deepseek-v4.1-flash-1214", "deepseek",
                capabilities = listOf("text", "reasoning", "tools", "json", "streaming", "responses", "anthropic"),
                efforts = listOf("none", "low", "high", "max"),
            ),
            // 名称误导:名字像 Claude 但目录 provider=other → Chat;名字叫 foo 但 provider=anthropic → Messages
            publicModel("claude-ish", "other", capabilities = listOf("text", "tools"), efforts = listOf("low")),
            publicModel("foo", "anthropic", capabilities = listOf("text", "tools"), efforts = listOf("low", "high")),
            // 账户模型 ID 与公开目录的 UUID 精确相等(而不是 code)也匹配
            publicModel("code-not-account", "anthropic", id = "public-id-only", capabilities = listOf("text", "tools"), efforts = listOf("low")),
        )))
        val result = models(OpenKodoCatalog(http, listOf(publicUrl)).list(base, "ok_live_test"))
        val byId = result.associateBy { it.id }

        val miniMax = byId.getValue("MiniMax-M4")
        assertEquals(ModelProtocol.ChatCompletions, miniMax.endpoint!!.protocol)
        assertEquals(openaiBase, miniMax.endpoint!!.baseUrl)
        assertTrue(miniMax.toolCalls == true)
        assertTrue(miniMax.vision == true)
        assertEquals(1_000_000, miniMax.contextTokens)
        assertEquals(131_072, miniMax.maxOutputTokens)
        assertTrue(miniMax.reasoning == true)
        assertEquals(listOf("low", "medium", "high", "max"), miniMax.reasoningEfforts)
        assertFalse(miniMax.catalogUnmatched)
        assertTrue(miniMax.chat == true)

        val claude = byId.getValue("claude-sonnet-5-5")
        assertEquals(ModelProtocol.Messages, claude.endpoint!!.protocol)
        assertEquals(root, claude.endpoint!!.baseUrl)
        assertEquals(listOf("low", "medium", "high"), claude.reasoningEfforts)
        assertFalse(claude.catalogUnmatched)

        val gpt = byId.getValue("gpt-6.2-sol")
        assertEquals(ModelProtocol.Responses, gpt.endpoint!!.protocol)
        assertEquals(openaiBase, gpt.endpoint!!.baseUrl)
        assertEquals(listOf("low", "medium", "high", "xhigh", "max"), gpt.reasoningEfforts)

        assertEquals(ModelProtocol.ChatCompletions, byId.getValue("gpt-chat-only").endpoint!!.protocol)
        assertEquals(ModelProtocol.ChatCompletions, byId.getValue("glm-5.3").endpoint!!.protocol)
        assertEquals(ModelProtocol.ChatCompletions, byId.getValue("deepseek-v4.1-flash-1214").endpoint!!.protocol)
        assertEquals(ModelProtocol.ChatCompletions, byId.getValue("claude-ish").endpoint!!.protocol)
        assertEquals(ModelProtocol.Messages, byId.getValue("foo").endpoint!!.protocol)
        assertEquals(ModelProtocol.Messages, byId.getValue("public-id-only").endpoint!!.protocol)

        val unmatched = byId.getValue("unmatched-model")
        assertNull(unmatched.endpoint)
        assertTrue(unmatched.catalogUnmatched)

        // 账户目录用 OpenAI 兼容 /v1/models;公开目录无 Key、不带 Authorization
        val first = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/v1/models", first.path)
        assertEquals("Bearer ok_live_test", first.getHeader("Authorization"))
        val second = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/api/public/models", second.path)
        assertNull(second.getHeader("Authorization"))
    }

    /** 默认构造:公开目录从账户地址的 origin 推断(生产是 api.openkodo.ai,测试地址就是 MockWebServer)。 */
    @Test fun defaultCatalogUsesTheAccountOriginForThePublicDirectory() = runTest {
        server.enqueue(ok(account("MiniMax-M4")))
        server.enqueue(ok(catalog(publicModel("MiniMax-M4", "minimax", efforts = listOf("low", "high")))))
        val result = models(OpenKodoCatalog(http).list(base, "k")).single()
        assertEquals(ModelProtocol.ChatCompletions, result.endpoint!!.protocol)
        assertEquals("/v1/models", server.takeRequest(5, TimeUnit.SECONDS)!!.path)
        assertEquals("/api/public/models", server.takeRequest(5, TimeUnit.SECONDS)!!.path)
    }

    @Test fun prefixOrAliasNamesAreNotGuessed() = runTest {
        server.enqueue(ok(account("MiniMax-M4", "minimax/MiniMax-M4", "MiniMax-M4-Pro")))
        server.enqueue(ok(catalog(publicModel("MiniMax-M4", "minimax", efforts = listOf("low", "high")))))
        val byId = models(OpenKodoCatalog(http, listOf(publicUrl)).list(base, "k")).associateBy { it.id }
        assertEquals(ModelProtocol.ChatCompletions, byId.getValue("MiniMax-M4").endpoint!!.protocol)
        assertFalse(byId.getValue("MiniMax-M4").catalogUnmatched)
        // 只做精确匹配:带网关前缀或后缀的都不算命中公开目录,保留模型并按预设协议发
        for (id in listOf("minimax/MiniMax-M4", "MiniMax-M4-Pro")) {
            val m = byId.getValue(id)
            assertNull(id, m.endpoint)
            assertTrue(id, m.catalogUnmatched)
        }
    }

    @Test fun inactiveComingSoonAndNonChatEntriesAreNotListed() = runTest {
        server.enqueue(ok(account("active-model", "inactive-model", "soon-model", "image-model", "video-model", "unmatched-model")))
        server.enqueue(ok(catalog(
            publicModel("active-model", "minimax", efforts = listOf("low", "high")),
            publicModel("inactive-model", "minimax", active = false),
            publicModel("soon-model", "minimax", soon = true),
            publicModel("image-model", "other", kind = "image", efforts = null),
            publicModel("video-model", "other", kind = "video", efforts = null),
        )))
        val result = models(OpenKodoCatalog(http, listOf(publicUrl)).list(base, "k")).associateBy { it.id }
        assertEquals(setOf("active-model", "unmatched-model"), result.keys)
        assertEquals(ModelProtocol.ChatCompletions, result.getValue("active-model").endpoint!!.protocol)
        assertNull(result.getValue("unmatched-model").endpoint)
        assertTrue(result.getValue("unmatched-model").catalogUnmatched)
    }

    @Test fun publicCatalogFailureKeepsAccountModelsWithPresetFallback() = runTest {
        server.enqueue(ok(account("MiniMax-M4", "other-model")))
        server.enqueue(MockResponse().setResponseCode(500).setBody("upstream unavailable"))
        val result = models(OpenKodoCatalog(http, listOf(publicUrl)).list(base, "k"))
        assertEquals(listOf("MiniMax-M4", "other-model"), result.map { it.id })
        assertTrue(result.all { it.endpoint == null && it.catalogUnmatched })
        assertEquals(2, server.requestCount)
    }

    @Test fun publicCatalogWithMissingModelsFieldIsTreatedAsFailure() = runTest {
        server.enqueue(ok(account("MiniMax-M4")))
        server.enqueue(ok("""{"error":"no catalog"}"""))
        val result = models(OpenKodoCatalog(http, listOf(publicUrl)).list(base, "k")).single()
        assertEquals("MiniMax-M4", result.id)
        assertNull(result.endpoint)
        assertTrue(result.catalogUnmatched)
    }

    @Test fun fallsBackToTheOldHostForThePublicCatalog() = runTest {
        val primary = server.url("/api/public/models").toString()
        val fallback = server.url("/api/public/models?fallback=1").toString()
        server.enqueue(ok(account("MiniMax-M4")))
        server.enqueue(MockResponse().setResponseCode(503).setBody("busy"))
        server.enqueue(ok(catalog(publicModel("MiniMax-M4", "minimax", efforts = listOf("low", "high")))))
        val result = models(OpenKodoCatalog(http, listOf(primary, fallback)).list(base, "k")).single()
        assertEquals(ModelProtocol.ChatCompletions, result.endpoint!!.protocol)
        assertEquals("/v1/models", server.takeRequest(5, TimeUnit.SECONDS)!!.path)
        assertEquals("/api/public/models", server.takeRequest(5, TimeUnit.SECONDS)!!.path)
        val used = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/api/public/models?fallback=1", used.path)
    }

    @Test fun publicCatalogCachesForTenMinutesThenRefreshes() = runTest {
        var now = 1_000L
        val catalog = OpenKodoCatalog(http, listOf(publicUrl), now = { now }, ttlMs = OpenKodoCatalog.PUBLIC_CATALOG_TTL_MS)
        server.enqueue(ok(account("MiniMax-M4")))
        server.enqueue(ok(catalog(publicModel("MiniMax-M4", "minimax", efforts = listOf("low", "high")))))
        assertEquals(ModelProtocol.ChatCompletions, models(catalog.list(base, "k")).single().endpoint!!.protocol)
        assertEquals(2, server.requestCount)

        // 缓存命中:只再请求账户目录,不再请求公开目录
        now += 599_000
        server.enqueue(ok(account("MiniMax-M4")))
        assertEquals(ModelProtocol.ChatCompletions, models(catalog.list(base, "k")).single().endpoint!!.protocol)
        assertEquals(3, server.requestCount)

        // 过期后重新拉公开目录
        now += 2_000
        server.enqueue(ok(account("MiniMax-M4")))
        server.enqueue(ok(catalog(publicModel("MiniMax-M4", "minimax", efforts = listOf("low", "high")))))
        assertEquals(ModelProtocol.ChatCompletions, models(catalog.list(base, "k")).single().endpoint!!.protocol)
        assertEquals(5, server.requestCount)
    }

    @Test fun accountDirectoryFailureIsReturnedAndPublicCatalogIsNotFetched() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"bad key"}}"""))
        val result = OpenKodoCatalog(http, listOf(publicUrl)).list(base, "bad-key")
        assertTrue(result is ModelListResult.Failed)
        assertEquals(ListFailure.Auth, (result as ModelListResult.Failed).reason)
        assertEquals(1, server.requestCount)
    }

    @Test fun endpointsUseThePrimaryHostAndTheFallbackHost() {
        assertEquals("https://api.openkodo.ai", OpenKodo.ANTHROPIC_BASE)
        assertEquals("https://api.openkodo.ai/v1", OpenKodo.OPENAI_BASE)
        assertEquals("https://api.openkodo.ai/api/public/models", OpenKodo.PUBLIC_CATALOG_URL)
        assertEquals("https://api.openkodo.dev", OpenKodo.FALLBACK_ANTHROPIC_BASE)
        assertEquals("https://api.openkodo.dev/v1", OpenKodo.FALLBACK_OPENAI_BASE)
        assertEquals("https://api.openkodo.dev/api/public/models", OpenKodo.FALLBACK_PUBLIC_CATALOG_URL)
        assertTrue(OpenKodo.isOpenKodo("https://api.openkodo.ai/v1"))
        assertTrue(OpenKodo.isOpenKodo("https://api.openkodo.dev"))
        assertFalse(OpenKodo.isOpenKodo("https://api.minimax.cn/v1"))
        assertEquals("https://api.openkodo.ai", OpenKodo.originFor("https://api.openkodo.ai/v1"))
        assertEquals("https://api.openkodo.dev", OpenKodo.originFor("https://api.openkodo.dev/v1"))

        assertEquals(ModelEndpoint(ModelProtocol.Messages, "https://api.openkodo.ai"), OpenKodo.endpointFor("anthropic", emptyList()))
        assertEquals(ModelEndpoint(ModelProtocol.Responses, "https://api.openkodo.ai/v1"),
            OpenKodo.endpointFor("openai", listOf("text", "responses")))
        assertEquals(ModelEndpoint(ModelProtocol.ChatCompletions, "https://api.openkodo.ai/v1"),
            OpenKodo.endpointFor("openai", listOf("text", "tools")))
        assertEquals(ModelEndpoint(ModelProtocol.ChatCompletions, "https://api.openkodo.ai/v1"),
            OpenKodo.endpointFor("minimax", listOf("text", "reasoning", "tools")))
        assertEquals(ModelEndpoint(ModelProtocol.ChatCompletions, "https://api.openkodo.ai/v1"),
            OpenKodo.endpointFor("meta", listOf("responses", "anthropic")))
        assertEquals(ModelEndpoint(ModelProtocol.Messages, "https://api.openkodo.dev"),
            OpenKodo.endpointFor("anthropic", emptyList(), OpenKodo.FALLBACK_ORIGIN))
        assertNull(OpenKodo.endpointFor(null, listOf("tools")))
        assertNull(OpenKodo.endpointFor("  ", listOf("tools")))
    }
}
