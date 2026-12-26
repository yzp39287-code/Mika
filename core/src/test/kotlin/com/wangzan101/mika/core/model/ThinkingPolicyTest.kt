package com.wangzan101.mika.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThinkingPolicyTest {
    private val official = """{"error":{"code":2013,"message":"model \"MiniMax-M4\" requires adaptive thinking; thinking.type=\"disabled\" (including reasoning.effort=none) is not allowed (2013)"}}"""

    @Test fun explicitWhitelistMatchesOnlyTheDocumentedModels() {
        for (model in listOf(
            "MiniMax-M4", "minimax-m4", "minimax/MiniMax-M4", "MiniMax/MiniMax-M4",
            "MiniMax-M4-Highspeed", "minimax/minimax-m4-highspeed",
            "MiniMax-M3.1-Flash", "minimax/MiniMax-M3.1-Flash",
        )) {
            assertTrue(model, ThinkingPolicy.alwaysThinks(model))
            assertEquals(model, ThinkingPolicy.ALLOWED_EFFORTS, ThinkingPolicy.allowedEfforts(model))
        }
        // 只做精确匹配:前缀/子串/别的型号都不命中
        for (model in listOf(
            "MiniMax-M3", "MiniMax-M4.1", "MiniMax-M4-Highspeed-Extra", "foo-MiniMax-M4",
            "MiniMax-M3.1", "DeepSeek-V4", "gpt-6.2-sol", "minimax/minimax-m3",
        )) {
            assertFalse(model, ThinkingPolicy.alwaysThinks(model))
        }
    }

    @Test fun catalogEffortsWithoutNoneAlsoForceThinking() {
        assertTrue(ThinkingPolicy.alwaysThinks("some-strong-model", listOf("low", "high")))
        assertTrue(ThinkingPolicy.alwaysThinks("some-strong-model", listOf("minimal", "low", "max")))
        assertTrue(ThinkingPolicy.alwaysThinks("some-strong-model", listOf("LOW", "HIGH")))
        // 含 none/off/disabled 的目录声明没有禁止关闭;空列表/未知也不靠它判强制
        assertFalse(ThinkingPolicy.alwaysThinks("some-strong-model", listOf("none", "low", "high")))
        assertFalse(ThinkingPolicy.alwaysThinks("some-strong-model", listOf("off", "low")))
        assertFalse(ThinkingPolicy.alwaysThinks("some-strong-model", emptyList()))
        assertFalse(ThinkingPolicy.alwaysThinks("some-strong-model", null))
    }

    @Test fun sanitizeDropsOffAndUnknownValuesForForcedModels() {
        for (bad in listOf("none", "off", "disabled", "NONE", " disabled ", "minimal", "ultra", "", " ")) {
            assertNull("$bad", ThinkingPolicy.sanitizeEffort("MiniMax-M4", bad))
        }
        for (bad in listOf("none", "off", "disabled", "NONE", " disabled ", "minimal", "medium", "ultra", "", " ")) {
            assertNull("$bad", ThinkingPolicy.sanitizeEffort("custom-strong", bad, listOf("low", "high")))
        }
        for (good in listOf("low", "medium", "high", "xhigh", "max")) {
            assertEquals(good, ThinkingPolicy.sanitizeEffort("miniMax/MiniMax-M4", good))
            assertFalse(ThinkingPolicy.isBannedEffort("MiniMax-M4", good))
        }
        // 目录强制思考的模型只保留目录声明的档位(不含 none)
        assertEquals("low", ThinkingPolicy.sanitizeEffort("custom-strong", "low", listOf("low", "high")))
        assertEquals("high", ThinkingPolicy.sanitizeEffort("custom-strong", "HIGH", listOf("low", "high")))
        assertNull(ThinkingPolicy.sanitizeEffort("custom-strong", "medium", listOf("low", "high")))
        assertTrue(ThinkingPolicy.isBannedEffort("MiniMax-M4", "none"))
        assertTrue(ThinkingPolicy.isBannedEffort("MiniMax-M4", "minimal"))
        assertTrue(ThinkingPolicy.isBannedEffort("custom-strong", "none", listOf("low", "high")))
    }

    @Test fun nonForcedModelsKeepNone() {
        // DeepSeek、未登记且没有强制目录声明的模型:原样保留,不回归 none
        assertEquals("none", ThinkingPolicy.sanitizeEffort("DeepSeek-V4", "none"))
        assertEquals("none", ThinkingPolicy.sanitizeEffort("DeepSeek-V4", "none", listOf("none", "low", "high", "max")))
        assertEquals("none", ThinkingPolicy.sanitizeEffort("other-model", "none"))
        // 目录声明了非空档位却不含 none:算强制思考,不接受 none(与 sanitizeDropsOffAndUnknownValuesForForcedModels 同一规则)
        assertNull(ThinkingPolicy.sanitizeEffort("other-model", "none", listOf("low", "high")))
        assertFalse(ThinkingPolicy.alwaysThinks("DeepSeek-V4"))
        assertFalse(ThinkingPolicy.alwaysThinks("DeepSeek-V4", listOf("none", "low", "high", "max")))
        assertFalse(ThinkingPolicy.isBannedEffort("DeepSeek-V4", "none"))
        assertNull(ThinkingPolicy.allowedEfforts("DeepSeek-V4"))
    }

    @Test fun recognizerOnlyMatches2013OrAdaptiveThinkingRejections() {
        assertTrue(ThinkingPolicy.isAlwaysThinkingRejection(official))
        assertTrue(ThinkingPolicy.isAlwaysThinkingRejection(
            """{"type":"error","error":{"type":"invalid_request_error","message":"model \"MiniMax-M4\" requires adaptive thinking; thinking.type=\"disabled\" is not allowed (2013)"}}""",
        ))
        assertTrue(ThinkingPolicy.isAlwaysThinkingRejection(
            """{"error":{"code":"2013","message":"thinking.type=\"disabled\" is not allowed"}}""",
        ))
        assertTrue(ThinkingPolicy.isAlwaysThinkingRejection(
            """{"base_resp":{"status_code":2013,"status_msg":"must use adaptive thinking"}}""",
        ))
        assertTrue(ThinkingPolicy.isAlwaysThinkingRejection(
            """{"error":{"code":2013,"message":"Invalid value for 'reasoning_effort': 'none'"}}""",
        ))
        assertTrue(ThinkingPolicy.isAlwaysThinkingRejection(
            """{"error":{"code":2013,"message":"thinking_budget: 0 is not allowed"}}""",
        ))
        assertTrue(ThinkingPolicy.isAlwaysThinkingRejection("model requires adaptive thinking"))

        // 其它 400:普通参数错误、只有 2013 数字但不是错误码、别的 code、无关的 thinking 字样都不算
        assertFalse(ThinkingPolicy.isAlwaysThinkingRejection("""{"error":{"param":"temperature","message":"invalid temperature"}}"""))
        assertFalse(ThinkingPolicy.isAlwaysThinkingRejection("""{"error":{"code":2013,"message":"invalid request"}}"""))
        assertFalse(ThinkingPolicy.isAlwaysThinkingRejection("""{"error":{"code":1001,"message":"thinking.type=\"disabled\" is not allowed"}}"""))
        assertFalse(ThinkingPolicy.isAlwaysThinkingRejection("""{"error":{"code":400,"message":"thinking budget is not supported"}}"""))
        assertFalse(ThinkingPolicy.isAlwaysThinkingRejection("""{"error":{"code":400,"message":"max_tokens must be 2013"}}"""))
        // 2013 + 普通档位不支持:留给 ReasoningEffortRejected,不能误判成“强制思考、不能关闭”
        assertFalse(ThinkingPolicy.isAlwaysThinkingRejection(
            """{"error":{"code":2013,"param":"reasoning.effort","message":"Unsupported effort: high"}}""",
        ))
        assertFalse(ThinkingPolicy.isAlwaysThinkingRejection("""{"error":{"message":"this model does not require adaptive thinking"}}"""))
        assertFalse(ThinkingPolicy.isAlwaysThinkingRejection(""))
    }

    @Test fun samplingOverridesAreForbiddenForMiniMaxWhitelist() {
        assertTrue(ThinkingPolicy.forbidsSamplingOverrides("MiniMax-M4"))
        assertTrue(ThinkingPolicy.forbidsSamplingOverrides("minimax/MiniMax-M4-Highspeed"))
        assertFalse(ThinkingPolicy.forbidsSamplingOverrides("MiniMax-M3"))
        assertFalse(ThinkingPolicy.forbidsSamplingOverrides("DeepSeek-V4"))
    }
}
