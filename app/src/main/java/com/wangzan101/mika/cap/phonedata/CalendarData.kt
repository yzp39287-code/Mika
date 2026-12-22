package com.wangzan101.mika.cap.phonedata

import kotlinx.serialization.json.JsonObject

/**
 * `phone_data_read kind=calendar` 的只读兼容层:自己不再碰日历提供方,一律委托上层注入的 [read]
 * (MikaApp 里接的是 `cap/calendar` 的只读 reader,与 `calendar_read` 工具、「今天」卡片同源)。
 *
 * 写日历的 `save` / `delete` / `writableCalendar` / `utcMidnight` 已整体删除:个人版不申请写日历权限,
 * 也不经内置助手授予日历权限,授权只能由用户在权限页或「今天」卡片上点出来。
 */
internal class CalendarData(private val read: suspend (JsonObject) -> JsonObject) {
    suspend fun search(args: JsonObject): JsonObject = read(args)
}
