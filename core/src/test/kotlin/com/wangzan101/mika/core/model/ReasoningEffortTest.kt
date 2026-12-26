package com.wangzan101.mika.core.model

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class ReasoningEffortTest {
    private val caps = Capabilities(toolCalls = true, vision = true, contextTokens = 100_000, reasoning = true)
    private val user = listOf(Message(Role.User, listOf(Part.Text("hi")), Author.User))
    private fun done() = MockResponse().setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\",\"output\":[]}}\n\n")

    @Test fun apiAndChatGptRequestsOnlySetEffortWhenChosen() = runTest {
        MockWebServer().use { server ->
            server.start()
            for (plan in listOf(false, true)) for (effort in listOf(null, "low", "xhigh")) {
                server.enqueue(done())
                ResponsesModel(server.url("/v1").toString(), BearerToken.fixed("test-key"), "test-model", caps,
                    OkHttpClient(), chatGptPlan = plan, reasoningEffort = effort).complete("", user, emptyList())
                val body = Json.parseToJsonElement(server.takeRequest(5, TimeUnit.SECONDS)!!.body.readUtf8()).jsonObject
                if (effort == null) assertFalse(body.containsKey("reasoning"))
                else assertEquals(effort, body["reasoning"]!!.jsonObject["effort"]!!.jsonPrimitive.content)
            }
        }
    }

    @Test fun includeFallbackPreservesChosenEffort() = runTest {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"param":"include","message":"unsupported include"}}"""))
            server.enqueue(done())
            ResponsesModel(server.url("/v1").toString(), BearerToken.fixed("k"), "m", caps, OkHttpClient(), reasoningEffort = "high")
                .complete("", user, emptyList())
            repeat(2) { i ->
                val body = Json.parseToJsonElement(server.takeRequest(5, TimeUnit.SECONDS)!!.body.readUtf8()).jsonObject
                assertEquals("high", body["reasoning"]!!.jsonObject["effort"]!!.jsonPrimitive.content)
                assertEquals(i == 0, body.containsKey("include"))
            }
        }
    }

    @Test fun rejectedEffortIsReportedWithoutSilentDowngrade() = runTest {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"param":"reasoning.effort","message":"Unsupported effort: high"}}"""))
            try {
                ResponsesModel(server.url("/v1").toString(), BearerToken.fixed("k"), "m", caps, OkHttpClient(), reasoningEffort = "high")
                    .complete("", user, emptyList())
                fail("Expected an unsupported-effort error")
            } catch (e: ModelError.ReasoningEffortRejected) { assertTrue(e.detail.contains("Unsupported effort")) }
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun rejectedUltraKeepsTheServerDetailAndDoesNotBlameTheEndpoint() = runTest {
        MockWebServer().use { server ->
            server.start()
            val detail = "Invalid value: 'ultra'. Supported values are: 'none', 'minimal', 'low', 'medium', 'high', 'xhigh', and 'max'."
            server.enqueue(MockResponse().setResponseCode(400).setBody(
                """{"error":{"type":"invalid_request_error","param":"reasoning.effort","message":"$detail"}}""",
            ))
            try {
                ResponsesModel(server.url("/v1").toString(), BearerToken.fixed("k"), "m", caps, OkHttpClient(), chatGptPlan = true,
                    reasoningEffort = "ultra").complete("", user, emptyList())
                fail("Expected a rejected-effort error")
            } catch (e: ModelError.ReasoningEffortRejected) {
                assertEquals(detail, e.detail)
            }
        }
    }

    /** 2013 / requires adaptive thinking 映射成专用错误;其它 400 和普通的档位拒绝不能被抢走。 */
    @Test fun alwaysThinkingRejectionIsMappedDistinctly() {
        val official = """{"error":{"code":2013,"message":"model \"MiniMax-M4\" requires adaptive thinking; thinking.type=\"disabled\" (including reasoning.effort=none) is not allowed (2013)"}}"""
        val mapped = ModelHttp.openAiError(400, null, official, "MiniMax-M4")
        assertTrue("$mapped", mapped is ModelError.AlwaysThinkingRequired)
        assertTrue((mapped as ModelError.AlwaysThinkingRequired).detail.contains("requires adaptive thinking"))
        assertTrue(ModelHttp.openAiError(400, null,
            """{"type":"error","error":{"type":"invalid_request_error","message":"model \"MiniMax-M4\" requires adaptive thinking; thinking.type=\"disabled\" is not allowed (2013)"}}""",
            "MiniMax-M4") is ModelError.AlwaysThinkingRequired)

        // 只有 2013 数字、没有在说关闭思考的 400 不是这种错误
        val unrelated = ModelHttp.openAiError(400, null, """{"error":{"code":2013,"message":"invalid request"}}""", "MiniMax-M4")
        assertFalse("$unrelated", unrelated is ModelError.AlwaysThinkingRequired)
        val generic = ModelHttp.openAiError(400, null, """{"error":{"message":"invalid temperature"}}""", "MiniMax-M4")
        assertFalse("$generic", generic is ModelError.AlwaysThinkingRequired)
        // 已有的思考强度参数拒绝照旧
        val effort = ModelHttp.openAiError(400, null, """{"error":{"param":"reasoning.effort","message":"Unsupported effort: high"}}""", "m")
        assertTrue("$effort", effort is ModelError.ReasoningEffortRejected)
    }

    @Test fun catalogRetainsLevelsAndDistinguishesAbsentFromEmptyMetadata() = runTest {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody("""{"models":[
                {"slug":"a","supported_reasoning_levels":[{"effort":"high"},"low",{"effort":"high"},{"effort":"future"},{"effort":3},{},3," "]},
                {"slug":"b","supported_reasoning_levels":[]},
                {"slug":"c"},
                {"slug":"d","capabilities":{"reasoning":{"supported":true,"effort":["low","high"]}}}
            ]}"""))
            val models = (ModelCatalog(OkHttpClient()).openAiCompat(server.url("/").toString(), null) as ModelListResult.Ok).models
            assertEquals(listOf("high", "low", "future"), models[0].reasoningEfforts)
            assertEquals(emptyList<String>(), models[1].reasoningEfforts)
            assertNull(models[2].reasoningEfforts)
            assertEquals(listOf("low", "high"), models[3].reasoningEfforts)
        }
    }

    // DeepSeek 的 /models 把档位写在 effort.supported_levels(#563)
    @Test fun catalogReadsDeepSeekEffortLevels() = runTest {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody("""{"object":"list","data":[
                {"id":"deepseek-flash","name":"DeepSeek-V4.1-Flash","effort":{"supported_levels":["low","high","max","high",3," "],"default_level":"high"}},
                {"id":"e","effort":{"supported_levels":[]}},
                {"id":"f","effort":"high"},
                {"id":"g","effort":{"default_level":"high"}}
            ]}"""))
            val models = (ModelCatalog(OkHttpClient()).openAiCompat(server.url("/").toString(), null) as ModelListResult.Ok).models
            assertEquals(listOf("low", "high", "max"), models[0].reasoningEfforts)
            assertEquals(true, models[0].reasoning)
            assertEquals(emptyList<String>(), models[1].reasoningEfforts)
            // 不是这种写法的不当成档位
            assertNull(models[2].reasoningEfforts)
            assertNull(models[3].reasoningEfforts)
        }
    }
}
