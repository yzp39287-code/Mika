package com.wangzan101.mika

import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.sandbox.ShareExporter
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.media.ChatMedia
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** 启动时的一件后台杂务:清上次进程留下的东西、做一次性的整理。在 [dispatcher] 上跑。 */
internal class StartupChore(val dispatcher: CoroutineDispatcher, val run: suspend () -> Unit)

/** 在 [scope] 里各自起一个协程跑 [chores]:每件在自己的调度器上、互不等待,一件失败不影响别的。 */
internal fun runStartupChores(scope: CoroutineScope, chores: List<StartupChore>) {
    for (chore in chores) scope.launch(chore.dispatcher) { runCatching { chore.run() } }
}

/** 启动时要跑的杂务;每件各自起一个协程。 */
internal fun MikaApp.startupChores(): List<StartupChore> {
    val io = Dispatchers.IO
    val default = Dispatchers.Default
    return listOf(
        // 这几件原来就在同一个协程里先后做,保持在一起
        StartupChore(io) {
            // 上次进程在复制或绑定分享草稿途中退出时留下的临时文件;目录至多保留一份有效草稿。正在导入的附件它会留着。
            runCatching { sharedDrafts.cleanup() }
            // 个人助手已退役:它的长期主对话搬成侧栏里一条普通对话
            runCatching { com.wangzan101.mika.chat.PersonalHistoryImport.run(filesDir, conversations, getString(R.string.personal_history_title)) }
                .onFailure { MikaLog.w("MikaImport", "Could not import personal assistant history", it) }
            runCatching { com.wangzan101.mika.task.AndroidDeviceFiles.cleanupStaging(SandboxDirs(this)) }
                .onFailure { MikaLog.w("MikaImport", "Could not clean device import staging", it) }
        },
        // 上次导出写到一半被杀留下的空壳条目
        StartupChore(default) { ShareExporter(this).cleanPending() },
        // 上次分享图片、视频复制到一半被杀留下的空壳条目
        StartupChore(default) { com.wangzan101.mika.media.ShareFileExporter(this).cleanPending() },
        // 上次进程留下的视频播放副本
        StartupChore(io) { File(cacheDir, ChatMedia.VIDEO_PLAY_DIR).deleteRecursively() },
    )
}
