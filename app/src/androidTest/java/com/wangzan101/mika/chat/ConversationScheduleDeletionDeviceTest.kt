package com.wangzan101.mika.chat

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.trigger.ReminderContext
import com.wangzan101.mika.core.trigger.ReminderLaunch
import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.task.ReminderOccurrences
import com.wangzan101.mika.task.TriggerRuntime
import com.wangzan101.mika.task.reminder.ReminderNotifier
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 真机走 App 的生产接线与真实文件:删历史不删计划;保留下来的提醒只在 occurrence 账本和本地通知里,
 * 不再往对话(已删的也不复活)写提醒轮次,下一次计划时间不变。
 */
@RunWith(AndroidJUnit4::class)
class ConversationScheduleDeletionDeviceTest {
    @Test
    fun deletedConversationKeepsItsPlanAndReminderDeliveryNeverWritesChat() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MikaApp
        val suffix = UUID.randomUUID().toString()
        val conversationId = "test-delete-schedule-$suffix"
        val planId = "test-plan-$suffix"
        val nextAt = System.currentTimeMillis() + 3_600_000
        val plan = TriggerDefinition(
            id = planId,
            threadId = conversationId,
            goal = "定时提醒",
            nextAtMs = nextAt,
            intervalMs = 86_400_000,
            reminderText = "新的提醒",
        )
        val occurrences = ReminderOccurrences.default(app)
        try {
            app.conversations.append(conversationId, Turn("旧任务", "旧结果", "succeeded"))
            app.conversations.setTitle(conversationId, "旧历史")
            TriggerRuntime.schedule(app, plan)
            assertEquals(1, app.conversationDeleter.impact(conversationId).schedules)

            app.conversationDeleter.delete(conversationId)

            assertEquals(emptyList<Turn>(), app.conversations.turns(conversationId))
            assertNull(app.conversations.title(conversationId))
            assertEquals(plan, TriggerRuntime.list(app).singleOrNull { it.id == planId })

            val before = TriggerRuntime.snapshot(app).windows.filter { it.triggerId == planId }.map { it.key }.toSet()
            TriggerRuntime.runNow(app, planId)

            // P2b:提醒只写 occurrence 账本 + 本地通知;不再写提醒对话轮次,也不复活已删对话
            assertTrue(app.conversations.turns(conversationId).isEmpty())
            assertNull(app.conversations.title(conversationId))
            assertEquals(nextAt, TriggerRuntime.list(app).single { it.id == planId }.nextAtMs)
            val occurrence = occurrences.all().firstOrNull { it.triggerId == planId && it.key !in before }
            assertNotNull("立即执行要落一条 occurrence 账本", occurrence)
            assertEquals("新的提醒", occurrence!!.baseReminderText)
            assertEquals(conversationId, occurrence.threadId)
            assertEquals(ReminderContext.None, occurrence.context)
            assertEquals(ReminderLaunch.OpenPlan, occurrence.launch)
        } finally {
            TriggerRuntime.remove(app, planId)
            occurrences.all().filter { it.triggerId == planId }.forEach { occ ->
                runCatching { ReminderNotifier.cancel(app, occ) }
                occurrences.remove(occ.key)
            }
            app.conversations.delete(conversationId)
        }
    }
}
