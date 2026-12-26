package com.wangzan101.mika.cap.phone.setup

import androidx.annotation.StringRes
import com.wangzan101.mika.R
import com.wangzan101.mika.core.device.VendorFamily
import com.wangzan101.mika.device.DeviceProfiles

/**
 * 经调试连接授权限、改系统设置失败时附的一句「去哪里改」。不少系统在「开发者选项」里另有一个安全开关,
 * 关着(或开着)时 shell 身份授不了权限、写不了设置,或者重启后把授过的权限收回。
 * 按厂商族(设备档案 [DeviceProfiles.family])点名那个开关;认不出的给通用提示。
 * 续加品牌:在 [hintFor] 里给那一族加一行,文案加到各语言的 strings_recovery.xml。
 */
object ShellGrantHints {
    @StringRes
    fun hintFor(family: VendorFamily = DeviceProfiles.family): Int =
        when (family) {
            // ColorOS / OxygenOS / realme UI:开发者选项里的「禁止权限监控」
            VendorFamily.Oplus -> R.string.rec_hint_oplus
            // OriginOS / Funtouch OS:开发者选项里的「USB 调试(安全设置)」与权限监控
            VendorFamily.Vivo -> R.string.rec_hint_vivo
            // MIUI / HyperOS:开发者选项里的「USB 调试(安全设置)」
            VendorFamily.Xiaomi -> R.string.rec_hint_xiaomi
            else -> R.string.rec_hint_generic
        }

    /**
     * 配对阶段要主动说明的厂商安全开关(只列这一族真有的,顺序即展示顺序):
     * Oplus 一族提示「禁止权限监控」和「受限设置」;Vivo 一族提示「USB 调试(安全设置)」与权限监控;其余给空(用通用提示)。
     * 文案在各语言的 strings_recovery.xml,品牌字面量不写进代码。
     */
    @StringRes
    fun pairingHints(family: VendorFamily = DeviceProfiles.family): List<Int> = when (family) {
        VendorFamily.Oplus -> listOf(R.string.rec_hint_oplus, R.string.rec_hint_oplus_restricted)
        VendorFamily.Vivo -> listOf(R.string.rec_hint_vivo, R.string.rec_hint_vivo_restricted)
        VendorFamily.Xiaomi -> listOf(R.string.rec_hint_xiaomi)
        else -> emptyList()
    }

    /**
     * 手机操作页/配对完成后常驻的手动保活提示(自启动、后台耗电、锁屏不被清):
     * Oplus 与 Vivo 一族多一条自启动/后台管理说明,其余厂商给通用后台保活提示。
     */
    @StringRes
    fun keepAliveHints(family: VendorFamily = DeviceProfiles.family): List<Int> = when (family) {
        VendorFamily.Oplus -> listOf(R.string.rec_keep_oplus_autostart, R.string.rec_keep_oplus_battery)
        VendorFamily.Vivo -> listOf(R.string.rec_keep_vivo_autostart, R.string.rec_keep_vivo_battery)
        else -> listOf(R.string.rec_keep_generic)
    }
}
