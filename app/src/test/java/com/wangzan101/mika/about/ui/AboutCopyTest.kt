package com.wangzan101.mika.about.ui

import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.i18n.ResFileTexts
import com.wangzan101.mika.i18n.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 关于页精简后只留版本/构建、反馈、仓库、指南、诊断、许可这些文案(更新/群二维码/Star 已随功能删除)。 */
class AboutCopyTest {
    @get:Rule val texts = ChineseTexts()

    @Test
    fun versionAndBuildFollowTheUiLanguage() {
        assertEquals("版本 0.1.0", AboutCopy.version("0.1.0"))
        assertEquals("构建 48", AboutCopy.buildLabel("48"))
        val previous = UiText.source
        try {
            UiText.source = ResFileTexts.english
            assertEquals("Version 1.2.3", AboutCopy.version("1.2.3"))
            assertEquals("Build 48", AboutCopy.buildLabel("48"))
        } finally {
            UiText.source = previous
        }
    }

    @Test
    fun retainedLinksAndNotesUseTheChineseCopy() {
        assertEquals("反馈问题", AboutCopy.FEEDBACK)
        assertEquals("开源仓库", AboutCopy.REPO)
        assertEquals("使用说明", AboutCopy.GUIDE)
        assertEquals("复制诊断信息", AboutCopy.DIAGNOSTICS)
        assertEquals("Apache-2.0 开源许可", AboutCopy.LICENSE_LINK)
        assertEquals("Beta", AboutCopy.BETA)
        assertTrue(AboutCopy.TAGLINE.isNotBlank())
        assertTrue(AboutCopy.AUTHOR.contains("王赞"))
        assertTrue(AboutCopy.DATA_NOTE.contains("没有自己的服务器"))
        assertFalse(AboutCopy.DIAGNOSTICS_SUB.isBlank())
    }
}
