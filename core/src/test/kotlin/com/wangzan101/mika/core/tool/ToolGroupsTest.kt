package com.wangzan101.mika.core.tool

import com.wangzan101.mika.core.agent.AgentLoop
import com.wangzan101.mika.core.agent.SystemPrompt
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.cap.phonedata.PhoneDataPort
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.ToolSpec
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.run.Attendance
import com.wangzan101.mika.core.run.RunId
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.run.RunProvenance
import com.wangzan101.mika.core.run.RunSpec
import com.wangzan101.mika.core.testing.fakeModel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 工具分两层:一直都在的通用工具加各组的入口(短说明),第一次用到一组时展开整组(全文)并留到任务结束;
 * 顺序固定,展开只改从那一组起的部分;开局按上一轮用过的组预先展开。
 * 个人精简版只有手机(phone)与手机数据(phonedata)两组收着;只读日历不收,一直在。
 */
class ToolGroupsTest {
    private var seq = 0
    private fun call(name: String, args: String = "{}") = Part.ToolCall("g${++seq}", name, args)
    private val phoneData = object : PhoneDataPort {
        override suspend fun read(kind: String, args: JsonObject): JsonObject = buildJsonObject { put("ok", true) }
        override suspend fun write(kind: String, args: JsonObject): JsonObject = buildJsonObject { put("ok", true) }
    }
    private fun all() = toolDispatcher(FakeScreen(), phoneData = phoneData, workspace = { "w" })
    private fun names(specs: List<ToolSpec>) = specs.map { it.name }

    /** 只聊天时发给模型的:通用工具(接管、报障碍、回看画面、一次多步不在内)加各组的入口;日历不收,一直在。 */
    private val chatOnly = listOf(
        "wait", "ask_user", "request_confirmation", "end_not_done", "calendar_read",
        "phone_system_command", "phone_list_apps", "phone_launch_app", "phone_take_user_app", "phone_set_alarm", "phone_set_timer",
        "phone_data_read",
    )

    @Test fun chatOnlyGetsBaseAndEntries() {
        val d = all()
        assertEquals(chatOnly, names(d.offeredNow()))
        assertEquals(emptySet<String>(), d.expanded)
        // 入口收着时用短说明,参数和全文一样
        val now = d.offeredNow().associateBy { it.name }
        val full = d.definitions().associateBy { it.name }
        for (e in listOf("phone_launch_app", "phone_list_apps", "phone_set_alarm", "phone_set_timer", "phone_take_user_app", "phone_system_command", "phone_data_read")) {
            assertEquals(Prompts.entry(e), now.getValue(e).description)
            assertEquals(full.getValue(e).parametersJsonSchema, now.getValue(e).parametersJsonSchema)
            assertTrue(e, now.getValue(e).description.length < full.getValue(e).description.length)
        }
        // 全部工具(每组都展开)一个不少
        assertTrue(names(d.definitions()).containsAll(listOf("phone_tap", "phone_observe", "phone_data_read", "phone_data_write", "calendar_read", "hand_to_user", "handle_obstacle", "view_past_screens")))
    }

    /**
     * 不靠屏幕也能用的工具,收着时模型也得知道有它:要么自己是入口,要么在发给模型的入口说明或系统提示词里点了名。
     * 要读屏、要先打开 App 才有用的工具不在此列,入口说明会说「带出操作屏幕的工具」。
     */
    @Test fun offScreenToolsAreNamedWhileTheirGroupIsFolded() {
        val d = all()
        val now = d.offeredNow()
        val shown = names(now).toSet()
        val folded = (now.map { it.description } + d.promptSections(now)).joinToString("\n")
        val unnamed = d.definitions().map { it.name }
            .filter { it !in shown && d.offScreen(it) && !Regex("\\b$it\\b").containsMatchIn(folded) }
        assertEquals(emptyList<String>(), unnamed)
        // 手机自己的 shell 收着时也在
        assertTrue("phone_system_command" in shown)
    }

