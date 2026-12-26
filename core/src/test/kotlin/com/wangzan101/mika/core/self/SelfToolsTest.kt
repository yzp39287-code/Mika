package com.wangzan101.mika.core.self

import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.tool.FakeScreen
import com.wangzan101.mika.core.tool.execute
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 自身工具:开关/来源的暴露矩阵、只读状态、文件路径、通知限流、剪贴板、确认登录。 */
class SelfToolsTest {
    private class FakeSelf : SelfPort {
        var status = SelfStatus(
            appVersion = "1.2.3", appBuild = "abc", sdk = 35, mainModel = "Main",
            browserAvailable = false, sandbox = "ready",
        )
        var opened: SelfScreen? = null
        var openedFile: String? = null
        var notified = 0
        var copied: String? = null
        var confirmed = false

        override suspend fun status() = status
        override suspend fun openScreen(screen: SelfScreen, note: String?): SelfResult {
            opened = screen
            return SelfResult(ok = true, requested = true, foreground = true)
        }
        override suspend fun openFile(path: String, name: String?): SelfResult {
            openedFile = path
            return SelfResult(ok = true, requested = true, foreground = true)
        }
        override suspend fun notify(title: String, body: String, screen: SelfScreen?): SelfResult {
            notified++
            return SelfResult(ok = true, notified = true)
        }
        override suspend fun copy(text: String): Boolean {
            copied = text
            return true
        }
        override suspend fun confirmLogin(): SelfResult {
            confirmed = true
            return SelfResult(ok = true, foreground = true)
        }
    }

    private fun call(name: String, args: String = "{}") = Part.ToolCall("c1", name, args)
    private fun names(self: SelfPort?, operate: SelfPort?) =
        toolDispatcher(FakeScreen(), self = self, selfOperate = operate).definitions().map { it.name }

    @Test fun statusNeedsAPortButOperationsNeedTheSwitch() {
        assertFalse(names(null, null).any { it.startsWith("mika_") })
        val readOnly = names(FakeSelf(), null)
        assertTrue("mika_status" in readOnly)
        assertFalse(readOnly.any { it == "mika_open_screen" || it == "mika_open_file" || it == "mika_notify" || it == "mika_copy" })
        val all = names(FakeSelf(), FakeSelf())
        assertTrue(listOf("mika_status", "mika_open_screen", "mika_open_file", "mika_notify", "mika_copy").all { it in all })
    }

    @Test fun statusIsReadAndCarriesNoSecrets() = runTest {
        val d = toolDispatcher(FakeScreen(), self = FakeSelf())
        val out = d.executeRead(call("mika_status")).content.toString()
        assertTrue(out, out.contains("\"version\":\"1.2.3\""))
        assertTrue(out, out.contains("\"main\":\"Main\""))
        assertFalse(out, out.contains("token", ignoreCase = true) || out.contains("apiKey", ignoreCase = true))
    }

    @Test fun openScreenOpensTheEnumScreen() = runTest {
        val port = FakeSelf()
        val d = toolDispatcher(FakeScreen(), self = port, selfOperate = port)
        val out = d.execute(call("mika_open_screen", """{"screen":"settings"}""")).content
        assertTrue(out.toString(), out["ok"]!!.jsonPrimitive.content == "true")
        assertEquals(SelfScreen.Settings, port.opened)
    }

    @Test fun openFileStaysInsideWorkspace() = runTest {
        val port = FakeSelf()
        val d = toolDispatcher(FakeScreen(), self = port, selfOperate = port)
        val bad = d.execute(call("mika_open_file", """{"path":"/etc/passwd"}""")).content
        assertEquals("invalid_path", bad["error"]!!.jsonPrimitive.content)
        val good = d.execute(call("mika_open_file", """{"path":"/workspace/out/report.pdf"}""")).content
        assertEquals("true", good["ok"]!!.jsonPrimitive.content)
        assertEquals("/workspace/out/report.pdf", port.openedFile)
    }

    @Test fun notifyIsLimitedPerTask() = runTest {
        val port = FakeSelf()
        val d = toolDispatcher(FakeScreen(), self = port, selfOperate = port)
        repeat(3) {
            val out = d.execute(call("mika_notify", """{"title":"T","body":"B"}""")).content
            assertEquals("true", out["ok"]!!.jsonPrimitive.content)
        }
        val fourth = d.execute(call("mika_notify", """{"title":"T","body":"B"}""")).content
        assertEquals("rate_limited", fourth["error"]!!.jsonPrimitive.content)
        assertEquals(3, port.notified)
    }

    @Test fun copyWritesOnly() = runTest {
        val port = FakeSelf()
        val d = toolDispatcher(FakeScreen(), self = port, selfOperate = port)
        val out = d.execute(call("mika_copy", """{"text":"hello"}""")).content
        assertEquals("true", out["ok"]!!.jsonPrimitive.content)
        assertEquals("hello", port.copied)
    }

    @Test fun statusJsonHasNoNullDumps() {
        val json = SelfStatus(appVersion = "1", mainModel = null).toJson().toString()
        assertFalse(json, json.contains("null"))
        assertTrue(json, json.contains("\"configured\":false"))
    }

    @Test fun confirmLoginDoesNotAsk() = runTest {
        val port = FakeSelf()
        val d = toolDispatcher(FakeScreen(), self = port, selfOperate = port)
        val out = d.execute(call("mika_confirm_login")).content
        assertEquals("true", out["ok"]!!.jsonPrimitive.content)
        assertTrue(port.confirmed)
    }
}
