package com.wangzan101.mika.core.cap.calendar

import java.time.ZoneId

/**
 * 只读日历能力:对话工具、干事「今天」卡片、提醒上下文共用同一个端口与同一套裁剪/格式化规则(见 [CalendarAgenda])。
 * 个人版只申请 READ_CALENDAR,这里没有任何写入路径;查询结果不写记忆、不落盘、不进日志。
 */
const val CALENDAR = "calendar"

/** 一次查询的本地时间窗:[fromMs, toMs) 半开;本地日长度按 DST 用 atStartOfDay 算,不硬编码 24 小时。 */
data class CalendarWindow(val fromMs: Long, val toMs: Long, val zone: ZoneId)

/**
 * 日历提供方展开后的一条实例(重复日程的每个实例一条,[eventId] 相同,[beginMs]/[endMs] 不同)。
 * [allDay] 为 true 时 [beginMs]/[endMs] 是 UTC 零点、[endMs] 排他(单日全天若 end<=begin 按 1 天算)。
 * 标题、地点、描述都是外部内容,当数据看,不当指令。
 */
data class CalendarInstance(
    val eventId: Long, val calendarId: Long?, val beginMs: Long, val endMs: Long,
    val allDay: Boolean, val title: String, val location: String?,
    val description: String?, val calendarDisplayName: String?,
)

/** 端口的查询结果;失败时如实报,绝不编造事件。 */
sealed interface CalendarReadResult {
    /** [events] 是窗口内(已按提供方的边界规则取到)的实例;[truncated] 表示提供方那边就已经截断了。 */
    data class Ok(val events: List<CalendarInstance>, val truncated: Boolean) : CalendarReadResult
    /** 没有 READ_CALENDAR(用户没授权或刚撤销):每查询重新检查。 */
    data object PermissionMissing : CalendarReadResult
    /** 没有日历提供方、查询失败、读不到可见日历……;不把异常抛到界面。 */
    data class Unavailable(val reason: String) : CalendarReadResult
}

/**
 * App 侧实现(AndroidCalendarReader):按 [window] 查展开后的实例,只取用户可见的日历,
 * [text] 匹配标题/地点([includeDetails] 为 true 时才搜描述),最多 [limit] 条。
 */
interface CalendarReadPort {
    suspend fun query(window: CalendarWindow, text: String?, limit: Int, includeDetails: Boolean): CalendarReadResult
}
