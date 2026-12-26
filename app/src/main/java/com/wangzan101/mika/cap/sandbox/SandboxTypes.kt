package com.wangzan101.mika.cap.sandbox

import com.wangzan101.mika.core.workspace.DEVICE_DOWNLOAD_ROOT
import com.wangzan101.mika.core.workspace.SandboxPaths
import java.security.MessageDigest

/** 单个工作区上限的默认档(4 GiB);设置里的默认档位、附件导入的默认上限都取这一个值。 */
const val SANDBOX_WORKSPACE_MAX_BYTES = 4L shl 30

/**
 * 工作区文件层的状态(Linux 运行环境已随精简移除,文件层本身始终可用):
 * 保留原来的形状,供设置/诊断/自检按需显示。
 */
sealed interface SandboxStatus {
    data class Unsupported(val reason: String) : SandboxStatus
    data object NotInstalled : SandboxStatus
    data class Installing(val percent: Int, val step: String) : SandboxStatus
    data class Ready(val network: Boolean = false) : SandboxStatus
    data class Broken(val reason: String) : SandboxStatus
}

/** Opaque /folders paths are tool identifiers, never Linux mount points or host paths. */
interface FolderFiles {
    fun read(path: String): ByteArray
    /** Null expectedHash creates only; an existing file requires the hash returned by read_file. */
    fun write(path: String, content: ByteArray, expectedHash: String?, append: Boolean): ByteArray

    companion object {
        const val DOWNLOAD = DEVICE_DOWNLOAD_ROOT
        const val MAX_BYTES = 1_048_576
        fun owns(path: String) = path == "/folders" || path.startsWith("/folders/")
        fun hash(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        fun parts(path: String): List<String> {
            val parts = path.removePrefix("/folders/").split('/')
            if (!path.startsWith("/folders/") || path.length > 4096 || parts.any {
                it.isEmpty() || it == "." || it == ".." || it.length > 255 || it.any { c -> c.code < 32 || c == '\\' }
            }) throw com.wangzan101.mika.core.workspace.SandboxError("invalid_folder_path", "Use a path returned by list_device_files, without traversal segments.", true)
            return parts
        }
    }
}

/** 存到「下载/Mika」与放进对话的文件名规则(原 core 的 ShareRules,随沙箱命令层迁到 App 文件层)。 */
object ShareRules {
    const val MAX_BYTES = 100L shl 20

    fun plainName(n: String): Boolean = SandboxPaths.plainName(n)

    /** 文件名上限 255 字节(UTF-8),留出系统加「 (n)」序号的余地。 */
    const val NAME_MAX_BYTES = 240

    /** 按 UTF-8 字节(和可选的字数)截短,保留扩展名(扩展名本身太长时不保留),不劈开字符。 */
    fun fitName(name: String, maxBytes: Int = NAME_MAX_BYTES, maxChars: Int = Int.MAX_VALUE): String {
        fun bytes(t: String) = t.toByteArray(Charsets.UTF_8).size
        fun chars(t: String) = t.codePointCount(0, t.length)
        if (bytes(name) <= maxBytes && chars(name) <= maxChars) return name
        val dot = name.lastIndexOf('.')
        val ext = if (dot > 0) name.substring(dot) else ""
        val keepExt = ext.isNotEmpty() && bytes(ext) <= 32 && chars(ext) < maxChars
        val base = if (keepExt) name.substring(0, dot) else name
        val roomBytes = maxBytes - if (keepExt) bytes(ext) else 0
        val roomChars = if (maxChars == Int.MAX_VALUE) Int.MAX_VALUE else maxChars - if (keepExt) chars(ext) else 0
        val sb = StringBuilder()
        var used = 0
        var count = 0
        var i = 0
        while (i < base.length && count < roomChars) {
            val cp = base.codePointAt(i)
            val n = bytes(String(Character.toChars(cp)))
            if (used + n > roomBytes) break
            sb.appendCodePoint(cp)
            used += n
            count++
            i += Character.charCount(cp)
        }
        return sb.toString() + if (keepExt) ext else ""
    }

    fun hiddenChar(cp: Int): Boolean = SandboxPaths.hiddenChar(cp)
}