    @Test fun entryCallExpandsItsGroup() = runTest {
        val d = all()
        val r = d.execute(call("phone_launch_app", """{"package":"com.x"}""")).content
        assertTrue("phone" in r["moreTools"]!!.jsonPrimitive.content)
        assertEquals(setOf("phone"), d.expanded)
        val now = d.offeredNow()
        // 整组和有屏时才有的通用工具都来了,入口换回全文
        assertTrue(names(now).containsAll(listOf("phone_observe", "phone_tap", "hand_to_user", "handle_obstacle", "view_past_screens")))
        assertEquals(d.definitions().single { it.name == "phone_launch_app" }, now.single { it.name == "phone_launch_app" })
        // 手机数据还收着
        assertFalse("phone_data_write" in names(now))
        assertEquals(Prompts.entry("phone_data_read"), now.single { it.name == "phone_data_read" }.description)
        // 第二次调用不再说
        assertNull(d.execute(call("phone_launch_app", """{"package":"com.x"}""")).content["moreTools"])
        assertEquals(setOf("phone"), d.used)
    }

    @Test fun readersAloneDoNotExpand() = runTest {
        val d = all()
        d.execute(call("phone_list_apps"))
        // 设闹钟、计时器单用就够:不展开手机一组
        d.execute(call("phone_set_alarm", """{"hour":9,"minute":40}"""))
        d.execute(call("phone_set_timer", """{"seconds":600}"""))
        // phone_data_read 是手机数据一组的入口,调用会展开该组,不在此列(见 entryCallExpandsItsGroup)
        assertEquals(emptySet<String>(), d.expanded)
        assertEquals(emptySet<String>(), d.used)
        assertEquals(chatOnly, names(d.offeredNow()))
    }

    @Test fun collapsedToolCalledFromMemoryRunsAndExpands() = runTest {
        val d = all()
        // 模型没看到 phone_observe(手机一组收着),凭记忆调了:照常执行,手机一组展开
        val r = d.execute(call("phone_observe")).content
        assertEquals("true", r["ok"]!!.jsonPrimitive.content)
        assertTrue(r["moreTools"] != null)
        assertEquals(setOf("phone"), d.expanded)
        // 参数不对也展开:下一次看得到全文再改
        val w = d.execute(call("phone_data_write", """{"bogus":1}""")).content
        assertEquals("false", w["ok"]!!.jsonPrimitive.content)
        assertTrue(w["moreTools"] != null)
        assertEquals(setOf("phone", "phonedata"), d.expanded)
    }

    @Test fun orderIsFixedAndExpandingOnlyChangesFromItsGroup() = runTest {
        val d = all()
        val collapsed = d.offeredNow()
        d.execute(call("phone_data_read", """{"kind":"system_setting"}"""))
        val data = d.offeredNow()
        d.execute(call("phone_launch_app", """{"package":"com.x"}"""))
        val both = d.offeredNow()
        // 一直都在的那几个始终在最前面、逐字不变
        val base = collapsed.takeWhile { it.name !in setOf("phone_system_command", "phone_list_apps", "phone_launch_app") }
        for (l in listOf(data, both)) assertEquals(base, l.take(base.size))
        // 先开手机数据再开手机,和反过来一样:顺序只看组,不看展开的先后
        assertEquals(both, toolDispatcher(FakeScreen(), phoneData = phoneData, workspace = { "w" }).also {
            it.expand("phone"); it.expand("phonedata")
        }.offeredNow())
        // 每组都展开了:就是全部的工具(顺序按组)
        assertEquals(d.definitions().map { it.name }.toSet(), names(both).toSet())
        assertEquals(both, d.offeredNow(all = true))
        // 有屏的通用工具一组排在一直都在的后面、手机一组前面
        val i = names(both)
        assertTrue(i.indexOf("end_not_done") < i.indexOf("hand_to_user") && i.indexOf("view_past_screens") < i.indexOf("phone_observe"))
    }

