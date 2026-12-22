package com.wangzan101.mika.core.trigger

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** P2b 提醒扩展字段:默认值、构造校验、旧文件兼容,以及编辑器的往返与清理规则。 */
class ReminderFieldsTest {
    private val now = Instant.parse("2026-11-06T00:00:00Z").toEpochMilli()
    private val zone = "Asia/Shanghai"

    private fun reminder(
        context: ReminderContext = ReminderContext.None,
        launch: ReminderLaunch = ReminderLaunch.OpenPlan,
        link: String? = null,
    ) = TriggerDefinition(
        "plan", "thread", "喝水", now + 60_000, reminderText = "该喝水了",
        reminderContext = context, reminderLaunch = launch, reminderLinkGoal = link,
    )

    private fun draft() = newPlanDraft(now, ZoneId.of(zone)).copy(content = "该喝水了", reminder = true)

    private fun assertInvalid(input: PlanDraft, expected: PlanValidation) {
        val error = runCatching { editedTrigger(input, null, "plan", "thread", now) }.exceptionOrNull()
        assertEquals(expected, (error as? PlanValidationException)?.reason)
    }

    @Test fun newReminderFieldsDefaultToPlainReminderOnTasksAndReminders() {
        val task = TriggerDefinition("task", "thread", "check", now + 60_000)
        assertEquals(ReminderContext.None, task.reminderContext)
        assertEquals(ReminderLaunch.OpenPlan, task.reminderLaunch)
        assertNull(task.reminderLinkGoal)

        val plain = reminder()
        assertEquals(ReminderContext.None, plain.reminderContext)
        assertEquals(ReminderLaunch.OpenPlan, plain.reminderLaunch)
        assertNull(plain.reminderLinkGoal)
    }

    @Test fun taskPlansRejectAnyReminderOnlySetting() {
        assertThrows(IllegalArgumentException::class.java) {
            TriggerDefinition("t", "thread", "goal", now, reminderContext = ReminderContext.TodayAgenda)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TriggerDefinition("t", "thread", "goal", now, reminderLaunch = ReminderLaunch.RunLinkedTask)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TriggerDefinition("t", "thread", "goal", now, reminderLinkGoal = "整理周报")
        }
    }

    @Test fun reminderAcceptsAgendaAndLinkedTaskLinkGoalWithinLimit() {
        val full = reminder(ReminderContext.TodayAgenda, ReminderLaunch.RunLinkedTask, "整理周报")
        assertEquals(ReminderContext.TodayAgenda, full.reminderContext)
        assertEquals(ReminderLaunch.RunLinkedTask, full.reminderLaunch)
        assertEquals("整理周报", full.reminderLinkGoal)

        val max = reminder(launch = ReminderLaunch.RunLinkedTask, link = "x".repeat(4_000))
        assertEquals(4_000, max.reminderLinkGoal?.length)
        assertThrows(IllegalArgumentException::class.java) {
            reminder(launch = ReminderLaunch.RunLinkedTask, link = "x".repeat(4_001))
        }
        // 空白不是合法的 linkGoal;调用方(编辑器/模型工具)先把空白当成 null
        assertThrows(IllegalArgumentException::class.java) {
            reminder(launch = ReminderLaunch.RunLinkedTask, link = "  ")
        }
    }

    @Test fun reminderFieldsRoundTripAndDefaultsStayOutOfTheLegacyMainFormat() {
        val plainJson = Json.encodeToString(TriggerDefinition.serializer(), reminder())
        assertFalse(plainJson, plainJson.contains("reminderContext"))
        assertFalse(plainJson, plainJson.contains("reminderLaunch"))
        assertFalse(plainJson, plainJson.contains("reminderLinkGoal"))

        val old = """{"id":"t","threadId":"th","goal":"g","nextAtMs":1000,"reminderText":"喝水"}"""
        val decoded = Json.decodeFromString(TriggerDefinition.serializer(), old)
        assertEquals(ReminderContext.None, decoded.reminderContext)
        assertEquals(ReminderLaunch.OpenPlan, decoded.reminderLaunch)
        assertNull(decoded.reminderLinkGoal)

        val full = reminder(ReminderContext.TodayAgenda, ReminderLaunch.RunLinkedTask, "整理周报")
        val back = Json.decodeFromString(TriggerDefinition.serializer(), Json.encodeToString(TriggerDefinition.serializer(), full))
        assertEquals(full, back)
    }

