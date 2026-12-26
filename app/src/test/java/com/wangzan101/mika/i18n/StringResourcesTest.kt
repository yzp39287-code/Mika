package com.wangzan101.mika.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 英文(默认)、简体和繁体三份界面文字要一一对上:同样的条目、同样的占位符(繁体对照简体);英文里不该留着没翻的中文。
 * 个人版只保留这三种界面语言(见 [AppLanguage]),不再检查其余 12 个语言目录。
 */
class StringResourcesTest {
    private val en = ResFileTexts.english
    private val zh = ResFileTexts.chinese
    private val hant = ResFileTexts.traditional

    /** 标了 translatable="false" 的条目只在默认文件里。 */
    private val fixed: Set<String> = ResFileTexts.resFiles("values").flatMap { f ->
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f).getElementsByTagName("string")
        (0 until nodes.length).map { nodes.item(it) as Element }.filter { it.getAttribute("translatable") == "false" }.map { it.getAttribute("name") }
    }.toSet()

    @Test
    fun everyStringHasBothLanguages() {
        assertEquals(en.strings.keys - fixed, zh.strings.keys)
        assertEquals(en.plurals.keys, zh.plurals.keys)
        assertTrue(en.strings.size > 300)
    }

    /** 一份资源目录里 string/plurals 的 name 不能重复(重复时合并会互相覆盖,测试里也会少看一条)。 */
    @Test
    fun noDuplicateNames() {
        for (folder in listOf("values", "values-zh", "values-b+zh+Hant")) {
            val seen = mutableMapOf<String, String>()
            for (f in ResFileTexts.resFiles(folder)) {
                val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f).getElementsByTagName("*")
                for (i in 0 until nodes.length) {
                    val e = nodes.item(i) as Element
                    if (e.tagName != "string" && e.tagName != "plurals") continue
                    val name = e.getAttribute("name")
                    val previous = seen.put(name, f.name)
                    assertTrue("$folder/$name 在 $previous 与 ${f.name} 里重名", previous == null)
                }
            }
        }
    }

    @Test
    fun placeholdersMatch() {
        // 日期两种语言取的字段不同(中文写月份数字,英文写月份名)
        for (name in zh.strings.keys - setOf("date_month_day", "date_year_month_day")) assertEquals(name, args(en.strings.getValue(name)), args(zh.strings.getValue(name)))
        for (name in zh.plurals.keys) {
            val expected = args(zh.plurals.getValue(name).getValue("other"))
            en.plurals.getValue(name).values.forEach { assertEquals(name, expected, args(it)) }
        }
    }

    @Test
    fun traditionalMatchesSimplified() {
        assertEquals(zh.strings.keys, hant.strings.keys)
        assertEquals(zh.plurals.keys, hant.plurals.keys)
        for (name in zh.strings.keys) assertEquals(name, args(zh.strings.getValue(name)), args(hant.strings.getValue(name)))
        for (name in zh.plurals.keys) {
            assertEquals(name, zh.plurals.getValue(name).keys, hant.plurals.getValue(name).keys)
            zh.plurals.getValue(name).forEach { (q, v) -> assertEquals("$name/$q", args(v), args(hant.plurals.getValue(name).getValue(q))) }
        }
    }

    /** 每种界面语言在资源里都有对应的文件夹,ui_locale 写的就是这种语言。 */
    @Test
    fun everyAppLanguageHasItsTexts() {
        val byLanguage = mapOf(
            AppLanguage.English to en,
            AppLanguage.SimplifiedChinese to zh,
            AppLanguage.TraditionalChinese to hant,
        )
        assertEquals(AppLanguage.entries.filter { it != AppLanguage.System }.toSet(), byLanguage.keys)
        for ((l, texts) in byLanguage) assertEquals(l.toString(), l.tag, texts.strings.getValue("ui_locale"))
    }

    /** 中文里挨着汉字的逗号、分号、冒号、问号、叹号、括号用全角;网址和地址模板(带 // 或 @ 的一截、http(s))照原样。 */
    @Test
    fun chineseUsesFullWidthPunctuation() {
        val han = "\\u4e00-\\u9fff"
        val halfNextToHan = Regex("[$han][,;:?!()]|[,;:?!()][$han]")
        val address = Regex("\\S*(//|@)\\S*|[A-Za-z]+\\([A-Za-z]+\\)")
        fun bad(texts: ResFileTexts) = (texts.strings + texts.plurals.flatMap { (k, forms) -> forms.map { (q, v) -> "$k/$q" to v } })
            .filter { (_, v) -> halfNextToHan.containsMatchIn(address.replace(v, " ")) }.keys
        assertEquals(emptySet<String>(), bad(zh))
        assertEquals(emptySet<String>(), bad(hant))
    }

    @Test
    fun englishHasNoChineseLeftOver() {
        val cjk = Regex("[\\u4e00-\\u9fff]")
        val left = en.strings.filter { (k, v) -> k !in fixed && cjk.containsMatchIn(v) }.keys +
            en.plurals.filter { (_, forms) -> forms.values.any(cjk::containsMatchIn) }.keys
        assertEquals(emptySet<String>(), left)
    }

    @Test
    fun languageFromTag() {
        // 单测里没有安卓的 ICU:补文字体系这一步换成假的,只认一个私用标签是繁体
        val likely = { tag: String -> if (tag == "zh-x-hant") "Hant" else "Hans" }
        fun of(tag: String?) = AppLanguage.fromTag(tag, likely)
        assertEquals(AppLanguage.System, of(null))
        assertEquals(AppLanguage.System, of(""))
        // 以前选「中文」存下的是 zh-Hans
        assertEquals(AppLanguage.SimplifiedChinese, of("zh-Hans"))
        assertEquals(AppLanguage.TraditionalChinese, of("zh-Hant"))
        assertEquals(AppLanguage.SimplifiedChinese, of("zh"))
        // 没写文字体系时按补出来的算
        assertEquals(AppLanguage.TraditionalChinese, of("zh-x-hant"))
        // 写了文字体系就按写的,不再补
        assertEquals(AppLanguage.SimplifiedChinese, AppLanguage.fromTag("zh-Hans") { "Hant" })
        assertEquals(AppLanguage.English, of("en"))
        assertEquals(AppLanguage.English, of("en-US"))
        // 已删除的界面语言和其他不支持的语言一律落回英文
        for (tag in listOf("ar", "ar-MA", "fa-IR", "ug", "ug-CN", "ug-Arab-CN", "ug-Latn", "ug-Latn-CN", "ja-JP", "ko-KR", "es-419", "pt-PT", "pt-BR", "ru-RU", "id-ID", "in-ID", "tr-TR", "vi-VN", "fr-FR")) {
            assertEquals(tag, AppLanguage.English, of(tag))
        }
    }

    @Test
    fun eachLanguageHasItsOwnTag() {
        for (l in AppLanguage.entries) assertEquals(l, AppLanguage.fromTag(l.tag) { "Hans" })
    }

    private fun args(s: String): Set<String> = Regex("%(\\d+\\$)?[sd]").findAll(s).map { it.value }.toSet()
}
