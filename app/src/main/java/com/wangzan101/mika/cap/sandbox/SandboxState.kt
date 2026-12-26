package com.wangzan101.mika.cap.sandbox

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 工作区文件层的状态。Linux 沙箱运行环境(PRoot/rootfs)已随精简移除,文件层本身不需要安装,
 * 对支持的设备始终就绪;保留 [status] 流供既有界面/诊断读取。
 */
class SandboxState internal constructor() {
    private val _status = MutableStateFlow<SandboxStatus>(SandboxStatus.Ready())
    val status: StateFlow<SandboxStatus> = _status.asStateFlow()

    fun refresh() {
        _status.value = SandboxStatus.Ready()
    }

    companion object {
        /** 进程里那一份(App 给出),设置页与 Agent 看到的是同一份。 */
        fun get(context: Context): SandboxState = SandboxOwner.of(context).sandboxState
    }
}
