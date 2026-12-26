package com.wangzan101.mika.core.cap.phonedata

import com.wangzan101.mika.core.action.ActionRisk
import com.wangzan101.mika.core.action.Risk as ApprovalRisk
import com.wangzan101.mika.core.capability.Capability
import com.wangzan101.mika.core.capability.CapabilityKey
import com.wangzan101.mika.core.capability.CapabilityStatus
import com.wangzan101.mika.core.capability.PromptEnv
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.safety.gate.ConfirmationRequest
import com.wangzan101.mika.core.safety.gate.IrrevAction
import com.wangzan101.mika.core.tool.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

/**
 * 手机数据能力:直接读写剪贴板、系统设置、App 管理、使用时长等,不经界面。
 * 权限由内置助手(shell 身份)替 Mika 一次授好,之后走标准接口;只有 shell 才有的(后台剪贴板、部分开关)每次经助手做。
 * 某项拿不到权限时如实报 permission_missing,原来经界面操作的路照样能用。
 * 日历只读:`calendar` 这个 kind 留着当兼容别名(App 侧委托 core.cap.calendar 的 reader),写日历的工具已删。
 */
const val PHONE_DATA = "phonedata"

/** 读哪类数据;App 侧按这些名字分发。 */
object PhoneDataKinds {
    val read = listOf(
        "calendar", "clipboard", "device_status", "app_usage", "app_storage", "apps", "system_setting",
    )
    val write = listOf(
        "clipboard", "system_setting", "toggle", "app", "screen",
    )
    /** 删掉一条数据收不回、但照做不问的 kind(当前保留的写入里没有)。 */
    val irreversible = emptySet<String>()
    /** 卸载、清空一个 App 的全部数据:重置、清空一类,每次先问用户。 */
    val resetAppOps = setOf("uninstall", "clear_data")
}

/**
 * App 侧实现。参数原样交给 App(工具已校验过 kind);结果是给模型的 JSON,失败时为
 * `{"ok":false,"error":码,"message":...}`。写入的结果带 before/after/changed/verified(写完读回核对)。
 */
interface PhoneDataPort {
    suspend fun read(kind: String, args: JsonObject): JsonObject
    suspend fun write(kind: String, args: JsonObject): JsonObject
}

/** [phoneData] 能力:只带从 [port] 读写的工具。 */
internal class PhoneDataCapability(val port: PhoneDataPort) : Capability {
    override val id = PHONE_DATA
    override val folds = true
    override fun status() = CapabilityStatus.Available
    override fun tools(): List<AgentTool> = PhoneDataGroup.tools
    override fun sections(env: PromptEnv): List<String> =
        if (env.isOpen(id) && tools().any { it.name in env.offered }) listOf(env.gate(Prompts.capability(PHONE_DATA))) else emptyList()
    override fun onTaskStart(ctx: ToolContext) { ctx[KEY] = this }
    companion object { val KEY = CapabilityKey<PhoneDataCapability>(PHONE_DATA) }
}

internal object PhoneDataGroup {
    val tools: List<AgentTool> = listOf(PhoneDataRead, PhoneDataWrite)
}

private interface PhoneDataTool : AgentTool {
    override val capability get() = PHONE_DATA
    override val offScreen get() = true
    override fun available(ctx: ToolContext) = ctx[PhoneDataCapability.KEY] != null
}

private suspend fun guarded(block: suspend () -> JsonObject): ToolExecution = try {
    ToolExecution(block())
} catch (e: CancellationException) {
    throw e
} catch (e: SecurityException) {
    fail("permission_missing", e.message ?: "Android did not grant the permission for this data.")
} catch (e: Exception) {
    fail("phone_data_failed", e.message ?: e.javaClass.simpleName)
}

private val commonProps = mapOf(
    "query" to str("Text to match."),
    "from" to str("Start of the time range: ISO date/time (2026-11-01 or 2026-11-01T08:00) or epoch milliseconds."),
    "to" to str("End of the time range, same forms as from. A date without a time includes that whole day."),
    "limit" to int("Maximum items, 1-500 (default 50).", 1, 500),
)

internal object PhoneDataRead : PhoneDataTool {
    override val verb = Verb.PhoneDataRead
    override val label = "读取手机数据"
    override val risk = Risk.Read
    override val entry = Entry.Opens
    override val def = ToolDef("phone_data_read", Prompts.tool("phone_data_read"), mapOf(
        "kind" to str("What to read.", PhoneDataKinds.read),
    ) + commonProps + mapOf(
        "type" to str("Sub-type: setting namespace (system, secure, global) for system_setting."),
        "key" to str("Setting key for system_setting; package name for app_usage or apps."),
    ), listOf("kind"))

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val kind = a.str("kind")!!
        if (kind !in PhoneDataKinds.read) throw ArgError("kind", "one of ${PhoneDataKinds.read.joinToString()}")
        return guarded { ctx[PhoneDataCapability.KEY]!!.port.read(kind, a.o) }
    }
}

internal object PhoneDataWrite : PhoneDataTool {
    override val verb = Verb.PhoneDataWrite
    override val label = "修改手机数据"
    override val risk = Risk.Write
    override val logged = true
    override val wideTarget = true
    override val def = ToolDef("phone_data_write", Prompts.tool("phone_data_write"), mapOf(
        "kind" to str("What to change.", PhoneDataKinds.write),
        "op" to str("For app: force_stop, disable, enable, uninstall, clear_data, grant, revoke. For toggle/screen: on, off, lock, brightness, or the value to set."),
        "type" to str("system_setting only: setting namespace (default system).", listOf("system", "secure", "global")),
        "target" to str("Package name (app), toggle name (wifi, bluetooth, mobile_data, airplane, location, nfc, dnd, auto_rotate), setting key, or permission for grant/revoke."),
        "value" to str("New value: setting value, clipboard text, brightness 0-255..."),
    ), listOf("kind"))

    override fun approvalRisk(args: JsonObject): ApprovalRisk {
        val kind = (args["kind"] as? JsonPrimitive)?.contentOrNull
        val op = (args["op"] as? JsonPrimitive)?.contentOrNull
        val reset = kind == "app" && op in PhoneDataKinds.resetAppOps
        if (!reset && kind !in PhoneDataKinds.irreversible) return ApprovalRisk(ActionRisk.Change)
        if (!reset) return ApprovalRisk(ActionRisk.Irreversible)
        val what = listOfNotNull(kind, op, (args["target"] as? JsonPrimitive)?.contentOrNull).joinToString(" ")
        return ApprovalRisk(ActionRisk.Irreversible, ask = ConfirmationRequest(IrrevAction.delete, what, "$label:$what", null, "mika:$PHONE_DATA"))
    }

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val kind = a.str("kind")!!
        if (kind !in PhoneDataKinds.write) throw ArgError("kind", "one of ${PhoneDataKinds.write.joinToString()}")
        return guarded { ctx[PhoneDataCapability.KEY]!!.port.write(kind, a.o) }
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        listOf("kind", "op", "target").mapNotNull { (o[it] as? JsonPrimitive)?.contentOrNull }.joinToString(" ")
}
