package com.wangzan101.mika.settings

import com.wangzan101.mika.core.model.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator

/** OpenKodo 每个模型的 endpoint 持久化、按 endpoint 选适配器,以及探测请求不带禁思考参数。 */
class OpenKodoProviderTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val caps = Capabilities(toolCalls = true, vision = true, contextTokens = 100_000, reasoning = true)

    @Test fun listedEndpointsSurviveReloadAndRouteEachProtocol() = runTest {
        MockWebServer().use { server ->
            server.start()
            val root = server.url("/").toString().trimEnd('/')
            val v1 = "$root/v1"
            val dir = tmp.newFolder("openkodo-e2e")
            val s = ProviderStore(dir, AesGcmKeyCipher { key })
            val p = s.connect(
                "OpenKodo（OpenAI 兼容）", ProviderConfig.Kind.OpenAiCompat, OpenKodo.OPENAI_BASE, "ok_live_test",
                listOf(
                    ListedModel(
                        "MiniMax-M4", endpoint = ModelEndpoint(ModelProtocol.ChatCompletions, v1),
                        toolCalls = true, vision = true, contextTokens = 1_000_000, reasoning = true,
                        reasoningEfforts = listOf("low", "medium", "high", "max"), chat = true, maxOutputTokens = 131_072,
                    ),
                    ListedModel(
                        "claude-sonnet-5-5", endpoint = ModelEndpoint(ModelProtocol.Messages, root),
                        toolCalls = true, vision = true, contextTokens = 1_000_000, reasoning = true,
                        reasoningEfforts = listOf("low", "medium", "high"), chat = true,
                    ),
                    ListedModel(
                        "gpt-6.2-sol", endpoint = ModelEndpoint(ModelProtocol.Responses, v1),
                        toolCalls = true, vision = true, contextTokens = 1_052_672, reasoning = true,
                        reasoningEfforts = listOf("low", "medium", "high", "xhigh", "max"), chat = true, maxOutputTokens = 128_000,
                    ),
                    ListedModel("unmatched-model", catalogUnmatched = true),
                ),
            )
            assertTrue(s.use(ModelRole.Main, p.id, "MiniMax-M4", caps))
            assertTrue(s.setReasoningEffort(ModelRole.Main, "high"))

            // 重新读盘:endpoint、目录能力与「未匹配公开目录」标记都要保留
            val reloaded = ProviderStore(dir, AesGcmKeyCipher { key })
            val models = reloaded.provider(p.id)!!.models!!.associateBy { it.id }
            assertEquals(ModelEndpoint(ModelProtocol.ChatCompletions, v1), models.getValue("MiniMax-M4").endpoint)
            assertEquals(ModelEndpoint(ModelProtocol.Messages, root), models.getValue("claude-sonnet-5-5").endpoint)
            assertEquals(ModelEndpoint(ModelProtocol.Responses, v1), models.getValue("gpt-6.2-sol").endpoint)
            assertEquals(131_072, models.getValue("MiniMax-M4").maxOutputTokens)
            assertTrue(models.getValue("unmatched-model").catalogUnmatched)
            assertNull(models.getValue("unmatched-model").endpoint)
            assertFalse(models.getValue("MiniMax-M4").catalogUnmatched)

            // MiniMax-M4 → Chat Completions;请求体里带 high、没有禁思考字段
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}]}"""))
            reloaded.modelFor(ModelRole.Main)!!.complete("", emptyList(), emptyList())
            val chatReq = server.takeRequest()
            assertEquals("/v1/chat/completions", chatReq.path)
            assertEquals("Bearer ok_live_test", chatReq.getHeader("Authorization"))
            val chatRaw = chatReq.body.readUtf8()
            val chatBody = Json.parseToJsonElement(chatRaw).jsonObject
            assertEquals("MiniMax-M4", chatBody["model"]!!.jsonPrimitive.content)
            assertEquals("high", chatBody["reasoning_effort"]!!.jsonPrimitive.content)
            assertFalse(chatRaw.contains("disabled"))
            assertFalse(chatRaw.contains("\"none\""))

            // claude → Messages(根地址,不拼 /v1/v1)
            assertTrue(reloaded.use(ModelRole.Main, p.id, "claude-sonnet-5-5", caps))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"content":[],"stop_reason":"end_turn"}"""))
            reloaded.modelFor(ModelRole.Main)!!.complete("", emptyList(), emptyList())
            assertEquals("/v1/messages", server.takeRequest().path)

            // gpt → Responses(/v1/responses)
            assertTrue(reloaded.use(ModelRole.Main, p.id, "gpt-6.2-sol", caps))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream")
                .setBody("data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\",\"output\":[]}}\n\n"))
            reloaded.modelFor(ModelRole.Main)!!.complete("", emptyList(), emptyList())
            val responsesReq = server.takeRequest()
            assertEquals("/v1/responses", responsesReq.path)
            assertEquals("Bearer ok_live_test", responsesReq.getHeader("Authorization"))
        }
    }

    @Test fun unmatchedModelFallsBackToTheSelectedPresetsProtocolAndAddress() {
        val openAi = ProviderConfig("c1", ProviderConfig.Kind.OpenAiCompat, OpenKodo.OPENAI_BASE, "unmatched", caps)
        assertEquals(ProviderConfig.Kind.OpenAiCompat to OpenKodo.OPENAI_BASE, ProviderStore.adapterFor(openAi, null))
        val anthropic = ProviderConfig("c2", ProviderConfig.Kind.Anthropic, OpenKodo.ANTHROPIC_BASE, "unmatched", caps)
        assertEquals(ProviderConfig.Kind.Anthropic to OpenKodo.ANTHROPIC_BASE, ProviderStore.adapterFor(anthropic, null))
        // 列表给了 endpoint 时按 endpoint 的协议/地址,而不是预设类型
        val messages = ModelEndpoint(ModelProtocol.Messages, OpenKodo.ANTHROPIC_BASE)
        assertEquals(ProviderConfig.Kind.Anthropic to OpenKodo.ANTHROPIC_BASE, ProviderStore.adapterFor(openAi, messages))
    }

    @Test fun theTwoPresetsShareAKeyWithoutSharingTheProviderRecord() {
        val s = ProviderStore(tmp.newFolder("two-presets"), AesGcmKeyCipher { key })
        val openAi = s.connect("OpenKodo（OpenAI 兼容）", ProviderConfig.Kind.OpenAiCompat, OpenKodo.OPENAI_BASE, "ok_live_same", emptyList())
        val anthropic = s.connect("OpenKodo（Anthropic 兼容）", ProviderConfig.Kind.Anthropic, OpenKodo.ANTHROPIC_BASE, "ok_live_same", emptyList())
        assertEquals(2, s.providers.value.size)
        assertNotEquals(openAi.id, anthropic.id)
        assertEquals(openAi.id, s.provider(openAi.id)!!.id)
        assertEquals(OpenKodo.OPENAI_BASE, s.provider(openAi.id)!!.baseUrl)
        assertEquals(OpenKodo.ANTHROPIC_BASE, s.provider(anthropic.id)!!.baseUrl)
        assertEquals(listOf("ok_live_same"), s.providerKeys(openAi.id))
        assertEquals(listOf("ok_live_same"), s.providerKeys(anthropic.id))
    }

    @Test fun probeUsesTheListedEndpointAndNeverSendsThinkingParameters() = runTest {
        MockWebServer().use { server ->
            server.start()
            val s = ProviderStore(tmp.newFolder("probe"), AesGcmKeyCipher { key })
            val endpoint = ModelEndpoint(ModelProtocol.ChatCompletions, server.url("/v1").toString().trimEnd('/'))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"choices":[{"finish_reason":"tool_calls","message":{"content":null,"tool_calls":[{"id":"c1","type":"function","function":{"name":"get_time","arguments":"{}"}}]}}]}""",
            ))
            val result = s.probe(ProviderConfig.Kind.OpenAiCompat, OpenKodo.OPENAI_BASE, "ok_live_test", null,
                "MiniMax-M4", endpoint, caps)
            assertTrue("$result", result is ProbeResult.ToolCalled)
            val req = server.takeRequest()
            assertEquals("/v1/chat/completions", req.path)
            val raw = req.body.readUtf8()
            val body = Json.parseToJsonElement(raw).jsonObject
            assertFalse(body.containsKey("reasoning_effort"))
            assertFalse(body.containsKey("thinking"))
            assertFalse(raw.contains("disabled"))
            assertFalse(raw.contains("\"none\""))
        }
    }
}
