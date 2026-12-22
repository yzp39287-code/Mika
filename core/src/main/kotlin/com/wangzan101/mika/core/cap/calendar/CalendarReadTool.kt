package com.wangzan101.mika.core.cap.calendar

import com.wangzan101.mika.core.capability.Capability
import com.wangzan101.mika.core.capability.CapabilityKey
import com.wangzan101.mika.core.capability.CapabilityStatus
import com.wangzan101.mika.core.capability.PromptEnv
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.tool.AgentTool
import com.wangzan101.mika.core.tool.ArgError
import com.wangzan101.mika.core.tool.Args
import com.wangzan101.mika.core.tool.Entry
import com.wangzan101.mika.core.tool.Risk
import com.wangzan101.mika.core.tool.ToolContext
import com.wangzan101.mika.core.tool.ToolDef
import com.wangzan101.mika.core.tool.ToolExecution
import com.wangzan101.mika.core.tool.Verb
import com.wangzan101.mika.core.tool.bool
import com.wangzan101.mika.core.tool.fail
import com.wangzan101.mika.core.tool.int
import com.wangzan101.mika.core.tool.invalid
import com.wangzan101.mika.core.tool.str
import kotlinx.coroutines.CancellationException
import java.time.ZoneId

/**
 * 只读日历能力:一个 `calendar_read` 工具,数据全经 [CalendarReadPort] 取。
 * 端口没接上时工具照样登记,调用如实报 calendar_unavailable,绝不编造日程;
 * 结果只进这次调用,不写记忆、不落盘。
 */
internal class CalendarCapability(val port: CalendarReadPort?) : Capability {
    override val id = CALENDAR
    override fun status() = if (port != null) CapabilityStatus.Available else CapabilityStatus.Unavailable("no calendar reader")
    override fun tools(): List<AgentTool> = CalendarGroup.tools
    override fun sections(env: PromptEnv): List<String> =
        if (env.isOpen(id) && tools().any { it.name in env.offered }) listOf(env.gate(Prompts.capability(CALENDAR))) else emptyList()
    override fun onTaskStart(ctx: ToolContext) { ctx[KEY] = this }
    companion object { val KEY = CapabilityKey<CalendarCapability>(CALENDAR) }
}

internal object CalendarGroup {
    val tools: List<AgentTool> = listOf(CalendarRead)
}

private object CalendarRead : AgentTool {
    override val verb = Verb.CalendarRead
    override val capability = CALENDAR
    override val risk = Risk.Read
    override val entry = Entry.Alone
    /** 不动屏幕:不过锁屏关卡、不占触控权。 */
    override val offScreen = true
    override val def = ToolDef("calendar_read", Prompts.tool("calendar_read"), mapOf(
        "from" to str("Start of the range: ISO date (2026-12-22), date-time (2026-12-22T09:00 or 2026-12-22T09:00+08:00) or epoch milliseconds. Defaults to the start of today."),
        "to" to str("End of the range, same forms as from; a date includes that whole day. Defaults to the end of the day `from` falls in."),
        "query" to str("Optional text to match against event titles and locations (descriptions only when include_details is true). At most 80 characters."),
        "limit" to int("Maximum events to return, 1-${CalendarAgenda.MAX_LIMIT} (default ${CalendarAgenda.DEFAULT_LIMIT}).", 1, CalendarAgenda.MAX_LIMIT),
        "include_details" to bool("Also return each event's location and description (truncated). Default false."),
    ), emptyList())

    override fun available(ctx: ToolContext) = ctx[CalendarCapability.KEY] != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val query = a.str("query", max = CalendarAgenda.QUERY_MAX)
        val limit = a.int("limit", 1, CalendarAgenda.MAX_LIMIT) ?: CalendarAgenda.DEFAULT_LIMIT
        val details = a.bool("include_details", false)
        val zone = ZoneId.systemDefault()
        val window = try {
            CalendarAgenda.window(zone, a.str("from", max = 64), a.str("to", max = 64))
        } catch (e: CalendarAgenda.RangeError) {
            return invalid(ArgError("from", e.message ?: "invalid time range"))
        }
        val port = ctx[CalendarCapability.KEY]?.port
            ?: return fail("calendar_unavailable", "No calendar reader is connected on this device; do not guess the user's schedule.", recoverable = false)
        val result = try {
            // 给提供方的窗口前后各扩一天,拿到后按窗口严格裁剪
            port.query(CalendarAgenda.providerWindow(window), query, limit, details)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            return fail("permission_missing", PERMISSION_MISSING)
        } catch (e: Exception) {
            return fail("calendar_unavailable", e.message ?: e.javaClass.simpleName)
        }
        return when (result) {
            is CalendarReadResult.Ok -> {
                val view = CalendarAgenda.select(result.events, window, query, limit, details)
                ToolExecution(CalendarAgenda.toolJson(view.copy(truncated = view.truncated || result.truncated), details))
            }
            CalendarReadResult.PermissionMissing -> fail("permission_missing", PERMISSION_MISSING)
            is CalendarReadResult.Unavailable -> fail("calendar_unavailable", result.reason)
        }
    }

    private const val PERMISSION_MISSING =
        "Android has not granted Mika read access to the calendar. Tell the user to allow it in Settings; do not guess the schedule."
}
