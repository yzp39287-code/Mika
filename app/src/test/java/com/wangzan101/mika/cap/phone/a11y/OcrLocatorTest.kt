package com.wangzan101.mika.cap.phone.a11y

import com.wangzan101.mika.core.screen.uistate.VisibleTextLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 无视觉模型时的本地 OCR 定位:只在识别出的文字行里按精确/包含匹配挑一条,标 source=ocr;没匹配不猜。 */
class OcrLocatorTest {
    private fun line(text: String, l: Int, t: Int, r: Int, b: Int, confidence: Float? = null) =
        VisibleTextLine(text, listOf(l, t, r, b), confidence)

    @Test fun exactLabelWinsAndCenterIsReturned() {
        val lines = listOf(
            line("设置", 100, 40, 160, 80),
            line("搜索", 10, 200, 60, 240),
            line("搜索设置", 300, 200, 420, 240),
        )
        val hit = OcrLocator.best(lines, "search icon at top right", "搜索")
        assertTrue(hit != null)
        assertEquals("ocr", hit!!.source)
        assertEquals("搜索", hit.text)
        assertEquals(35, hit.x)
        assertEquals(220, hit.y)
        assertTrue(hit.confident)
    }

    @Test fun containsMatchFindsButtonTextWhenOnlyDescriptionGiven() {
        val lines = listOf(line("发送消息", 50, 60, 150, 100))
        val hit = OcrLocator.best(lines, "send message button", null)
        assertTrue(hit != null)
        assertEquals("发送消息", hit!!.text)
        assertEquals(100, hit.x)
        assertEquals(80, hit.y)
    }

    @Test fun noMatchDoesNotFabricate() {
        val lines = listOf(line("设置", 0, 0, 20, 20))
        assertNull(OcrLocator.best(lines, "支付", "支付"))
        assertNull(OcrLocator.best(emptyList(), "设置", null))
        assertNull(OcrLocator.best(lines, "   ", null))
        assertNull(OcrLocator.best(listOf(VisibleTextLine("设置", listOf(1, 2))), "设置", null))
    }

    @Test fun lowConfidenceIsFlaggedNotTreatedAsFact() {
        val lines = listOf(line("确定", 0, 0, 40, 20, confidence = 0.2f))
        val hit = OcrLocator.best(lines, "confirm", "确定")
        assertTrue(hit != null)
        assertFalse(hit!!.confident)
        assertEquals("ocr", hit.source)
    }

    @Test fun highestScoreBeatsEarlierLine() {
        val lines = listOf(
            line("搜索历史", 0, 0, 40, 20),
            line("搜索", 100, 100, 140, 120),
        )
        val hit = OcrLocator.best(lines, "search", "搜索")
        assertEquals("搜索", hit!!.text)
        assertEquals(120, hit.x)
        assertEquals(110, hit.y)
    }
}
