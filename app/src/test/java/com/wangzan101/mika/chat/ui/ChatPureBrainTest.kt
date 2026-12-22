package com.wangzan101.mika.chat.ui

import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.frontdesk.DeskBrain
import com.wangzan101.mika.core.frontdesk.ReplyContext
import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.StopReason
import com.wangzan101.mika.core.model.ToolSpec
import com.wangzan101.mika.frontdesk.chatBrainForModel
import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.settings.Prerequisites
import com.wangzan101.mika.takeover.Takeover
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class ChatPureBrainTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val texts = ChineseTexts()

    private val state = MutableStateFlow<TaskState>(TaskState.Idle)
    private val stage = MutableStateFlow(Takeover.Stage.None)
    private val calls = mutableListOf<String>()
    private val actions = object : TaskActions {
        override fun start(goal: String, conversationId: String) { calls += "start:$goal" }
        override fun cancelIn(conversationId: String) { calls += "cancel:$conversationId" }
        override fun resumeIn(conversationId: String) { calls += "resume:$conversationId" }
        override fun takeOverIn(conversationId: String) { calls += "takeover:$conversationId" }
        override fun handBackIn(conversationId: String) { calls += "handback:$conversationId" }
        override fun finishedMyselfIn(conversationId: String) { calls += "finished:$conversationId" }
        override fun skipIn(conversationId: String) { calls += "skip:$conversationId" }
        override fun answerIn(conversationId: String, text: String) { calls += "answer:$text" }
        override fun approveIn(conversationId: String, key: Int) { calls += "approve:$key" }
        override fun declineIn(conversationId: String, key: Int) { calls += "decline:$key" }
    }

    private class FakeBrain : DeskBrain {
        var seeds = 0
        override suspend fun reply(userText: String, ctx: ReplyContext) { ctx.say("纯聊天:$userText") }
        override suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext) {}
        override suspend fun notice(text: String, ctx: ReplyContext) {}
        override fun remember(assistantText: String) {}
        override fun seed(prior: List<Turn>) { seeds = prior.size }
    }

    private class FakeModel : ChatModel {
        override val capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 8192, reasoning = false)
        var toolsSeen: List<ToolSpec>? = null
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            toolsSeen = tools
            return ModelReply(listOf(Part.Text("回答")), StopReason.EndTurn, null)
        }
    }

    private fun TestScope.vm(
        store: ConversationStore,
        brain: DeskBrain,
        describe: suspend (List<String>) -> List<PendingAttachment> = { uris -> uris.map { PendingAttachment(it, it.substringAfterLast('/'), 1L) } },
    ): ChatViewModel = ChatViewModel(
        backgroundScope, state, stage, actions, store,
        sandboxReady = MutableStateFlow(true),
        describeAttachments = describe,
        io = UnconfinedTestDispatcher(testScheduler),
        pureChat = true,
        chatBrain = { _, _ -> brain },
    )

    @Test fun pureChatBrainHasNoToolsAndNeverSeesTaskTools() {
        val model = FakeModel()
        val brain = chatBrainForModel(model)
        assertTrue(brain.tools.isEmpty())

        val reply = StringBuilder()
        runBlocking {
            brain.reply("你好", object : ReplyContext {
                override suspend fun say(delta: String) { reply.append(delta) }
                override suspend fun callTool(name: String, arguments: JsonObject): JsonObject? = null
            })
        }
        assertEquals("回答", reply.toString())
        assertNotNull(model.toolsSeen)
        assertTrue(model.toolsSeen!!.isEmpty())
    }

    @Test fun pureChatSendOnlyTalksAndNeverCallsTaskActions() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val brain = FakeBrain()
        val vm = vm(store, brain)
        runCurrent()

        assertNull(vm.deskFor("any"))
        assertTrue(vm.send("你好", Prerequisites.Check(emptyList())))
        runCurrent()

        assertTrue("纯聊天发送不能调用任何任务动作: $calls", calls.isEmpty())
        val id = requireNotNull(vm.ui.value.conversationId)
        val ex = vm.ui.value.exchanges.single()
        assertEquals("纯聊天:你好", ex.deskReply)
        assertTrue(ex.deskTasks.isEmpty())
        assertEquals("纯聊天:你好", store.turns(id).single().outcome)
        // 历史里不产生任何任务/派单字段
        assertTrue(store.turns(id).single().deskTasks.isEmpty())
    }

    @Test fun pureChatAttachmentStaysInDraftAndDoesNotDispatch() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val brain = FakeBrain()
        val vm = vm(store, brain)
        runCurrent()
        vm.attach(listOf("content://files/a.jpg"))
        runCurrent()
        assertEquals(1, vm.ui.value.attachments.size)

        assertTrue(vm.send("这张图是什么", Prerequisites.Check(emptyList())))
        runCurrent()

        assertTrue("带附件发送也不能派单: $calls", calls.isEmpty())
        val ui = vm.ui.value
        val id = requireNotNull(ui.conversationId)
        assertEquals(1, ui.attachments.size)
        assertTrue(ui.exchanges.single().deskTasks.isEmpty())
        assertEquals("纯聊天:这张图是什么", store.turns(id).single().outcome)
    }

    @Test fun attachmentOnlySendWaitsForHandover() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val vm = vm(store, FakeBrain())
        runCurrent()
        vm.attach(listOf("content://files/a.jpg"))
        runCurrent()
        assertEquals(1, vm.ui.value.attachments.size)

        assertTrue(!vm.send("", Prerequisites.Check(emptyList())))
        runCurrent()
        assertTrue(calls.isEmpty())
        assertEquals(1, vm.ui.value.attachments.size)
        assertTrue(vm.ui.value.exchanges.isEmpty())
    }
}
