package com.wangzan101.mika.core.self

import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.action.ActionRisk
import com.wangzan101.mika.core.action.Risk as ApprovalRisk
import com.wangzan101.mika.core.tool.AgentTool
import com.wangzan101.mika.core.tool.ArgError
import com.wangzan101.mika.core.tool.Args
import com.wangzan101.mika.core.tool.Concurrency
import com.wangzan101.mika.core.tool.Risk
import com.wangzan101.mika.core.tool.ToolContext
import com.wangzan101.mika.core.tool.ToolDef
import com.wangzan101.mika.core.tool.ToolExecution
import com.wangzan101.mika.core.tool.Verb
import com.wangzan101.mika.core.tool.argStr
import com.wangzan101.mika.core.tool.bool
import com.wangzan101.mika.core.tool.fail
import com.wangzan101.mika.core.tool.ok
import com.wangzan101.mika.core.tool.str
import com.wangzan101.mika.core.workspace.SandboxPaths
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * 自身工具:读自身状态、打开自己的页面/文件、发通知、写剪贴板。
 *
 * 这些工具不动屏幕(offScreen),不经过手机/网页那套屏幕关卡;只给手机上、有用户的 UI 主任务,
 * 敏感动作还要在 execute 里用 [com.wangzan101.mika.core.tool.AskPort] 当次问用户。
 * 手机工具仍然不能碰 Mika 自己的包(见 ConfirmDecision.ownApp),这里不是绕过它,而是另一条正门。
 */
internal interface SelfTool : AgentTool {
    override val offScreen: Boolean get() = true
    override fun available(ctx: ToolContext) = ctx.config.self != null
}

private fun port(ctx: ToolContext): SelfPort =
    ctx.config.self ?: error("self tools are only offered to UI tasks")

private fun operate(ctx: ToolContext): SelfPort =
    ctx.config.selfOperate ?: error("self tools are only offered to UI tasks")

/** 只读:自身状态。 */
internal object MikaStatus : SelfTool {
    override val verb = Verb.SelfStatus
    override val label = "查看自身状态"
    override val risk = Risk.Read
    /** 只读、不碰屏幕;走只读调用那条路,不经过写操作入口。 */
    override val offScreen = false
    override val concurrency = Concurrency.ParallelSafe
    override val def = ToolDef("mika_status", Prompts.tool("mika_status"))

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val status = port(ctx).status()
        return ok { put("status", status.toJson()) }
    }
}

/** 打开 Mika 自己的一页;只改用户眼前的页面,不改任何设置。 */
internal object MikaOpenScreen : SelfTool {
    override val verb = Verb.SelfOpenScreen
    override val label = "打开 Mika 的页面"
    override val risk = Risk.Write
    override val def = ToolDef(
        "mika_open_screen",
        Prompts.tool("mika_open_screen"),
        mapOf(
            "screen" to str("Which Mika screen to open.", SelfScreen.entries.map { it.wire }),
            "note" to str("Optional short reason shown to the user, in the user's language."),
        ),
        listOf("screen"),
    )

    override fun available(ctx: ToolContext) = ctx.config.selfOperate != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val wire = a.str("screen")!!
        val screen = SelfScreen.of(wire) ?: throw ArgError("screen", "must be one of ${SelfScreen.entries.joinToString("|") { it.wire }}")
        val note = a.str("note", max = 200)
        return ToolExecution(operate(ctx).openScreen(screen, note).toJson())
    }
}

/** 用 App 内查看器打开工作区里的文件。 */
internal object MikaOpenFile : SelfTool {
    override val verb = Verb.SelfOpenFile
    override val label = "打开文件"
    override val risk = Risk.Write
    override val def = ToolDef(
        "mika_open_file",
        Prompts.tool("mika_open_file"),
        mapOf(
            "path" to str("Sandbox path of a file under /workspace, e.g. /workspace/out/report.pdf."),
            "name" to str("Optional display name; defaults to the file name."),
        ),
        listOf("path"),
    )

