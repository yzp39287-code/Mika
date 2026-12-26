package com.wangzan101.mika.ui

import com.wangzan101.mika.about.ui.Licenses
import com.wangzan101.mika.i18n.ResFileTexts
import com.wangzan101.mika.i18n.UiText
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * 许可页与 `licenses/THIRD_PARTY_NOTICES.md` 一一对应:标题非空、顺序一致、Mika 排第一、
 * 保留的 Apache-2.0 / BSD 条目许可证正确、说明文案填好了参数且没有占位。
 * 根因:个人版删掉 rootfs/PRoot/talloc/WebRTC/sherpa/Shizuku/Tailscale 等依赖,许可表随之裁到 20 项。
 */
class LicensesTest {
    @Before fun chinese() { UiText.source = ResFileTexts.chinese }
    @After fun reset() { UiText.source = null }

    /** 单元测试的工作目录是 app/;仓库根目录在上一级。 */
    private val notices = File("../licenses/THIRD_PARTY_NOTICES.md").takeIf { it.isFile } ?: File("licenses/THIRD_PARTY_NOTICES.md")

    private fun headings(): List<String> = notices.readLines().filter { it.startsWith("## ") }.map { it.removePrefix("## ").trim() }

    @Test
    fun everyNoticeEntryShown() {
        val headings = headings()
        assertTrue("notices has headings", headings.isNotEmpty())
        val shown = Licenses.ENTRIES.map { it.name }
        // 既要求每个标题都在许可页上,也要求许可页没有通知文件里没有的条目;顺序一致
        assertEquals(headings, shown)
        assertEquals("Mika", shown.first())
        assertEquals("重复条目", shown.size, shown.toSet().size)
        Licenses.ENTRIES.forEach { e ->
            assertTrue("blank name", e.name.isNotBlank())
            assertTrue("blank license for ${e.name}", e.license.isNotBlank())
        }
    }

    /** 保留的关键第三方组件许可证正确;已删功能带入的许可(PRoot/talloc/WebRTC/sherpa/Shizuku/Tailscale 等)不再出现。 */
    @Test
    fun retainedLicensesKeepTheirTerms() {
        val byName = Licenses.ENTRIES.associateBy { it.name }
        val apache = listOf(
            "Mika", "Apache Commons Compress", "Apache Commons Codec", "Apache Commons IO", "Apache Commons Lang",
            "SnakeYAML Engine", "Kotlin 标准库", "kotlinx.coroutines", "kotlinx.serialization", "OkHttp", "Okio",
            "AndroidX(含 Jetpack Compose)", "Guava ListenableFuture(由 AndroidX 库引入)", "Haze", "scrcpy", "Tink", "DataStore",
        )
        for (name in apache) assertEquals(name, "Apache-2.0", byName.getValue(name).license)
        assertEquals("BSD-3-Clause", byName.getValue("Protocol Buffers").license)
        assertEquals("BSD-2-Clause", byName.getValue("commonmark-java").license)
        assertEquals("BSD-3-Clause", byName.getValue("SQLCipher for Android").license)
        for (gone in listOf("PRoot", "talloc", "Alpine Linux", "XZ for Java", "WebRTC for Android", "sherpa-onnx", "Shizuku", "Tailscale", "Tesseract")) {
            assertNull("$gone 已随依赖删除", byName[gone])
        }
    }

    /** 说明都填好了参数(没有残留 %1$s 之类)且不是 TODO/待补一类的占位。 */
    @Test
    fun notesAreFilledInWithoutPlaceholders() {
        val placeholder = Regex("TODO|TBD|FIXME|placeholder|待补|待定|%\\d*\\$?[sd]")
        for (e in Licenses.ENTRIES) {
            assertTrue("empty note for ${e.name}", e.note.isNotBlank())
            assertFalse("placeholder in ${e.name}: ${e.note}", placeholder.containsMatchIn(e.note))
        }
    }

    /** 说明跟界面语言走,版本号、网址原样带上。 */
    @Test
    fun notesFollowUiLanguage() {
        UiText.source = ResFileTexts.english
        val byName = Licenses.ENTRIES.associateBy { it.name }
        assertEquals("Version 1.9.0. https://github.com/Kotlin/kotlinx.coroutines", byName.getValue("kotlinx.coroutines").note)
        assertTrue(byName.getValue("OkHttp").note.contains("4.12.0"))
        assertTrue(byName.getValue("OkHttp").note.contains("https://square.github.io/okhttp/"))
        assertTrue(byName.getValue("Mika").note.contains("Apache-2.0") || byName.getValue("Mika").note.contains("license"))
        assertTrue("英文界面下不应留中文", Licenses.ENTRIES.none { e -> e.note.any { it in '\u4e00'..'\u9fff' } })
    }

    /**
     * rootfs 随精简删除后不再有 `assets/runtime/packages.json` 和 `Licenses.runtimePackages`/`GPL_SOURCE_OFFER`。
     * 许可页只列打包进来的第三方组件;许可证原文仍在 assets/licenses 里。
     */
    @Test
    fun rootfsRuntimePackagesAreGone() {
        assertFalse("assets/runtime/packages.json 已随 rootfs 删除", File("src/main/assets/runtime/packages.json").exists())
        assertFalse("assets/runtime 目录已删除", File("src/main/assets/runtime").exists())
        val members = Licenses::class.java.declaredMethods.map { it.name.lowercase() } + Licenses::class.java.declaredFields.map { it.name.lowercase() }
        assertFalse("runtimePackages 已删除", members.any { it.contains("runtimepackage") })
        assertFalse("GPL_SOURCE_OFFER/RUNTIME_NOTE 已删除", members.any { it.contains("gpl") || it.contains("runtimenote") })
        assertTrue(File("src/main/assets/licenses/Apache-2.0.txt").isFile)
        assertTrue(File("src/main/assets/licenses/SQLCipher.txt").isFile)
    }
}
