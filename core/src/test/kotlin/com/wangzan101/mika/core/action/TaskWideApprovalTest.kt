package com.wangzan101.mika.core.action

import com.wangzan101.mika.core.agent.AgentLoop
import com.wangzan101.mika.core.agent.FakeModel
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.cap.phonedata.PhoneDataPort
import com.wangzan101.mika.core.cap.phonedata.PhoneDataWrite
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.StopReason
import com.wangzan101.mika.core.safety.gate.ConfirmationGate
import com.wangzan101.mika.core.safety.gate.ConfirmationRequest
import com.wangzan101.mika.core.safety.gate.DeclareResult
import com.wangzan101.mika.core.safety.gate.IrrevAction
import com.wangzan101.mika.core.testing.answerReply
import com.wangzan101.mika.core.tool.FakeScreen
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 「这次任务内同类都允许」:同类(动作、App、对象)第二次不再问,换一类、换对象、新任务照旧问;只有花钱的确认不给这个选项。 */
@OptIn(ExperimentalCoroutinesApi::class)
class TaskWideApprovalTest {
    private class Phone : PhoneDataPort {
        val written = mutableListOf<String>()
        override suspend fun read(kind: String, args: JsonObject) = JsonObject(emptyMap())
        override suspend fun write(kind: String, args: JsonObject): JsonObject {
            // JsonPrimitive.toString() 给字符串加引号,写成 JSON 用的那份;这里要的是对象本身的字面值
            written += "$kind ${(args["target"] as? JsonPrimitive)?.contentOrNull}"
            return buildJsonObject { put("ok", JsonPrimitive(true)) }
        }
    }

    private var seq = 0
    private fun call(name: String, args: String) = ModelReply(listOf(Part.ToolCall("c${++seq}", name, args)), StopReason.ToolUse, null)
    private fun clearData() = call("phone_data_write", """{"kind":"app","op":"clear_data","target":"com.x"}""")
    private val done get() = answerReply("好了")

    private fun loop(m: FakeModel, phone: Phone, gate: ConfirmationGate = ConfirmationGate()) =
        AgentLoop(m, toolDispatcher(FakeScreen(), phoneData = phone), "BASE", confirmations = gate)

    /** 跑一次任务,每次停在确认上就按 [answer] 回答;返回每次确认时卡片给不给「同类都允许」。 */
    private suspend fun TestScope.runAnswering(l: AgentLoop, answer: ConfirmChoice): List<Boolean> {
        val asked = mutableListOf<Boolean>()
        val run = async { l.run("清一下应用数据") }
        while (true) {
            advanceUntilIdle()
            val s = l.state.value as? TaskState.WaitingConfirmation ?: break
            asked += s.taskWide
            l.answerConfirmation(answer)
        }
        run.await()
        return asked
    }

    @Test fun sameKindIsNotAskedAgainAfterAllowingForTheTask() = runTest {
        val phone = Phone()
        val l = loop(FakeModel(clearData(), clearData(), done), phone)
        // 只问了一次,卡片给了「同类都允许」;两次都做了
        assertEquals(listOf(true), runAnswering(l, ConfirmChoice.Task))
        assertEquals(listOf("app com.x", "app com.x"), phone.written)
    }

    @Test fun allowingOnceStillAsksTheNextTime() = runTest {
        val phone = Phone()
        val l = loop(FakeModel(clearData(), clearData(), done), phone)
        assertEquals(listOf(true, true), runAnswering(l, ConfirmChoice.Once))
        assertEquals(2, phone.written.size)
    }

    @Test fun aNewTaskAsksAgain() = runTest {
        val phone = Phone()
        val gate = ConfirmationGate()
        val first = loop(FakeModel(clearData(), done), phone, gate)
        assertEquals(listOf(true), runAnswering(first, ConfirmChoice.Task))
        val second = loop(FakeModel(clearData(), done), phone, gate)
        assertEquals(listOf(true), runAnswering(second, ConfirmChoice.Task))
        assertEquals(2, phone.written.size)
    }

    @Test fun anotherKindIsStillAsked() {
        val gate = ConfirmationGate()
        val gallery = ConfirmationRequest(IrrevAction.other, "", "保存图片到相册:a.png", null, "mika:gallery")
        assertEquals(DeclareResult.Pending, gate.declare(gallery, gallery.app, taskWide = true))
        gate.decide(ConfirmChoice.Task, 1)
        // 同类:内容(文件名)不同也算
        assertTrue(gate.allowsForTask(gallery.copy(content = "保存图片到相册:b.png")))
        // 换了 App(能力)、换了动作、换了对象都是另一类
        assertFalse(gate.allowsForTask(gallery.copy(app = "mika:movies")))
        assertFalse(gate.allowsForTask(gallery.copy(action = IrrevAction.delete)))
        assertFalse(gate.allowsForTask(gallery.copy(target = "张三")))
        // 给张三发和给李四发不是同一类
        val toZhang = ConfirmationRequest(IrrevAction.send, "张三", "明天见", null, "mika:x")
        gate.declare(toZhang, toZhang.app, taskWide = true)
        gate.decide(ConfirmChoice.Task, 2)
        assertTrue(gate.allowsForTask(toZhang.copy(content = "改到后天")))
        assertFalse(gate.allowsForTask(toZhang.copy(target = "李四")))
    }

    @Test fun onlySpendingMoneyDoesNotOfferIt() {
        val ask = ConfirmationRequest(IrrevAction.other, "", "x", null, "mika:x")
        assertTrue(Risk(ActionRisk.Change, ask = ask).taskWide)
        assertTrue(Risk(ActionRisk.External, ask = ask).taskWide)
        assertTrue(Risk(ActionRisk.Irreversible, ask = ask).taskWide)
        assertTrue(Risk(ActionRisk.Unknown, ask = ask).taskWide)
        assertTrue(PhoneDataWrite.approvalRisk(buildJsonObject { put("kind", JsonPrimitive("app")); put("op", JsonPrimitive("clear_data")) }).taskWide)
        // 花钱的不给;屏上申报的(只在付款时问)也不给,见 PaymentOnlyAskTest
        assertFalse(Risk(ActionRisk.Change, payment = true, ask = ask).taskWide)
        assertFalse(Risk(ActionRisk.Irreversible, payment = true).taskWide)

        // 卡片没给这个选项时,选了也只算这一次
        val gate = ConfirmationGate()
        gate.declare(ask, ask.app, taskWide = false)
        gate.decide(ConfirmChoice.Task, 1)
        assertFalse(gate.allowsForTask(ask))
    }
}
