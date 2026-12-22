package com.wangzan101.mika.work

import android.net.Uri
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.cap.sandbox.AndroidSandbox
import com.wangzan101.mika.cap.sandbox.Attachments
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.sandbox.SandboxState
import com.wangzan101.mika.chat.AndroidBranchWorkspace
import com.wangzan101.mika.chat.BranchWorkspace
import com.wangzan101.mika.chat.RetryAttachmentStatus
import com.wangzan101.mika.chat.ui.ChatReduce
import com.wangzan101.mika.core.agent.DeskTurn
import com.wangzan101.mika.core.agent.QuoteMessage
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.frontdesk.DISPATCH_DEDUPE_MS
import com.wangzan101.mika.core.frontdesk.DeskTools
import com.wangzan101.mika.core.model.ModelName
import com.wangzan101.mika.core.trigger.ReminderContext
import com.wangzan101.mika.core.trigger.ReminderLaunch
import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.core.trigger.TriggerSource
import com.wangzan101.mika.frontdesk.DeskLine
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.task.TriggerRuntime
import com.wangzan101.mika.ui.zone.CONVERSATION_ZONE_WORK
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.util.UUID

/** 用户显式「交给干事」时交出的原话和附件;目标线程为空时由干事区新建一条 work 线程。 */
data class HandoverRequest(
    val text: String,
    val sourceConversationId: String? = null,
    val attachmentPaths: List<String> = emptyList(),
    val targetThreadId: String? = null,
    val note: String = "",
    val asReminder: Boolean = false,
)

sealed interface HandoverResult {
    /** 已派给后台(走现有前台账本/查重/卡片/标题);[workThreadId] 是承接它的干事线程。 */
    data class Dispatched(val workThreadId: String) : HandoverResult

    /** 30 秒内同一段原话已经交过,这次没有重复派。 */
    data class Duplicate(val workThreadId: String) : HandoverResult

    /** 已按固定提醒存下;不启动任务,不调模型。 */
    data class ReminderScheduled(val workThreadId: String, val triggerId: String) : HandoverResult

    data class Failed(val reason: String) : HandoverResult
}

/** 派单端口:真实实现走现有前台执行器(见 [AppWorkDispatch]);测试可换成假的。 */
internal interface WorkDispatch {
    suspend fun dispatch(
        threadId: String,
        text: String,
        attachmentPaths: List<String>,
        sourceConversationId: String?,
        note: String,
        dedupe: Boolean,
    ): HandoverResult

    suspend fun scheduleReminder(threadId: String, text: String): HandoverResult
}

/**
 * 对话 → 干事的唯一通道。只从可见界面的「交给干事」确认面板进;不接通知、提醒广播或模型工具。
 *
 * 职责:
 * - 30 秒内同一会话的同一段原话只交一次;连点/重试返回 [HandoverResult.Duplicate],不再派;
 * - 选/新建 work 线程(写 `.zone=work`);
 * - 把原话、附件和 note 交给 [WorkDispatch](真实实现走 DeskToolExecutor/FrontDesk 账本,不绕过);
 * - `asReminder=true` 时只排一个固定提醒,不启动任务,不伪造 triggerId。
 */
