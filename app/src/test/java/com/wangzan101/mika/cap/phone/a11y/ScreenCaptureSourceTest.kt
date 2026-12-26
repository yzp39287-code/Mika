package com.wangzan101.mika.cap.phone.a11y

import com.wangzan101.mika.privacy.PrivacySession
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 屏幕视觉兜底的通道顺序与降级:策略是纯函数,降级用 [firstCapture] 的泛型假通道验证
 * "先 T0/T1,T2 需同意,T3 默认关,安全页与隐私对话直接交还用户",不碰安卓图形对象。
 */
class ScreenCaptureSourceTest {
    @Test fun treeComesFirstAndSkipsCapture() = runTest {
        var called = 0
        val source = ScreenCaptureSource(
            mainScreenshot = { called++; null },
            projection = { called++; null },
        )
        val out = source.capture(CaptureProbe(treeAdequate = true, projectionConsented = true))
        assertEquals(CaptureLevel.Tree, out.level)
        assertEquals("tree", out.source)
        assertNull(out.bitmap)
        assertNull(out.failure)
        assertEquals(0, called)
        assertEquals(
            listOf(CaptureLevel.Tree, CaptureLevel.MainScreenshot, CaptureLevel.MediaProjection, CaptureLevel.Handoff),
            CapturePolicy.plan(CaptureProbe(treeAdequate = true, projectionConsented = true)),
        )
    }

    @Test fun virtualFrameBeatsMainScreenshotAndProjectionWhenAvailable() = runTest {
        val calls = mutableListOf<CaptureLevel>()
        val hit = firstCapture(
            CapturePolicy.plan(CaptureProbe(virtualFrameReady = true, projectionConsented = true)),
        ) { level -> calls += level; level.name }
        assertEquals(CaptureLevel.VirtualDisplayFrame, hit?.first)
        assertEquals("VirtualDisplayFrame", hit?.second)
        assertEquals(listOf(CaptureLevel.VirtualDisplayFrame), calls)
    }

    @Test fun fallsBackToSingleFrameProjectionOnlyWhenConsented() = runTest {
        val noConsent = firstCapture(CapturePolicy.plan(CaptureProbe(projectionConsented = false))) { level ->
            level.name.takeIf { level == CaptureLevel.MediaProjection }
        }
        assertNull(noConsent)
        assertEquals(
            listOf(CaptureLevel.MainScreenshot, CaptureLevel.Handoff),
            CapturePolicy.plan(CaptureProbe(projectionConsented = false)),
        )
        val allowed = firstCapture(
            CapturePolicy.plan(CaptureProbe(projectionConsented = true)),
        ) { level -> level.name.takeIf { level == CaptureLevel.MediaProjection } }
        assertEquals(CaptureLevel.MediaProjection, allowed?.first)
        assertEquals("media_projection", CapturePolicy.sourceTag(allowed!!.first))
    }

    @Test fun shellIsLastAndOffByDefault() = runTest {
        assertEquals(
            listOf(CaptureLevel.MainScreenshot, CaptureLevel.Handoff),
            CapturePolicy.plan(CaptureProbe()),
        )
        val withShell = firstCapture(
            CapturePolicy.plan(CaptureProbe(shellAllowed = true)),
        ) { level -> level.name.takeIf { level == CaptureLevel.Shell } }
        assertEquals(CaptureLevel.Shell, withShell?.first)
        assertEquals("shell", CapturePolicy.sourceTag(withShell!!.first))
        // 默认不给 shell:即使给了 shell 通道,probe 没开也轮不到它
        val source = ScreenCaptureSource(mainScreenshot = { null }, projection = { null }, shell = { null })
        assertEquals(CaptureLevel.Handoff, source.capture(CaptureProbe()).level)
        assertEquals(CaptureLevel.Handoff, source.capture(CaptureProbe(shellAllowed = true)).level)
    }

    @Test fun secureWindowHandsBackWithoutTryingAnyChannel() = runTest {
        var called = 0
        val source = ScreenCaptureSource(
            mainScreenshot = { called++; null },
            projection = { called++; null },
            shell = { called++; null },
        )
        val out = source.capture(CaptureProbe(secureWindow = true, projectionConsented = true, shellAllowed = true))
        assertEquals(CaptureLevel.Handoff, out.level)
        assertEquals(CapturePolicy.FAIL_SECURE, out.failure)
        assertEquals(listOf(CaptureLevel.Handoff), CapturePolicy.plan(CaptureProbe(secureWindow = true)))
        assertEquals(0, called)
    }

    @Test fun privacySessionBlocksEveryChannel() = runTest {
        var called = 0
        val diagnostics = mutableListOf<String>()
        val source = ScreenCaptureSource(
            mainScreenshot = { called++; null },
            projection = { called++; null },
            onDiagnostic = { diagnostics += it },
        )
        PrivacySession.activate(ByteArray(32) { 1 })
        try {
            val out = source.capture(CaptureProbe(projectionConsented = true))
            assertFalse(out.ok)
            assertEquals(CapturePolicy.FAIL_PRIVACY, out.failure)
            assertEquals(0, called)
            assertTrue(diagnostics.single().contains("failure=privacy_active"))
        } finally {
            PrivacySession.deactivate()
        }
    }

    @Test fun aFailingChannelFallsThroughAndDoesNotRetrySameLevel() = runTest {
        val calls = mutableListOf<CaptureLevel>()
        val hit = firstCapture(
            CapturePolicy.plan(CaptureProbe(projectionConsented = true, shellAllowed = true)),
        ) { level ->
            calls += level
            when (level) {
                CaptureLevel.MainScreenshot -> throw IllegalStateException("no screenshot")
                CaptureLevel.MediaProjection -> null
                CaptureLevel.Shell -> "frame"
                else -> null
            }
        }
        assertEquals(CaptureLevel.Shell, hit?.first)
        assertEquals("frame", hit?.second)
        // 主屏截图异常 → 跳过(不重试),MediaProjection 无画面 → 继续,最后 shell
        assertEquals(
            listOf(CaptureLevel.MainScreenshot, CaptureLevel.MediaProjection, CaptureLevel.Shell),
            calls,
        )
    }

    @Test fun diagnosticsCarryOnlySourceElapsedAndFailureCode() = runTest {
        val diagnostics = mutableListOf<String>()
        val source = ScreenCaptureSource(
            mainScreenshot = { null }, projection = { null }, onDiagnostic = { diagnostics += it },
            clock = object : () -> Long {
                private var t = 1000L
                override fun invoke(): Long { t += 25L; return t }
            },
        )
        val out = source.capture(CaptureProbe(projectionConsented = true))
        assertFalse(out.ok)
        assertEquals(CaptureLevel.Handoff, out.level)
        assertEquals("screen_capture_source=handoff elapsed_ms=25 failure=unavailable", diagnostics.single())
    }

    @Test fun sourceTagsAreStableDiagnosticCodes() {
        assertEquals("tree", CapturePolicy.sourceTag(CaptureLevel.Tree))
        assertEquals("virtual_display", CapturePolicy.sourceTag(CaptureLevel.VirtualDisplayFrame))
        assertEquals("accessibility_screenshot", CapturePolicy.sourceTag(CaptureLevel.MainScreenshot))
        assertEquals("media_projection", CapturePolicy.sourceTag(CaptureLevel.MediaProjection))
        assertEquals("shell", CapturePolicy.sourceTag(CaptureLevel.Shell))
        assertEquals("handoff", CapturePolicy.sourceTag(CaptureLevel.Handoff))
    }
}