    override fun available(ctx: ToolContext) = ctx.config.selfOperate != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val path = a.str("path", max = 1000)!!
        if (!path.startsWith(SandboxPaths.WORKSPACE + "/") || path.split('/').any { it == ".." }) {
            return fail("invalid_path", "path must be a file under ${SandboxPaths.WORKSPACE}/")
        }
        val name = a.str("name", max = 200)
        return ToolExecution(operate(ctx).openFile(path, name).toJson())
    }
}

/** 给用户发一条通知;每任务最多 3 条。 */
internal object MikaNotify : SelfTool {
    override val verb = Verb.SelfNotify
    override val label = "发通知"
    override val risk = Risk.Write
    override val def = ToolDef(
        "mika_notify",
        Prompts.tool("mika_notify"),
        mapOf(
            "title" to str("Short notification title, in the user's language."),
            "body" to str("What happened, in one or two sentences, in the user's language."),
            "screen" to str("Optional Mika screen to open from the notification.", SelfScreen.entries.map { it.wire }),
        ),
        listOf("title", "body"),
    )

    override fun available(ctx: ToolContext) = ctx.config.selfOperate != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        if (ctx.selfNotifies >= MAX_NOTIFY) return fail("rate_limited", "At most $MAX_NOTIFY notifications per task.")
        val title = a.str("title", max = 120)!!
        val body = a.str("body", max = 500)!!
        val screen = a.str("screen")?.let { wire ->
            SelfScreen.of(wire) ?: throw ArgError("screen", "must be one of ${SelfScreen.entries.joinToString("|") { it.wire }}")
        }
        val result = operate(ctx).notify(title, body, screen)
        if (result.notified) ctx.selfNotifies++
        return ToolExecution(result.toJson())
    }

    private const val MAX_NOTIFY = 3
}

/** 写剪贴板;不读。 */
internal object MikaCopy : SelfTool {
    override val verb = Verb.SelfCopy
    override val label = "复制文字"
    override val risk = Risk.Write
    override val def = ToolDef(
        "mika_copy",
        Prompts.tool("mika_copy"),
        mapOf("text" to str("The text to put on the clipboard.")),
        listOf("text"),
    )

    override fun available(ctx: ToolContext) = ctx.config.selfOperate != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val text = a.str("text", max = 4000)!!
        if (!operate(ctx).copy(text)) return fail("copy_failed", "The clipboard is not available.")
        return ok { put("copied", text.length) }
    }
}

/** 用户浏览器此刻的页面;只读。 */
internal object MikaUserPage : SelfTool {
    override val verb = Verb.SelfUserPage
    override val label = "查看正在看的网页"
    override val risk = Risk.Read
    override val offScreen = false
    override val concurrency = Concurrency.ParallelSafe
    override val def = ToolDef("mika_user_page", Prompts.tool("mika_user_page"))

    override fun available(ctx: ToolContext) = ctx.config.selfOperate != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = operate(ctx).browserState()
        return ok {
            put("pageOpen", state.pageOpen)
            state.host?.let { put("host", it) }
            state.title?.let { put("title", it) }
            state.url?.let { put("url", it) }
            put("loaned", state.loaned)
            put("multiTab", state.multiTab)
        }
    }
}

/** 用户说登录好了:核对一次并记下登录状态。 */
internal object MikaConfirmLogin : SelfTool {
    override val verb = Verb.SelfConfirmLogin
    override val label = "核对登录"
    override val risk = Risk.Write
    override val logged = true
    override val def = ToolDef("mika_confirm_login", Prompts.tool("mika_confirm_login"))

    override fun available(ctx: ToolContext) = ctx.config.selfOperate != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution =
        ToolExecution(operate(ctx).confirmLogin().toJson())
}

internal object SelfGroup {
    val tools: List<AgentTool> = listOf(
        MikaStatus, MikaOpenScreen, MikaOpenFile, MikaNotify, MikaCopy,
        MikaUserPage, MikaConfirmLogin,
    )
}
