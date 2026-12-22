package com.wangzan101.mika.chat

import android.net.Uri
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.cap.sandbox.AndroidSandbox
import com.wangzan101.mika.cap.sandbox.Attachments
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.sandbox.SandboxState
import com.wangzan101.mika.chat.ui.AttachFiles
import com.wangzan101.mika.chat.ui.ChatCopy
import com.wangzan101.mika.chat.ui.ChatViewModel
import com.wangzan101.mika.chat.ui.TaskActions
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.cap.sandbox.SandboxStatus
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.memory.AppLearningActions
import com.wangzan101.mika.takeover.Takeover
import com.wangzan101.mika.task.ConfirmationNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** 对话区的任务动作一律不做:对话区没有前台、不派单、不碰任务服务;办事只在干事区里发生。 */
private object ChatOnlyTaskActions : TaskActions {
    override fun start(goal: String, conversationId: String) {}
    override fun cancelIn(conversationId: String) {}
    override fun resumeIn(conversationId: String) {}
    override fun takeOverIn(conversationId: String) {}
    override fun handBackIn(conversationId: String) {}
    override fun finishedMyselfIn(conversationId: String) {}
    override fun skipIn(conversationId: String) {}
    override fun answerIn(conversationId: String, text: String) {}
    override fun approveIn(conversationId: String, key: Int) {}
    override fun declineIn(conversationId: String, key: Int) {}
}

/**
 * 对话页 [ChatViewModel] 的装配:纯聊天区。
 * 不装配 DeskChatDeps(没有前台、没有任务板/派单工具),只注入工具列表永远为空的 [com.wangzan101.mika.frontdesk.ChatBrain];
 * 任务中心的状态流也不接进对话页,避免 Work 区的任务被对话页当成自己的任务/小窗/卡片。
 * 由 [MikaApp.chat] 建一份,跟进程走。
 */
internal fun chatViewModel(app: MikaApp): ChatViewModel = with(app) {
        ChatViewModel(
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            MutableStateFlow<TaskState>(TaskState.Idle),
            MutableStateFlow(Takeover.Stage.None),
            ChatOnlyTaskActions,
            conversations,
            mainModels = com.wangzan101.mika.chat.ui.ProviderMainModelCatalog(providers),
            appLabel = { ConfirmationNotifier.appLabel(app, it) },
            // 纯聊天需要在对话里有模型才能回;空工具、无任务板,见 ChatBrain。
            learning = AppLearningActions(app, memory),
            memoryItems = memory.items(),
            // 附件仍可放进对话工作区供预览/交给干事;沙箱不支持时隐藏附件按钮
            sandboxReady = SandboxState.get(app).status.map { it !is SandboxStatus.Unsupported }
                .stateIn(appScope, SharingStarted.Eagerly, SandboxState.get(app).status.value !is SandboxStatus.Unsupported),
            importAttachments = { id, uris ->
                val sandbox = AndroidSandbox(app, SandboxState.get(app))
                val dirs = SandboxDirs(app)
                val key = workspaceResolver.resolve(id)
                Attachments.importInto(app, uris.map(Uri::parse), dirs.workspace(key), dirs.gate, dirs.tree,
                    freeBytes = sandbox::freeBytes, workspaceBytes = { sandbox.workspaceBytes(key) })
            },
            describeAttachments = { uris -> AttachFiles.describe(app, uris) },
            deletionImpact = conversationDeleter::impact,
            removeConversation = { id -> followUpQueue.dropConversation(id); conversationDeleter.delete(id) },
            branchWorkspace = AndroidBranchWorkspace(app),
            // 标题后面加当前界面语言的「分支」后缀;源标题太长时先截短,后缀留着
            branchTitle = { base -> ChatCopy.branchTitle(base, tr(R.string.chat_branch_title_suffix)) },
            sharedDrafts = sharedDrafts,
            sharedDraftUri = { attachment ->
                sharedDrafts.attachmentFile(attachment.fileName)?.let { file ->
                    androidx.core.content.FileProvider.getUriForFile(
                        app, com.wangzan101.mika.chat.AttachFilesProvider.authority(app.packageName), file, attachment.name,
                    ).toString()
                }.orEmpty()
            },
            teaching = { teach.blocksTasks() },
            onTeachingBlocked = {
                android.widget.Toast.makeText(app, tr(R.string.teach_blocked_task), android.widget.Toast.LENGTH_SHORT).show()
            },
            voiceReady = voiceSettings.state.map { it.enabled && it.choice != null }
                .stateIn(appScope, SharingStarted.Eagerly, voiceSettings.state.value.enabled && voiceSettings.state.value.choice != null),
            autoRead = voiceSettings.state.map { it.enabled && it.autoRead }
                .stateIn(appScope, SharingStarted.Eagerly, voiceSettings.state.value.let { it.enabled && it.autoRead }),
            voicePlayback = voicePlayer.state,
            speakText = { text -> chatMedia.speak(text) },
            stopVoice = { voicePlayer.stop() },
            voiceFailed = voicePlayer::fail,
            projectStore = projects,
            projectDeletionImpact = projectDeleter::impact,
            removeProject = { pid ->
                projectDeleter.memberConversationIds(pid).forEach(followUpQueue::dropConversation)
                projectDeleter.delete(pid)
            },
            workspaceResolver = workspaceResolver,
            // 对话区是纯聊天:不装配 DeskChatDeps、不接前台/任务账本,只注入没有工具的聊天 brain。
            // 跨区只能由用户显式点「交给干事」走 WorkCenter.handover;Work 区自己的前台在 WorkCenter 侧装配。
            desk = null,
            pureChat = true,
            chatBrain = { id, mainOverride -> com.wangzan101.mika.frontdesk.chatBrain(app, id, mainOverride) },
            chatTitle = { id, first -> com.wangzan101.mika.frontdesk.titleDeskConversation(app, id, first) },
        )
}
