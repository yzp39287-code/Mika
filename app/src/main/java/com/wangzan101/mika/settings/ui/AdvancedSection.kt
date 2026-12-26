package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.R
import com.wangzan101.mika.cap.sandbox.WorkspaceUsage
import com.wangzan101.mika.chat.ui.ChatCopy
import com.wangzan101.mika.i18n.tr
import java.util.Locale

/**
 * 工作区文件的文案(纯函数,便于测试)。运行环境对用户是看不见的实现细节(产品决定):
 * 字面上只说「工作区」,不出现沙箱、Linux、PRoot、Alpine 等技术名词。
 */
object SandboxCopy {
    /** 工作区那一行的名字:项目工作区标明项目共用;普通对话用标题,删了的写明。 */
    fun workspaceTitle(w: WorkspaceUsage): String {
        val name = w.title?.let(ChatCopy::plainTitle)?.takeIf(String::isNotBlank) ?: tr(R.string.sandbox_usage_deleted_chat)
        return if (w.projectId != null) "${tr(R.string.chat_project_shared)} · $name" else name
    }

    /** 字节数按人看得懂的单位写;四舍五入后会到 1024 的,改按上一档写(和附件大小的写法一致)。 */
    fun size(bytes: Long): String = when {
        // MB 留一位小数,1023.95 MiB 起会写成 1024.0
        bytes >= (1L shl 30) - (1L shl 20) / 20 -> "%.1f GB".format(Locale.ROOT, bytes.toDouble() / (1L shl 30))
        // KB 不留小数,1023.5 KiB 起会写成 1024
        bytes >= (1L shl 20) - 512 -> "%.1f MB".format(Locale.ROOT, bytes.toDouble() / (1L shl 20))
        bytes >= 1L shl 10 -> "%.0f KB".format(Locale.ROOT, bytes.toDouble() / (1L shl 10))
        else -> "$bytes B"
    }
}
