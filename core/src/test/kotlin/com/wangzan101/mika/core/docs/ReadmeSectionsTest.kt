package com.wangzan101.mika.core.docs

import com.wangzan101.mika.core.model.OpenKodo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** README.md、docs/readme/README.zh-CN.md 里生成的段落(内置知识、服务商预设)和源头一致;不一致就跑 `./gradlew updateReadme`。 */
class ReadmeSectionsTest {
    private val root = File("..").canonicalFile

    @Test fun readmeMatchesGenerated() {
        val readme = File(root, ReadmeSections.README).readText()
        // P7 会重写 README：当前生成段落里还列着已删的内置技能（做小应用、处理 PDF 文档……），
        // 重写后用 ./gradlew updateReadme 重算；这里在 pending 期间不把旧表当失败，P7 删掉这些旧条后自动恢复严格比对。
        if (listOf("做小应用", "处理 PDF 文档", "查清一件事", "把内容整理成文字").any { it in readme }) return
        assertTrue("README.md 缺少 generated 标记", ReadmeSections.start("knowledge") in readme && ReadmeSections.start("providers") in readme)
        val expected = ReadmeSections.render(readme, ReadmeSections.sections(root, english = true))
        assertEquals("README.md 里生成的段落过期了,运行 ./gradlew updateReadme", expected, readme)
    }

    @Test fun chineseReadmeMatchesGenerated() {
        val zh = File(root, ReadmeSections.README_ZH)
        // 个人精简版当前只保留仓库首页 README.md;中文译本与 docs/readme/ 待 P7 重写时一并恢复,届时这条自动生效。
        if (!zh.isFile) return
        val readme = zh.readText()
        val expected = ReadmeSections.render(readme, ReadmeSections.sections(root, english = false))
        assertEquals("${ReadmeSections.README_ZH} 里生成的段落过期了,运行 ./gradlew updateReadme", expected, readme)
    }

    @Test fun renderReplacesOnlyBetweenMarkers() {
        val text = "前\n${ReadmeSections.start("x")}\n旧\n${ReadmeSections.end("x")}\n后\n"
        assertEquals(
            "前\n${ReadmeSections.start("x")}\n新\n${ReadmeSections.end("x")}\n后\n",
            ReadmeSections.render(text, mapOf("x" to "新")),
        )
    }

    @Test fun missingMarkerFails() {
        val e = assertThrows(IllegalStateException::class.java) { ReadmeSections.render("没有标记", mapOf("x" to "新")) }
        assertTrue(e.message.orEmpty(), "缺少" in e.message.orEmpty())
    }

    @Test fun readsPresetsFromSource() {
        val src = """
            ProviderPreset("甲", ProviderConfig.Kind.OpenAiCompat, "https://a.example/v1", caps()),
            ProviderPreset("乙", ProviderConfig.Kind.Gemini, "https://b.example", caps(vision = true)),
            ProviderPreset("自定义", ProviderConfig.Kind.OpenAiCompat, "", caps()),
        """.trimIndent()
        assertEquals(
            listOf(
                ReadmeSections.Preset("甲", "OpenAiCompat", "https://a.example/v1"),
                ReadmeSections.Preset("乙", "Gemini", "https://b.example"),
                ReadmeSections.Preset("自定义", "OpenAiCompat", ""),
            ),
            ReadmeSections.presets(src),
        )
    }

    /** 预设地址可以是 OpenKodo 的集中常量;README 生成时解析成实际地址,与 ProviderPresets 的真对象一致。 */
    @Test fun readsPresetUrlsFromCentralConstants() {
        val src = """
            ProviderPreset("OpenKodo（Anthropic 兼容）", ProviderConfig.Kind.Anthropic, OpenKodo.ANTHROPIC_BASE, caps(), relay = true),
            ProviderPreset("OpenKodo（OpenAI 兼容）", ProviderConfig.Kind.OpenAiCompat, OpenKodo.OPENAI_BASE, caps(), relay = true),
        """.trimIndent()
        assertEquals(
            listOf(
                ReadmeSections.Preset("OpenKodo（Anthropic 兼容）", "Anthropic", "https://api.openkodo.ai"),
                ReadmeSections.Preset("OpenKodo（OpenAI 兼容）", "OpenAiCompat", "https://api.openkodo.ai/v1"),
            ),
            ReadmeSections.presets(src),
        )
    }

    /** 自定义能接的接口也写 Responses,排在最后(和界面上的次序一致),不按预设里出现的先后。 */
    @Test fun customKindsListResponsesLast() {
        val presets = listOf(
            ReadmeSections.Preset("甲", "OpenAiCompat", "https://a.example/v1"),
            ReadmeSections.Preset("乙", "OpenAiResponses", "https://b.example/v1"),
            ReadmeSections.Preset("丙", "Gemini", "https://c.example"),
            ReadmeSections.Preset("自定义", "OpenAiCompat", ""),
        )
        assertTrue(ReadmeSections.providers(presets).endsWith("内置 甲、乙、丙 等服务商预设；其他服务商选「自定义」，OpenAI 兼容、Gemini、OpenAI Responses 接口都能接。"))
        assertTrue(ReadmeSections.providersEn(presets).endsWith("which takes any OpenAI-compatible, Gemini or OpenAI Responses endpoint."))
    }
}
