package com.wangzan101.mika.core.tool

import com.wangzan101.mika.core.safety.gate.GateTarget
import com.wangzan101.mika.core.safety.gate.gateTargetOf
import com.wangzan101.mika.core.model.Part
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import com.wangzan101.mika.core.assembly.allTools

/**
 * 由工具声明的风险推出的分类:要过锁屏 / 暂停关卡的写屏工具、只读调用会被拒绝的写工具、
 * 声明了对外目标的 External 工具,都从工具自己的声明来;个人精简版只剩手机一块屏。
 */
class ToolRiskTest {
    /** 原来要过锁屏/暂停关卡的工具表(手机这一套;只有写屏工具算)。 */
    private val oldWriting = setOf(
        "phone_tap", "phone_scroll", "phone_swipe", "phone_type_text", "phone_clear_text", "phone_back", "phone_press_key", "phone_diagnose",
        "phone_launch_app", "phone_share_text", "phone_share_audio", "phone_share_image", "phone_share_video", "phone_gesture", "hand_to_user",
        "phone_take_user_app", "phone_present_to_user",
        "phone_set_alarm", "phone_set_timer", "phone_show_alarms", "phone_set_wheel",
        "phone_open_link", "phone_app_after_task",
    )

    /** 声明为对外的工具:屏幕动作里会被判定为不可逆/需确认的,以及定时任务。 */
    private val external = setOf("phone_tap", "phone_scroll", "phone_swipe", "phone_type_text", "phone_press_key", "schedule_task")

    private val names = allTools().map { it.name }

    @Test fun writingToolsDerivedFromRisk() {
        assertEquals(oldWriting, names.filter { isWritingTool(it, JsonObject(emptyMap())) }.toSet())
    }

    @Test fun readCallsRefuseEveryToolThatIsNotReadOnly() = runTest {
        val d = allCapabilitiesDispatcher()
        val refused = mutableSetOf<String>()
        for (name in names) {
            val r = d.executeRead(Part.ToolCall("c", name, "{}")).content
            if (r["error"] == JsonPrimitive("not_a_read")) refused += name
        }
        assertEquals("executeRead 拒绝的应正好是所有非只读工具", allTools().filter { !it.readOnly }.map { it.name }.toSet(), refused)
    }

    @Test fun externalToolsDeclareHowTheirTargetIsJudged() {
        for (t in allTools()) assertEquals(t.name, t.risk == Risk.External, t.gateTarget != null || t.approvalRisk != null)
        assertEquals(external, allTools().filter { it.risk == Risk.External }.map { it.name }.toSet())
    }

    /** 按声明的目标判;手机屏幕动作的目标和旧的分支一一对应(Tap / Enter / Key / Swipe)。 */
    @Test fun gateTargetsMatchOldNameBranches() {
        val perVerb = mapOf("tap" to GateTarget.Tap, "type_text" to GateTarget.Enter, "press_key" to GateTarget.Key, "swipe" to GateTarget.Swipe, "scroll" to GateTarget.Swipe)
        val old = perVerb.flatMap { (v, g) -> listOf("phone_$v" to g) }.toMap()
        for (t in allTools().map { it.name } + "do_steps" + "unknown") assertEquals(t, old[t], gateTargetOf(t))
    }

    @Test fun everyToolHasAUniqueKnownName() {
        assertEquals(names.size, names.toSet().size)
    }
}
