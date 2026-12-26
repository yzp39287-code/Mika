package com.wangzan101.mika.core.tool

import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.cap.calendar.CalendarReadPort
import com.wangzan101.mika.core.cap.calendar.CalendarReadResult
import com.wangzan101.mika.core.cap.calendar.CalendarWindow
import com.wangzan101.mika.core.cap.devicefiles.DeviceFilesPort
import com.wangzan101.mika.core.cap.phonedata.PhoneDataPort
import com.wangzan101.mika.core.workspace.DeviceFileImport
import com.wangzan101.mika.core.workspace.DeviceFilePage
import com.wangzan101.mika.core.workspace.DeviceFileSearchQuery
import com.wangzan101.mika.core.workspace.DeviceFileSearchResult
import kotlinx.serialization.json.JsonObject

/**
 * 每个保留的能力都给了端口的工具分发器(端口不真做事,读类调用碰到会报错):要看全部工具、全部组的测试用。
 * 个人精简版保留的能力是手机、手机数据、设备文件、只读日历。
 */
internal fun allCapabilitiesDispatcher() = toolDispatcher(
    FakeScreen(),
    workspace = { "w" },
    phoneData = object : PhoneDataPort {
        override suspend fun read(kind: String, args: JsonObject): JsonObject = error("read call reached phone data")
        override suspend fun write(kind: String, args: JsonObject): JsonObject = error("read call reached phone data")
    },
    deviceFiles = object : DeviceFilesPort {
        override suspend fun search(query: DeviceFileSearchQuery): DeviceFileSearchResult = error("read call reached device files")
        override suspend fun list(path: String?, cursor: String?, limit: Int): DeviceFilePage = error("read call reached device files")
        override suspend fun importFile(path: String, workspace: String): DeviceFileImport = error("read call reached device files")
    },
    calendar = object : CalendarReadPort {
        override suspend fun query(window: CalendarWindow, text: String?, limit: Int, includeDetails: Boolean): CalendarReadResult =
            error("read call reached the calendar")
    },
)