class HandoverOps internal constructor(
    private val threads: WorkThreads,
    private val clock: () -> Long,
    private val dispatch: WorkDispatch,
) {
    constructor(app: MikaApp, threads: WorkThreads) : this(threads, System::currentTimeMillis, AppWorkDispatch(app))

    /** 查重和派单要连着做:同一段话并发交两次时,后一个等前一个落定后看到重复。 */
    private val gate = Mutex()
    private val lock = Any()
    private val recent = HashMap<String, Recent>()

    private data class Recent(val at: Long, val workThreadId: String)

    suspend fun handover(request: HandoverRequest): HandoverResult = gate.withLock {
        val text = request.text.trim()
        val paths = request.attachmentPaths.filter { it.isNotBlank() }
        if (text.isEmpty() && paths.isEmpty()) return@withLock HandoverResult.Failed(tr(R.string.work_handover_empty))
        if (request.asReminder && text.isEmpty()) return@withLock HandoverResult.Failed(tr(R.string.work_handover_reminder_needs_text))
        val key = dedupeKey(request, text, paths)
        val now = clock()
        val seen = synchronized(lock) {
            val stale = recent.entries.filter { now - it.value.at > DISPATCH_DEDUPE_MS }.map { it.key }
            stale.forEach { recent.remove(it) }
            recent[key]?.takeIf { now - it.at <= DISPATCH_DEDUPE_MS }?.workThreadId
        }
        if (seen != null) return@withLock HandoverResult.Duplicate(seen)

        // 先定线程再派;查重在前面,重复点不会凭空建出一条空线程。
        val target = request.targetThreadId?.trim()?.takeIf(String::isNotEmpty)
        val workThreadId = when {
            target == null -> threads.create()
            threads.exists(target) || threads.zone(target) == CONVERSATION_ZONE_WORK -> {
                threads.ensure(target)
                target
            }
            else -> return@withLock HandoverResult.Failed(tr(R.string.work_handover_no_thread))
        }
        val result = try {
            if (request.asReminder) dispatch.scheduleReminder(workThreadId, text)
            else dispatch.dispatch(workThreadId, text, paths, request.sourceConversationId, request.note, dedupe = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            HandoverResult.Failed(e.message ?: tr(R.string.work_handover_failed))
        }
        if (result is HandoverResult.Dispatched || result is HandoverResult.Duplicate || result is HandoverResult.ReminderScheduled) {
            synchronized(lock) { recent[key] = Recent(now, workThreadId) }
        }
        result
    }

    /**
     * 干事区内部输入:走同一派单端口和账本,但**不做 30 秒查重**。只由 Work 区可见 UI 的输入框调用。
     * 已有内容的对话区线程不在这里改成 work(避免把普通聊天当干事线程复用)。
     */
    internal suspend fun sendFromWork(threadId: String, text: String, attachmentPaths: List<String>): HandoverResult {
        val clean = text.trim()
        val paths = attachmentPaths.filter { it.isNotBlank() }
        if (clean.isEmpty() && paths.isEmpty()) return HandoverResult.Failed(tr(R.string.work_handover_empty))
        if (threadId.isBlank()) return HandoverResult.Failed(tr(R.string.work_handover_no_thread))
        if (threads.exists(threadId) && threads.zone(threadId) != CONVERSATION_ZONE_WORK) {
            return HandoverResult.Failed(tr(R.string.work_handover_wrong_zone))
        }
        threads.ensure(threadId)
        if (!threads.exists(threadId)) threads.markWork(threadId)
        return try {
            dispatch.dispatch(threadId, clean, paths, sourceConversationId = null, note = "", dedupe = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            HandoverResult.Failed(e.message ?: tr(R.string.work_handover_failed))
        }
    }

    private fun dedupeKey(request: HandoverRequest, text: String, paths: List<String>): String {
        val source = request.sourceConversationId.orEmpty()
        val key = if (text.isNotEmpty()) text else paths.joinToString("\u001f") { it.substringAfterLast('/') }
        return "$source\u0000$key"
    }
}

/**
 * 真实派单:原话交给这条 work 线程现有的前台工具执行器(文字走 `dispatch_task`,带附件走 `dispatchWithFiles`),
 * 由它核对原话、查重、记 [DeskLine]/FrontDesk 账本并交给任务服务;附件先复制进子任务工作区。
 * 派出去之后把这一轮用户原话和任务编号写进 work 线程(卡片从这里长出来),不写对话区。
 */
internal class AppWorkDispatch(
    private val app: MikaApp,
    private val clock: () -> Long = System::currentTimeMillis,
) : WorkDispatch {
    override suspend fun dispatch(
        threadId: String,
        text: String,
        attachmentPaths: List<String>,
        sourceConversationId: String?,
        note: String,
        dedupe: Boolean,
    ): HandoverResult {
        val line = app.deskTurns.line(threadId)
        val typed = line.remember(text)
        val executor = app.desks.executor(threadId, line.words)
        val sourceId = sourceConversationId?.takeIf { it.isNotBlank() } ?: threadId
        val paths = attachmentPaths.filter { it.isNotBlank() }
        val files = if (paths.isEmpty()) null else resolveAttachments(sourceId, paths)
        if (paths.isNotEmpty() && files == null) {
            val reason = tr(R.string.work_attachments_not_ready)
            persistTurn(line, displayText(text, paths, null), note = reason)
            return HandoverResult.Failed(reason)
        }
        val title = titleFor(text, files?.map { it.first }.orEmpty())
        return try {
            val result = when {
                files != null -> executor.dispatchWithFiles(typed, title) { child ->
                    val copied = copyAttachments(sourceId, child, files) ?: return@dispatchWithFiles null
                    val withFiles = ChatReduce.withAttachments(text, copied)
                    when {
                        note.isBlank() -> withFiles
                        withFiles.isBlank() -> note.trim()
                        else -> withFiles + "\n\n" + note.trim()
                    }
                }
                // 对话区的显式交接:保留现有 dispatch 的原话核对、30 秒查重、note 和标题。
                dedupe -> executor.execute(DeskTools.DISPATCH, buildJsonObject {
                    put("words", typed.ifBlank { text })
                    if (note.isNotBlank()) put("note", note.trim())
                    if (title.isNotBlank()) put("title", title)
                })
                // 干事区内部输入:不走 30 秒查重,但仍由同一执行器/账本/端口派单。
                else -> executor.dispatchWithFiles(typed, title) { _ ->
                    val words = typed.ifBlank { text.trim() }
                    if (note.isBlank()) words else words + "\n\n" + note.trim()
                }
            }
            when (result.string("status")) {
                "started", "queued" -> {
                    val taskId = result.string("task_id")
                    persistTurn(line, displayText(text, paths, files), deskTasks = listOfNotNull(taskId))
                    HandoverResult.Dispatched(threadId)
                }
                "already_dispatched" -> HandoverResult.Duplicate(threadId)
                else -> {
                    val reason = failureReason(result.string("reason") ?: result.string("status"))
                    persistTurn(line, displayText(text, paths, files), note = reason)
                    HandoverResult.Failed(reason)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val reason = e.message ?: tr(R.string.work_handover_failed)
            persistTurn(line, displayText(text, paths, files), note = reason)
            HandoverResult.Failed(reason)
        }
    }

    /** 把执行器/任务的内部原因码换成给用户看的原因;不认识的原样留着便于定位。 */
    private fun failureReason(raw: String?): String = when (raw) {
        "files_not_ready" -> tr(R.string.work_attachments_not_ready)
        null, "", "failed", "dispatch_error", "start_failed", "words_not_verified", "rejected" -> tr(R.string.work_handover_failed)
        else -> raw
    }

    override suspend fun scheduleReminder(threadId: String, text: String): HandoverResult {
        val content = text.trim()
        if (content.isEmpty()) return HandoverResult.Failed(tr(R.string.work_handover_reminder_needs_text))
        return try {
            val id = "handover-" + UUID.randomUUID()
            val trigger = TriggerDefinition(
                id = id,
                threadId = threadId,
                goal = content,
                nextAtMs = clock() + REMINDER_DEFAULT_DELAY_MS,
                reminderText = content,
                reminderContext = ReminderContext.None,
                reminderLaunch = ReminderLaunch.OpenPlan,
                reminderLinkGoal = null,
                source = TriggerSource.User,
            )
            TriggerRuntime.schedule(app, trigger)
            // 设为提醒不启动任务,但原话仍写进 work 线程,提醒列表和线程历史里都看得到它。
            persistTurn(app.deskTurns.line(threadId), content)
            HandoverResult.ReminderScheduled(threadId, id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            HandoverResult.Failed(e.message ?: tr(R.string.work_handover_failed))
        }
    }

    /**
     * 把附件准备成源工作区里的沙箱路径:内容地址先进源工作区 inbox/,已是沙箱路径的核对可读并取大小。
     * 有任何一项准备不了就返回 null(整件不派,不丢掉一部分附件静默开跑)。
     */
    private suspend fun resolveAttachments(sourceId: String, paths: List<String>): List<Pair<String, Long>>? =
        withContext(Dispatchers.IO) {
            try {
                val dirs = SandboxDirs(app)
                val key = app.workspaceResolver.resolve(sourceId)
                val root = dirs.workspace(key)
                val sandbox = AndroidSandbox(app, SandboxState.get(app))
                val out = ArrayList<Pair<String, Long>>(paths.size)
                for (path in paths) {
                    val clean = path.trim()
                    if (clean.startsWith("content://")) {
                        val imported = Attachments.importInto(
                            app, listOf(Uri.parse(clean)), root, dirs.gate, dirs.tree,
                            freeBytes = sandbox::freeBytes, workspaceBytes = { sandbox.workspaceBytes(key) },
                        )
                        if (imported.rejected.isNotEmpty() || imported.added.size != 1) return@withContext null
                        out += imported.added.single()
                    } else {
                        val rel = clean.removePrefix("/workspace/")
                        if (!clean.startsWith("/workspace/")) return@withContext null
                        val size = runCatching { dirs.gate.openRead(root, rel).use { it.size } }.getOrNull()
                            ?: return@withContext null
                        out += clean to size
                    }
                }
                out
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }

    private suspend fun copyAttachments(sourceId: String, child: String, files: List<Pair<String, Long>>): List<Pair<String, Long>>? {
        val maxBytes = maxOf(BranchWorkspace.DEFAULT_MAX_BYTES, files.sumOf { it.second })
        val copied = AndroidBranchWorkspace(app).copyInboxForRetry(sourceId, child, files.map { it.first }, maxBytes)
        if (copied.size != files.size || copied.any { it.status != RetryAttachmentStatus.COPIED || it.sizeBytes == null }) return null
        return copied.map { it.path to it.sizeBytes!! }
    }

    private fun displayText(text: String, paths: List<String>, files: List<Pair<String, Long>>?): String {
        val clean = text.trim()
        if (clean.isNotEmpty()) return clean
        val names = (files?.map { it.first } ?: paths).joinToString("、") { it.substringAfterLast('/') }
        return names
    }

    private fun titleFor(text: String, files: List<String>): String {
        val words = QuoteMessage.words(text).trim()
        val names = files.joinToString("、") { it.substringAfterLast('/') }
        return ModelName.accept(words, ModelName.Task)
            ?: ModelName.accept(names, ModelName.Task)
            ?: words.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(40)?.trim().orEmpty()
                .ifBlank { names.take(40).trim() }
    }

    /** 把用户这句话和派出去的任务写进 work 线程;不写对话区,也不自动写任何汇报。 */
    private suspend fun persistTurn(line: DeskLine, text: String, note: String? = null, deskTasks: List<String> = emptyList()) {
        if (text.isBlank()) return
        runCatching {
            val now = clock()
            line.persist(
                Turn(
                    text, "", DeskTurn.STATUS, note = note, runId = DeskTurn.RUN_PREFIX + UUID.randomUUID(),
                    atMs = now, deskTasks = deskTasks,
                ),
            )
        }
    }

    private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull

    private companion object {
        /** 设为提醒没有指定时间时默认一小时后;用户可在提醒编辑里改。 */
        const val REMINDER_DEFAULT_DELAY_MS = 60L * 60L * 1000L
    }
}
