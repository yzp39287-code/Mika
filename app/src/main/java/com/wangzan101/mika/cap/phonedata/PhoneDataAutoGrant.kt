package com.wangzan101.mika.cap.phonedata

import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * 内置助手每次连上(变成运行中),就经它把手机数据的权限一次补齐,设置页写的「可以直接读」才是真的。
 * 平时用到某类数据时照旧先补再读([ShellBroker.ensure]),这里只是提前做完;补不上的不管,原来经界面的路照样走。
 *
 * 日历不在补授之列([Access.autoGrantable]):只读日历权限只能由用户在权限页或「今天」卡片上点出来。
 */
internal object PhoneDataAutoGrant {
    suspend fun watch(status: Flow<BuiltinShellStatus>, grant: suspend () -> Unit) {
        status.distinctUntilChanged().collect { s ->
            if (s == BuiltinShellStatus.Running) runCatching { grant() }
        }
    }
}
