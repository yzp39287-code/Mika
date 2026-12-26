package com.wangzan101.mika.settings

import com.wangzan101.mika.core.model.OpenKodo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 服务商表精简后只列聊天:语音/视频/图片/搜索能力随功能删除,不再挂在表上。 */
class VendorsTest {
    @Test fun tablePointsAtRealChatPresets() {
        val labels = ProviderPresets.all.map { it.label }.toSet()
        for (v in Vendors.all) {
            v.presets.forEach { assertTrue("${v.id}: 没有预设 $it", it in labels) }
            assertTrue("${v.id}: 一样都做不了", v.abilities.isNotEmpty())
            assertEquals("${v.id}: 只保留聊天", listOf(Ability.Chat), v.abilities)
        }
        assertEquals("id 不能重复", Vendors.all.size, Vendors.all.map { it.id }.toSet().size)
    }

    @Test fun everyNonCustomPresetBelongsToOneVendor() {
        val local = setOf("Ollama", "LM Studio", ProviderPresets.custom.label)
        ProviderPresets.all.filter { it.label !in local }.forEach { p ->
            assertEquals("预设 ${p.label} 应恰好属于一家", 1, Vendors.all.count { p.label in it.presets })
        }
    }

    @Test fun openKodoIsOneRelayVendorWithBothPresets() {
        val vendor = Vendors.byId("openkodo")!!
        assertEquals("OpenKodo", vendor.name)
        // 默认顺序把 OpenAI 兼容放前面(UI 默认选它);ProviderPresets 里 Anthropic 在前只影响 forHost 并列
        assertEquals(listOf("OpenKodo（OpenAI 兼容）", "OpenKodo（Anthropic 兼容）"), vendor.presets)
        assertTrue(vendor.can(Ability.Chat))
        assertEquals(2, ProviderPresets.all.count { it.relay })
        assertEquals(vendor, Vendors.of(Provider("p", "OpenKodo", ProviderConfig.Kind.OpenAiCompat, OpenKodo.OPENAI_BASE)))
        assertEquals(vendor, Vendors.of(Provider("q", "OpenKodo", ProviderConfig.Kind.Anthropic, OpenKodo.ANTHROPIC_BASE)))
    }

    /** 图片/视频/语音/实时/搜索已随精简删除:没有任何服务商还能做它们。 */
    @Test fun removedAbilitiesAreNotOffered() {
        for (a in listOf(Ability.Image, Ability.Video, Ability.Listen, Ability.Speak, Ability.Realtime, Ability.Search)) {
            assertTrue("$a 已随功能删除", Vendors.offering(a).isEmpty())
        }
        val deepSeek = Vendors.byPreset("DeepSeek")!!
        assertTrue(deepSeek.can(Ability.Chat))
        assertTrue(deepSeek.sharesKey(Ability.Chat))
        assertFalse(deepSeek.sharesKey(Ability.Speak))
        assertFalse(deepSeek.can(Ability.Image))
    }
}
