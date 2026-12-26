package com.wangzan101.mika.cap.phone.setup

import com.wangzan101.mika.R
import com.wangzan101.mika.core.device.DeviceProfile
import org.junit.Assert.assertEquals
import org.junit.Test

class ShellGrantHintsTest {
    /** 按厂商或品牌(大小写不论)取到点名开关的提示;认不出、读不到的走通用提示。 */
    @Test
    fun picksTheVendorHintByManufacturerOrBrandAndFallsBackToGeneric() {
        assertEquals(R.string.rec_hint_oplus, ShellGrantHints.hintFor(DeviceProfile.family("OnePlus", "OnePlus")))
        assertEquals(R.string.rec_hint_oplus, ShellGrantHints.hintFor(DeviceProfile.family("OPPO", "OPPO")))
        assertEquals(R.string.rec_hint_oplus, ShellGrantHints.hintFor(DeviceProfile.family("realme", "realme")))
        assertEquals(R.string.rec_hint_vivo, ShellGrantHints.hintFor(DeviceProfile.family("vivo", "vivo")))
        assertEquals(R.string.rec_hint_vivo, ShellGrantHints.hintFor(DeviceProfile.family("iQOO", "iQOO")))
        assertEquals(R.string.rec_hint_xiaomi, ShellGrantHints.hintFor(DeviceProfile.family("Xiaomi", "Redmi")))
        assertEquals(R.string.rec_hint_xiaomi, ShellGrantHints.hintFor(DeviceProfile.family("unknown", "POCO")))
        assertEquals(R.string.rec_hint_generic, ShellGrantHints.hintFor(DeviceProfile.family("Google", "google")))
        assertEquals(R.string.rec_hint_generic, ShellGrantHints.hintFor(DeviceProfile.family(null, null)))
        // 官方模拟器按档案算 Google
        assertEquals(R.string.rec_hint_generic, ShellGrantHints.hintFor(DeviceProfile.family("Xiaomi", "Xiaomi", "sdk_gphone64_arm64")))
    }

    /** 配对阶段主动提示的厂商安全开关(OPPO/一加/realme 与 vivo/iQOO 各两条,其余为空用通用提示)。 */
    @Test
    fun pairingHintsCoverColorOsAndOriginOsWithoutBrandLiterals() {
        val oplus = DeviceProfile.family("OPPO", "OPPO")
        assertEquals(listOf(R.string.rec_hint_oplus, R.string.rec_hint_oplus_restricted), ShellGrantHints.pairingHints(oplus))
        val vivo = DeviceProfile.family("vivo", "vivo")
        assertEquals(listOf(R.string.rec_hint_vivo, R.string.rec_hint_vivo_restricted), ShellGrantHints.pairingHints(vivo))
        assertEquals(listOf(R.string.rec_hint_xiaomi), ShellGrantHints.pairingHints(DeviceProfile.family("Xiaomi", "Redmi")))
        assertEquals(emptyList<Int>(), ShellGrantHints.pairingHints(DeviceProfile.family("Google", "google")))
    }

    /** 手动保活提示:两族各有自启动/后台耗电两条,其余给通用一条。 */
    @Test
    fun keepAliveHintsAreVendorAware() {
        assertEquals(listOf(R.string.rec_keep_oplus_autostart, R.string.rec_keep_oplus_battery), ShellGrantHints.keepAliveHints(DeviceProfile.family("OnePlus", "OnePlus")))
        assertEquals(listOf(R.string.rec_keep_vivo_autostart, R.string.rec_keep_vivo_battery), ShellGrantHints.keepAliveHints(DeviceProfile.family("iQOO", "iQOO")))
        assertEquals(listOf(R.string.rec_keep_generic), ShellGrantHints.keepAliveHints(DeviceProfile.family(null, null)))
    }
}
