package com.wangzan101.mika.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * 「本对话主模型」面板(`chat_model_*`)、「模型组」页面(`models_group*`)和备援模型(`main_fallback_*`)的文案,
 * 在简体中文和繁体中文里都要有译文:条目数和占位符都对得上、内容却是英文原文的时候,[StringResourcesTest] 查不出来。
 * 个人版只保留 en / zh / zh-Hant 三种界面语言,其余语言目录已删除。
 */
class ModelPickerTranslationTest {
    private val prefixes = listOf("chat_model_", "models_group", "main_fallback_")

    private val others = listOf(
        "values-zh" to Locale.SIMPLIFIED_CHINESE,
        "values-b+zh+Hant" to Locale.TRADITIONAL_CHINESE,
    )

    private val en = ResFileTexts.english

    @Test
    fun modelPickerTextsAreTranslatedEverywhere() {
        val names = en.strings.keys.filter { name -> prefixes.any { name.startsWith(it) } }
        assertTrue(names.size > 40)
        val leftInEnglish = others.flatMap { (folder, locale) ->
            val texts = ResFileTexts(folder, locale)
            names.filter { name -> texts.strings[name] == en.strings[name] }
                .map { name -> "$folder/$name" }
        }
        assertEquals(emptyList<String>(), leftInEnglish)
    }
}