    @Test fun batchSpecGoesWithScreenGroups() {
        val d = toolDispatcher(FakeScreen(), phoneData = phoneData, workspace = { "w" })
        val batch = ToolSpec("do_steps", "d", "{}")
        assertFalse("do_steps" in names(d.offeredNow(listOf(batch))))
        d.expand("phonedata")
        assertFalse("do_steps" in names(d.offeredNow(listOf(batch))))
        d.expand("phone")
        val now = names(d.offeredNow(listOf(batch)))
        // 排在有屏的通用工具一组的末尾,后面就是已展开的手机一组(第一件是 phone_observe)
        assertEquals(now.indexOf("handle_obstacle") + 1, now.indexOf("do_steps"))
        assertEquals("phone_observe", now[now.indexOf("do_steps") + 1])
    }

    @Test fun preloadRules() {
        // 上一轮用过的组
        assertEquals(listOf("phone", "phonedata"), all().preload("再看一下", listOf("phonedata", "phone")))
        // 本任务没有的组不展开;什么都没有就都收着
        assertEquals(emptyList<String>(), toolDispatcher(FakeScreen()).preload("看看", listOf("phonedata")))
        assertEquals(emptyList<String>(), all().preload("1+1 等于几", emptyList()))
    }

    @Test fun loopPreloadsFromPreviousTurnAndRecordsUsedGroups() = runTest {
        val m = fakeModel("main") { call("phone_launch_app", "package" to "com.x"); answer("好了") }
        val loop = AgentLoop(m, all(), SystemPrompt.identity())
        loop.run("打开看看")
        assertEquals(setOf("phone"), loop.usedGroups)
        // 下一轮带着「上一轮用过手机」:开局第一次请求就有整组手机工具和手机一段
        val m2 = fakeModel("main") { answer("好") }
        AgentLoop(m2, all(), SystemPrompt.identity()).run("再看一下", listOf(Turn("打开看看", "好了", "succeeded", groups = loop.usedGroups.toList())))
        val first = m2.requests.first()
        assertTrue("phone_tap" in first.tools.map { it.name })
        assertTrue(SystemPrompt.read("phone").lineSequence().first() in first.system)
    }

    @Test fun childAndScheduledRunsUseTheSameLayers() = runTest {
        // 派给子任务的能力:手机一组和主任务一样只给入口,用到才展开
        val child = toolDispatcher(FakeScreen(), workspace = { "w" },
            runSpec = RunSpec(RunId("c"), "查", "t", provenance = RunProvenance(RunOrigin.Child, Attendance.Unattended),
                capabilities = setOf("phone")))
        val start = names(child.offeredNow())
        assertEquals(
            listOf("phone_system_command", "phone_list_apps", "phone_launch_app", "phone_take_user_app", "phone_set_alarm", "phone_set_timer"),
            start.filter { it.startsWith("phone_") },
        )
        assertTrue(child.expanded.isEmpty())
        child.execute(call("phone_launch_app", """{"package":"com.x"}"""))
        assertEquals(setOf("phone"), child.expanded)
        assertTrue("phone_observe" in names(child.offeredNow()) && "phone_tap" in names(child.offeredNow()))
        // 定时触发的任务(没人在场):接管不给,其余同样分层
        val scheduled = toolDispatcher(FakeScreen(), runSpec = RunSpec(RunId("s"), "查", "t",
            provenance = RunProvenance(RunOrigin.Trigger, Attendance.Unattended)))
        assertFalse("phone_observe" in names(scheduled.offeredNow()))
        scheduled.execute(call("phone_launch_app", """{"package":"com.x"}"""))
        val now = names(scheduled.offeredNow())
        assertTrue("phone_observe" in now && "handle_obstacle" in now && "hand_to_user" !in now)
    }
}
