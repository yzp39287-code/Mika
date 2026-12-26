package com.wangzan101.mika.task

import com.wangzan101.mika.core.run.RunOrigin

/**
 * 开跑时决定这个任务锁屏时能不能自己解锁:定时任务总能;界面任务跟着「手机操作 › 锁屏时 › 亮屏和解锁」这一个开关([unlockEnabled])。
 * 实际解锁时仍重新读取。子任务永远拿不到解锁授权。
 */
internal fun taskUnlockAuthorization(
    origin: RunOrigin,
    unlockEnabled: () -> Boolean = { false },
): (() -> Boolean)? = when {
    origin == RunOrigin.Trigger -> ({ true })
    (origin == RunOrigin.Ui || origin == RunOrigin.Mcp) && unlockEnabled() -> ({ unlockEnabled() })
    else -> null
}