    @Test fun planDraftAndCopyKeepTheReminderExtensions() {
        val original = reminder(ReminderContext.TodayAgenda, ReminderLaunch.RunLinkedTask, "整理周报")
        val draft = original.toPlanDraft()
        assertEquals(ReminderContext.TodayAgenda, draft.reminderContext)
        assertEquals(ReminderLaunch.RunLinkedTask, draft.reminderLaunch)
        assertEquals("整理周报", draft.reminderLinkGoal)

        val edited = editedTrigger(draft, original, original.id, original.threadId, now)
        assertEquals("该喝水了", edited.reminderText)
        assertEquals(ReminderContext.TodayAgenda, edited.reminderContext)
        assertEquals(ReminderLaunch.RunLinkedTask, edited.reminderLaunch)
        assertEquals("整理周报", edited.reminderLinkGoal)

        val copy = editedTrigger(original.toCopyPlanDraft(now), null, "copy", "thread", now)
        assertEquals(ReminderContext.TodayAgenda, copy.reminderContext)
        assertEquals(ReminderLaunch.RunLinkedTask, copy.reminderLaunch)
        assertEquals("整理周报", copy.reminderLinkGoal)
    }

    @Test fun editorTrimsLimitsAndClearsLinkedGoalForOpenPlan() {
        val base = draft()

        val saved = editedTrigger(base.copy(
            reminderLaunch = ReminderLaunch.RunLinkedTask,
            reminderLinkGoal = "  整理周报  ",
        ), null, "plan", "thread", now)
        assertEquals(ReminderLaunch.RunLinkedTask, saved.reminderLaunch)
        assertEquals("整理周报", saved.reminderLinkGoal)

        // RunLinkedTask 但没填/只填空白:保留模式,linkGoal 存 null("去做"退回只打开计划)
        val blank = editedTrigger(base.copy(
            reminderLaunch = ReminderLaunch.RunLinkedTask,
            reminderLinkGoal = "   ",
        ), null, "plan", "thread", now)
        assertEquals(ReminderLaunch.RunLinkedTask, blank.reminderLaunch)
        assertNull(blank.reminderLinkGoal)

        // OpenPlan 时 linkGoal 一律不保留
        val open = editedTrigger(base.copy(
            reminderLaunch = ReminderLaunch.OpenPlan,
            reminderLinkGoal = "整理周报",
        ), null, "plan", "thread", now)
        assertEquals(ReminderLaunch.OpenPlan, open.reminderLaunch)
        assertNull(open.reminderLinkGoal)

        val max = editedTrigger(base.copy(
            reminderLaunch = ReminderLaunch.RunLinkedTask,
            reminderLinkGoal = "x".repeat(4_000),
        ), null, "plan", "thread", now)
        assertEquals(4_000, max.reminderLinkGoal?.length)
        assertInvalid(base.copy(reminderLaunch = ReminderLaunch.RunLinkedTask, reminderLinkGoal = "x".repeat(4_001)), PlanValidation.InvalidReminderLink)
        // 提醒模式下即使选 OpenPlan,超长残留也不能悄悄被吞掉
        assertInvalid(base.copy(reminderLinkGoal = "x".repeat(4_001)), PlanValidation.InvalidReminderLink)
    }

    @Test fun editorKeepsAgendaAndClearsExtensionFieldsWhenSwitchingToTask() {
        val agenda = editedTrigger(draft().copy(reminderContext = ReminderContext.TodayAgenda), null, "plan", "thread", now)
        assertEquals(ReminderContext.TodayAgenda, agenda.reminderContext)
        assertEquals(ReminderLaunch.OpenPlan, agenda.reminderLaunch)
        assertNull(agenda.reminderLinkGoal)

        val reminderDraft = draft().copy(
            reminderContext = ReminderContext.TodayAgenda,
            reminderLaunch = ReminderLaunch.RunLinkedTask,
            reminderLinkGoal = "整理周报",
        )
        val reminder = editedTrigger(reminderDraft, null, "plan", "thread", now)
        assertEquals(ReminderContext.TodayAgenda, reminder.reminderContext)
        assertEquals(ReminderLaunch.RunLinkedTask, reminder.reminderLaunch)
        assertEquals("整理周报", reminder.reminderLinkGoal)

        // 切回任务模式:表单里残留的三项一律清掉,不影响保存
        val task = editedTrigger(reminderDraft.copy(reminder = false, content = "取快递"), reminder, "plan", "thread", now)
        assertNull(task.reminderText)
        assertEquals(ReminderContext.None, task.reminderContext)
        assertEquals(ReminderLaunch.OpenPlan, task.reminderLaunch)
        assertNull(task.reminderLinkGoal)

        // 任务模式连超长残留也忽略(不会误判成 InvalidReminderLink)
        val residue = editedTrigger(
            draft().copy(reminder = false, content = "取快递", reminderLinkGoal = "x".repeat(5_000)),
            null, "plan", "thread", now,
        )
        assertNull(residue.reminderText)
        assertEquals(ReminderContext.None, residue.reminderContext)
        assertEquals(ReminderLaunch.OpenPlan, residue.reminderLaunch)
        assertNull(residue.reminderLinkGoal)
    }
}
