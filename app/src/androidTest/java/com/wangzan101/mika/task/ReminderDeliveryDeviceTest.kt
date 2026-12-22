package com.wangzan101.mika.task

import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.channel.ownerTargets
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.core.trigger.TriggerWindowState
import com.wangzan101.mika.task.reminder.ReminderNotifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.UUID

/**
 * 在没有已有计划或消息绑定的测试机上,分别开关通知后传 `-e reminderNotifications on/off`。
 * P2b 起提醒只写 occurrence 账本和本地通知,绝不往 Chat 对话追加提醒轮次;一次性提醒只在通知真的发出后退休,
 * 通知被挡时记 Failed 且不自动重试。提醒不再依赖消息渠道,所以仍要求没有渠道绑定。
 */
class ReminderDeliveryDeviceTest {
    @Test fun oneShotOnlyRetiresAfterPostingAndNeverWritesChat() {
        val mode = InstrumentationRegistry.getArguments().getString("reminderNotifications")
        assumeTrue(mode == "on" || mode == "off")
        val app = ApplicationProvider.getApplicationContext<MikaApp>()
        assumeTrue(TriggerRuntime.list(app).isEmpty() && app.channels.ownerTargets(emptyMap()).isEmpty())
        val enabled = mode == "on"
        val conversations = ConversationStore.shared(app)
        val occurrences = ReminderOccurrences.default(app)
        val id = UUID.randomUUID().toString()
        val due = System.currentTimeMillis() - 1
        val key = "$id:$due"
        val plan = TriggerDefinition(id, id, "test", due, reminderText = "test reminder")
        val notifications = app.getSystemService(NotificationManager::class.java)
        try {
            assertEquals(!enabled, TriggerRuntime.schedule(app, plan).reminderNotificationsBlocked)
            TriggerRuntime.fire(app)
            TriggerRuntime.fire(app)
            val snapshot = TriggerRuntime.snapshot(app)
            val occurrence = occurrences.get(key)
            assertEquals(if (enabled) OccurrenceState.Delivered else OccurrenceState.Failed, occurrence?.state)
            // 提醒路径不再产生任何对话轮次(成功、失败都不写)
            assertTrue(conversations.turns(id).isEmpty())
            if (enabled) {
                // 一次性提醒送达后退休:计划连同它的窗口一起清掉(只留 occurrence 快照支持推迟/完成/打开)
                assertTrue("一次性提醒送达后退休", snapshot.triggers.none { it.id == id })
                assertTrue(snapshot.windows.none { it.triggerId == id })
            } else {
                // 通知被挡:窗口记 Failed,不静默重试,也不冒充已完成
                assertEquals(TriggerWindowState.Failed, snapshot.windows.single { it.triggerId == id }.state)
                assertFalse(snapshot.triggers.single { it.id == id }.enabled)
            }
        } finally {
            ReminderNotifier.cancel(app, key, 0)
            occurrences.remove(key)
            notifications.cancel(ReminderNotifier.TAG_REMINDER, ReminderNotifier.notificationId(key, 0))
            TriggerRuntime.remove(app, id)
            conversations.delete(id)
        }
    }
}
