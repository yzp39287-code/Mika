package com.wangzan101.mika.work

import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.cap.calendar.CalendarRepository
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.ui.zone.CONVERSATION_ZONE_WORK

/**
 * 干事区的聚合入口:线程、显式交接、只读日历,以及只给 Work 可见 UI 用的任务动作。
 * 任务动作不接通知/闹钟广播;通知与提醒绝不从这里或自动跨区调用 [TaskService]。
 */
class WorkCenter private constructor(val app: MikaApp) {
    val threads: WorkThreads = WorkThreads(app.conversations)
    val handover: HandoverOps = HandoverOps(app, threads)
    val calendar: CalendarRepository = CalendarRepository(app)

    /** 回到 Work 页时刷新只读日历缓存(任务中心本身跟进程流实时更新)。 */
    fun refresh() {
        calendar.invalidate()
    }

    /**
     * Work 区内部输入:在 work 线程里交办。走和显式交接相同的派单端口/账本,
     * 但不做「对话区交给干事」的 30 秒查重(那是跨区按钮的防连点规则)。
     */
    suspend fun send(threadId: String, text: String, attachmentPaths: List<String> = emptyList()): HandoverResult {
        val id = threadId.trim().ifEmpty { threads.create() }
        return handover.sendFromWork(id, text, attachmentPaths)
    }

    /** Work 区内部任务动作(只给 Work 区可见 UI 用):在 work 线程里开始一件任务。 */
    fun startTask(goal: String, threadId: String): Boolean {
        val clean = goal.trim()
        val id = threadId.trim()
        if (clean.isEmpty() || id.isEmpty()) return false
        // 有内容的对话区线程不在这里改成干事线程;新建/已在干事区的线程才放行。
        if (threads.exists(id) && threads.zone(id) != CONVERSATION_ZONE_WORK) return false
        threads.ensure(id)
        if (!threads.exists(id)) threads.markWork(id)
        return try {
            TaskService.start(app, clean, id)
            true
        } catch (e: Exception) {
            false
        }
    }

    /** 停下这条 work 线程当前那次运行(只由可见 UI 按钮调用)。 */
    fun cancel(conversationId: String) {
        app.taskState.run(conversationId)?.key?.let { TaskService.cancel(app, it) }
    }

    /** 继续这条 work 线程被挪走的运行(只由可见 UI 按钮调用)。 */
    fun resume(conversationId: String) {
        app.taskState.run(conversationId)?.key?.let { TaskService.resume(app, it) }
    }

    /** 让任务服务切到这条 work 线程的运行画面。 */
    fun show(conversationId: String) {
        app.taskState.show(conversationId)
    }

    companion object {
        @Volatile
        private var instance: WorkCenter? = null

        fun of(app: MikaApp): WorkCenter =
            instance ?: synchronized(this) {
                instance ?: WorkCenter(app).also { instance = it }
            }
    }
}
