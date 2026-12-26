package com.wangzan101.mika.device

import android.os.Build

/**
 * 锁屏上输凭据(读凭据页、往 SystemUI 定向注入)要安卓 13 起才有的可信虚拟屏和逐屏无障碍窗口。
 * 更早的系统设了 PIN、密码锁屏时锁屏不能自动运行;滑动解锁或没设锁屏的照常 dismiss。设置页按这里如实显示。
 */
object CredentialUnlock {
    fun supported(sdk: Int = Build.VERSION.SDK_INT): Boolean = sdk >= Build.VERSION_CODES.TIRAMISU
}
