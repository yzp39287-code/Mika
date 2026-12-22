package com.wangzan101.mika.cap.calendar

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import com.wangzan101.mika.core.cap.calendar.CalendarAgenda
import com.wangzan101.mika.core.cap.calendar.CalendarReadPort
import com.wangzan101.mika.core.cap.calendar.CalendarReadResult
import com.wangzan101.mika.core.cap.calendar.CalendarTodayCard
import com.wangzan101.mika.core.cap.calendar.CalendarWindow
import java.time.ZoneId

/**
 * 只读日历在 App 里的一份入口:对话工具、干事「今天」卡片、提醒上下文都从这里拿同一个 reader 和同一套格式化,
 * 窗口、时区、脱敏规则不会各走各的。
 *
 * 缓存只在内存里、只活一小会儿(默认 60 秒):不落盘、不写记忆、不进日志;刷新、权限变化、进程重启都会重新读。
 */
class CalendarRepository(
    /** 默认就是安卓实现;单测里换成假的端口。 */
    private val reader: CalendarReadPort,
    /** 此刻有没有 READ_CALENDAR;每问一次都重新查,用户可能刚在系统设置里改过。 */
    private val granted: () -> Boolean,
) {
    constructor(context: Context) : this(
        AndroidCalendarReader(context),
        {
            context.applicationContext.checkSelfPermission(Manifest.permission.READ_CALENDAR) ==
                PackageManager.PERMISSION_GRANTED
        },
    )

    private val androidReader = reader as? AndroidCalendarReader

    /** 「今天」卡片要的东西:要么没有权限,要么读不到,要么读到了(可能今天一件都没有)。 */
    sealed interface Today {
        /** 没授 READ_CALENDAR,或刚被撤销;卡片据此显示「允许读取日历」。 */
        data object PermissionMissing : Today
        /** 没有日历提供方或查询失败;不是「今天没有日程」。 */
        data class Unavailable(val reason: String) : Today
        /** 读到了:[card] 是今天的日程,[noCalendars] 为真表示这台手机上没有可见的日历可读。 */
        data class Ready(val card: CalendarTodayCard, val noCalendars: Boolean) : Today
    }

    @Volatile
    private var cached: Pair<Long, Today>? = null

    /** 给对话工具和提醒上下文用的同一个端口。 */
    fun port(): CalendarReadPort = reader

    /** 此刻有没有 READ_CALENDAR;每问一次都重新查,用户可能刚在系统设置里改过。 */
    fun isGranted(): Boolean = granted()

    /** 丢掉内存里的缓存:用户刚授权、刚撤销,或卡片上点了刷新。 */
    fun invalidate() {
        cached = null
    }

    /**
     * 今天的日程(设备当前时区的本地日)。[refresh] 为真时不看缓存。
     * 结果只在内存里留 [CACHE_MS];过了就重读。
     */
    suspend fun today(nowMs: Long = System.currentTimeMillis(), refresh: Boolean = false): Today {
        if (!refresh) cached?.let { (at, state) -> if (nowMs - at in 0 until CACHE_MS) return state }
        val state = read(nowMs)
        cached = nowMs to state
        return state
    }

    private suspend fun read(nowMs: Long): Today {
        val zone = ZoneId.systemDefault()
        val window = CalendarAgenda.today(zone, nowMs)
        // 卡片展开详情要看地点、用户点「查看备注」才看描述:这一次读带详情,只在内存里用,不外传
        return when (val result = reader.query(window, null, CalendarAgenda.MAX_LIMIT, includeDetails = true)) {
            CalendarReadResult.PermissionMissing -> Today.PermissionMissing
            is CalendarReadResult.Unavailable -> Today.Unavailable(result.reason)
            is CalendarReadResult.Ok -> {
                // 端口给的是扩过窗口的行,这里按今天的窗口严格裁剪、去重、排序
                val view = CalendarAgenda.select(result.events, window, null, CalendarAgenda.MAX_LIMIT, includeDetails = true)
                val noCalendars = androidReader?.lastDiagnostics?.let { it.visibleFilterApplied && it.visibleCalendars == 0 } == true
                Today.Ready(CalendarAgenda.todayCard(view, nowMs), noCalendars)
            }
        }
    }

    /** 按用户给的起止(ISO 日期/日期时间/毫秒)查一段;窗口超 31 天等由 [CalendarAgenda] 拒绝。 */
    suspend fun range(
        from: String?,
        to: String?,
        text: String? = null,
        limit: Int = CalendarAgenda.DEFAULT_LIMIT,
        includeDetails: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
    ): Pair<CalendarWindow, CalendarReadResult> {
        val window = CalendarAgenda.window(ZoneId.systemDefault(), from, to, nowMs)
        return window to reader.query(window, text, limit, includeDetails)
    }

    /**
     * 提醒上下文用:今天的窗口和端口的原始结果,交给 [com.wangzan101.mika.core.cap.calendar.CalendarComposer] 拼文本。
     * 没权限或读不到时原样回退提醒自己的话,提醒到点绝不弹权限框。
     */
    suspend fun todayResult(nowMs: Long = System.currentTimeMillis()): Pair<CalendarWindow, CalendarReadResult> {
        val window = CalendarAgenda.today(ZoneId.systemDefault(), nowMs)
        return window to reader.query(window, null, CalendarAgenda.MAX_LIMIT, includeDetails = true)
    }

    private companion object {
        /** 内存缓存的寿命:够一次界面进出用,又不至于让日程停在旧的一刻。 */
        const val CACHE_MS = 60_000L
    }
}
