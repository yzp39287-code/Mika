package com.wangzan101.mika.cap.phonedata

import android.content.Context
import com.wangzan101.mika.core.cap.phonedata.PhoneDataPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/**
 * 手机数据工具的 App 侧实现。每类数据先经 [ShellBroker.ensure] 补上缺的权限(内置助手在时一次授好,之后不再经它),
 * 再走安卓的标准接口;标准接口写不进去的(非默认短信 App、系统设置、开关、App 管理)改由助手以 shell 身份做。
 * 授不上权限时照样调用,拿不到的抛 SecurityException,工具报 permission_missing:原来经界面的路不受影响。
 *
 * 日历是例外:只读、不补授([Access.autoGrantable]),`kind=calendar` 直接交给 [calendarRead] 注入的只读 reader。
 */
class AndroidPhoneData(
    context: Context,
    runner: () -> com.wangzan101.mika.core.device.shell.ShellCommandRunner?,
    helper: () -> com.wangzan101.mika.shell.IMikaShell?,
    /** `phone_data_read kind=calendar` 的只读入口(MikaApp 接 `cap/calendar` 的 reader);不写日历。 */
    private val calendarRead: suspend (JsonObject) -> JsonObject,
) : PhoneDataPort {
    private val app = context.applicationContext
    private val shell = ShellBroker(app, runner, helper)
    private val comms = CommsData(app, shell)
    private val calendar = CalendarData(calendarRead)
    private val health = HealthData(app)
    private val device = DeviceData(app, shell)
    private val notices = NotificationData(app, shell)
    private val audio = SystemAudioData(app, shell)

    private fun accessFor(kind: String): Access = when {
        kind.startsWith("sms") -> Access.Sms
        kind.startsWith("call_log") -> Access.CallLog
        kind.startsWith("contact") -> Access.Contacts
        kind.startsWith("calendar") -> Access.Calendar
        kind.startsWith("health") -> Access.Health
        kind == "media" -> Access.Media
        kind == "location" -> Access.Location
        kind == "app_usage" || kind == "app_storage" -> Access.Usage
        kind == "apps" -> Access.Apps
        kind == "device_status" -> Access.Phone
        kind == "system_setting" -> Access.Settings
        else -> Access.None
    }

    private suspend fun run(kind: String, block: suspend () -> JsonObject): JsonObject = withContext(Dispatchers.IO) {
        val access = accessFor(kind)
        shell.ensure(access)
        ensureActive()
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            // 授权可能刚被系统或用户收回(之前「补过了」的记录已过时):不信记录再补一次、再试一次;仍不行就如实报
            if (access == Access.None || !shell.ensure(access, recheck = true)) throw e
            ensureActive()
            block()
        }
    }

    override suspend fun read(kind: String, args: JsonObject): JsonObject =
        // 日历只读:不经内置助手补权限(不自动授予),直接问注入的只读 reader
        if (kind == "calendar") calendar.search(args) else run(kind) {
            when (kind) {
                "sms" -> comms.sms(args)
                "sms_code" -> comms.smsCode(args)
                "sms_thread" -> comms.thread(args)
                "call_log" -> comms.calls(args)
                "contacts" -> comms.contacts(args)
                "contact" -> comms.contact(args)
                "health" -> health.read(args)
                "media" -> device.media(args)
                "clipboard" -> device.clipboard()
                "device_status" -> device.status()
                "location" -> device.location()
                "app_usage" -> device.usage(args)
                "app_storage" -> device.storage(args)
                "apps" -> device.apps(args)
                "system_setting" -> device.settingRead(args)
                "notifications" -> notices.read(args)
                "system_audio" -> audio.record(args)
                else -> failResult("bad_kind", "Unknown kind $kind.")
            }
        }

    override suspend fun write(kind: String, args: JsonObject): JsonObject = run(kind) {
        when (kind) {
            "sms_insert" -> comms.smsInsert(args)
            "sms_mark_read" -> comms.smsMarkRead(args)
            "sms_delete" -> comms.smsDelete(args)
            "call_log_delete" -> comms.callDelete(args)
            "contact_save" -> comms.contactSave(args)
            "contact_delete" -> comms.contactDelete(args)
            "health_write" -> health.write(args)
            "clipboard" -> device.clipboardWrite(args)
            "system_setting" -> device.settingWrite(args)
            "toggle" -> device.toggle(args)
            "app" -> device.app(args)
            "screen" -> device.screen(args)
            // 写日历(calendar_save / calendar_delete)已删:个人版只读日历
            else -> failResult("bad_kind", "Unknown kind $kind.")
        }
    }

    override suspend fun sendSms(to: String, text: String, sim: String?): JsonObject = run("sms_send") { comms.send(to, text, sim) }

    /** 相册里一项的 uri 和显示名,与读媒体同一项权限;找不到抛异常。 */
    suspend fun mediaSource(id: String): Pair<android.net.Uri, String> = withContext(Dispatchers.IO) {
        shell.ensure(Access.Media)
        device.mediaSource(id) ?: throw IllegalArgumentException("No media item $id; use an id from phone_data_read kind=media.")
    }

    /** 内置助手连上时一次补齐([PhoneDataAutoGrant]):返回没授上的权限。 */
    suspend fun grantAll(): List<String> = withContext(Dispatchers.IO) { shell.ensureAll() }

    /** 设置页显示:每组是否已有全部权限。 */
    fun status(): Map<String, Boolean> = Access.entries.filter { it != Access.None }.associate { a -> a.name to shell.permissionsOf(a).all(shell::has) }
}
