package com.wangzan101.mika.work

import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.core.agent.DeskTurn
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.frontdesk.DISPATCH_DEDUPE_MS
import com.wangzan101.mika.ui.zone.CONVERSATION_ZONE_CHAT
import com.wangzan101.mika.ui.zone.CONVERSATION_ZONE_WORK
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID

class HandoverOpsTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakeDispatch(private val store: ConversationStore) : WorkDispatch {
        val calls = mutableListOf<String>()
        val dedupes = mutableListOf<Boolean>()
        var sawAttachments: List<String> = emptyList()

        override suspend fun dispatch(
            threadId: String,
            text: String,
            attachmentPaths: List<String>,
            sourceConversationId: String?,
            note: String,
            dedupe: Boolean,
        ): HandoverResult {
            calls += "dispatch"
            dedupes += dedupe
            sawAttachments = attachmentPaths
            // 真实实现会由前台执行器派单并写回这一轮;假实现只记下调用并写回一轮,让线程出现在 Work 列表。
            store.append(
                threadId,
                Turn(text.ifBlank { "附件" }, "", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + UUID.randomUUID(),
                    atMs = System.currentTimeMillis(), deskTasks = listOf("task-$threadId")),
            )
            return HandoverResult.Dispatched(threadId)
        }

        override suspend fun scheduleReminder(threadId: String, text: String): HandoverResult {
            calls += "reminder"
            return HandoverResult.ReminderScheduled(threadId, "trigger-test")
        }
    }

    @Test fun handoverCreatesWorkThreadAndDispatchesOnce() = runBlocking {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        val threads = WorkThreads(store)
        val fake = FakeDispatch(store)
        val ops = HandoverOps(threads, { 10_000_000L }, fake)

        val result = ops.handover(HandoverRequest("帮我订周五的票", sourceConversationId = "chat-1", note = "两个人"))
        assertTrue(result is HandoverResult.Dispatched)
        val threadId = (result as HandoverResult.Dispatched).workThreadId

        assertEquals(1, fake.calls.size)
        assertEquals(listOf(true), fake.dedupes)
        assertEquals(CONVERSATION_ZONE_WORK, store.zone(threadId))
        assertTrue(File(dir, "$threadId.zone").isFile)
        // 只出现在 Work 列表,不进入对话区列表/搜索候选。
        assertTrue(store.list(includeArchived = true).none { it.id == threadId })
        assertEquals(listOf(threadId), store.listByZone(CONVERSATION_ZONE_WORK).map { it.id })
        assertEquals(listOf(threadId), threads.list().map { it.id })
        assertEquals("帮我订周五的票", threads.title(threadId))
    }

    @Test fun repeatWithinThirtySecondsIsDuplicateAndDoesNotDispatchAgain() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val threads = WorkThreads(store)
        val fake = FakeDispatch(store)
        var now = 10_000_000L
        val ops = HandoverOps(threads, { now }, fake)
        val request = HandoverRequest("整理今天的邮件", sourceConversationId = "chat-1")

        val first = ops.handover(request) as HandoverResult.Dispatched
        now += DISPATCH_DEDUPE_MS - 1
        val second = ops.handover(request)
        assertEquals(HandoverResult.Duplicate(first.workThreadId), second)
        assertEquals(1, fake.calls.size)

        // 过了 30 秒再确认才是新的一次;新线程,不重复用旧线程。
        now += 2
        val third = ops.handover(request)
        assertTrue(third is HandoverResult.Dispatched)
        assertNotEquals(first.workThreadId, (third as HandoverResult.Dispatched).workThreadId)
        assertEquals(2, fake.calls.size)
    }

    @Test fun differentSourceOrTextIsNotDeduplicated() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val threads = WorkThreads(store)
        val fake = FakeDispatch(store)
        val ops = HandoverOps(threads, { 10_000_000L }, fake)
        assertTrue(ops.handover(HandoverRequest("同一句", sourceConversationId = "a")) is HandoverResult.Dispatched)
        assertTrue(ops.handover(HandoverRequest("同一句", sourceConversationId = "b")) is HandoverResult.Dispatched)
        assertTrue(ops.handover(HandoverRequest("另一句", sourceConversationId = "a")) is HandoverResult.Dispatched)
        assertEquals(3, fake.calls.size)
    }

    @Test fun targetThreadIsReusedAndMarkedWork() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val threads = WorkThreads(store)
        val fake = FakeDispatch(store)
        val ops = HandoverOps(threads, { 10_000_000L }, fake)
        val existing = threads.create("已有线程")
        assertFalse(store.exists(existing))

        val result = ops.handover(HandoverRequest("继续做", targetThreadId = existing))
        assertEquals(HandoverResult.Dispatched(existing), result)
        assertEquals(CONVERSATION_ZONE_WORK, store.zone(existing))
        assertEquals(1, fake.calls.size)
    }

    @Test fun unknownTargetThreadFailsWithoutDispatching() = runBlocking {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        val threads = WorkThreads(store)
        val fake = FakeDispatch(store)
        val ops = HandoverOps(threads, { 10_000_000L }, fake)
        val result = ops.handover(HandoverRequest("做点什么", targetThreadId = "missing-thread"))
        assertTrue(result is HandoverResult.Failed)
        assertTrue(fake.calls.isEmpty())
        assertFalse(File(dir, "missing-thread.zone").exists())
    }

    @Test fun attachmentsArePassedToDispatchAndEmptyHandoverFails() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val threads = WorkThreads(store)
        val fake = FakeDispatch(store)
        val ops = HandoverOps(threads, { 10_000_000L }, fake)
        assertTrue(ops.handover(HandoverRequest("  ", attachmentPaths = emptyList())) is HandoverResult.Failed)
        assertTrue(fake.calls.isEmpty())

        val result = ops.handover(HandoverRequest("看这份文件", sourceConversationId = "chat", attachmentPaths = listOf("/workspace/inbox/a.pdf")))
        assertTrue(result is HandoverResult.Dispatched)
        assertEquals(listOf("/workspace/inbox/a.pdf"), fake.sawAttachments)
    }

    @Test fun asReminderSchedulesReminderWithoutDispatchingTask() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val threads = WorkThreads(store)
        val fake = FakeDispatch(store)
        val ops = HandoverOps(threads, { 10_000_000L }, fake)

        val result = ops.handover(HandoverRequest("喝水", sourceConversationId = "chat", asReminder = true))
        assertTrue(result is HandoverResult.ReminderScheduled)
        val scheduled = result as HandoverResult.ReminderScheduled
        assertEquals("trigger-test", scheduled.triggerId)
        assertEquals(listOf("reminder"), fake.calls)
        assertEquals(CONVERSATION_ZONE_WORK, store.zone(scheduled.workThreadId))
        assertTrue(fake.dedupes.isEmpty())
    }

    @Test fun workInternalSendSkipsHandoverDedupeButKeepsSameDispatchPort() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val threads = WorkThreads(store)
        val fake = FakeDispatch(store)
        val ops = HandoverOps(threads, { 10_000_000L }, fake)
        val thread = threads.create("工作线程")

        assertTrue(ops.sendFromWork(thread, "查天气", emptyList()) is HandoverResult.Dispatched)
        assertTrue(ops.sendFromWork(thread, "查天气", emptyList()) is HandoverResult.Dispatched)
        assertEquals(listOf(false, false), fake.dedupes)
        assertEquals(2, fake.calls.size)
        assertEquals(CONVERSATION_ZONE_WORK, store.zone(thread))
    }

    @Test fun workInternalSendRefusesAnExistingChatThread() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val threads = WorkThreads(store)
        val fake = FakeDispatch(store)
        val ops = HandoverOps(threads, { 10_000_000L }, fake)
        store.append("chat", Turn("普通聊天", "好", "succeeded"))
        assertEquals(CONVERSATION_ZONE_CHAT, store.zone("chat"))

        val result = ops.sendFromWork("chat", "帮我办事", emptyList())
        assertTrue(result is HandoverResult.Failed)
        assertTrue(fake.calls.isEmpty())
        assertEquals(CONVERSATION_ZONE_CHAT, store.zone("chat"))
    }
}
