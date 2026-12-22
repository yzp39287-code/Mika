package com.wangzan101.mika.task.reminder

import android.content.Intent
import android.net.Uri

/**
 * 提醒通知和动作的身份约定:
 * - 点击通知/「去做」:MainActivity + `EXTRA_OPEN_ZONE=work` + `EXTRA_OPEN_REMINDER_*` extras;
 * - 「推迟 15 分钟」/「已完成」:显式发到 [ReminderActionReceiver] 的广播,action 为 [ACTION_SNOOZE]/[ACTION_DONE];
 * - 三者都用 data URI `mika://reminder/<occurrenceKey>/<generation>/<open|snooze|done>` 区分身份,
 *   PendingIntent 的 extras 不参与身份,所以 action 还必须在 data 和 requestCode 上不同。
 *
 * occurrence key 形如 `"triggerId:dueAtMs"`,里面的 `:` 由 [Uri.Builder] 编码成 `%3A`,读取时 [Uri.pathSegments] 解码;
 * 不走 URLEncoder,免得空格变成 `+` 两边对不上。
 */
object ReminderIntents {
    const val SCHEME = "mika"
    const val HOST = "reminder"
    const val ACTION_SNOOZE = "com.wangzan101.mika.task.REMINDER_SNOOZE"
    const val ACTION_DONE = "com.wangzan101.mika.task.REMINDER_DONE"
    const val EXTRA_OCCURRENCE_KEY = "mika.reminder.key"
    const val EXTRA_GENERATION = "mika.reminder.generation"
    const val EXTRA_TRIGGER_ID = "mika.reminder.trigger"
    const val EXTRA_THREAD_ID = "mika.reminder.thread"
    /** 通知目标:"open" | "snooze" | "done"。 */
    const val EXTRA_ACTION = "mika.reminder.action"
    /** MainActivity 打开提醒(去做)时读的 extras;TriggerRuntime/MainActivity 会照此读取。 */
    const val EXTRA_OPEN_ZONE = "mika.open_zone"
    const val EXTRA_OPEN_REMINDER_KEY = "mika.open_reminder_key"
    const val EXTRA_OPEN_REMINDER_GENERATION = "mika.open_reminder_generation"
    const val EXTRA_OPEN_REMINDER_TRIGGER_ID = "mika.open_reminder_trigger_id"
    const val EXTRA_OPEN_REMINDER_ACTION = "mika.open_reminder_action"
    const val ZONE_WORK = "work"

    private const val TARGET_OPEN = "open"
    private const val TARGET_SNOOZE = "snooze"
    private const val TARGET_DONE = "done"
    private val TARGETS = setOf(TARGET_OPEN, TARGET_SNOOZE, TARGET_DONE)

    /**
     * 构造 `mika://reminder/<key>/<generation>/<action>`。
     * [Uri.Builder.appendPath] 会编码 key 里的 `:`、`/` 等字符;[keyOf]/[generationOf]/[actionOf] 用
     * [Uri.pathSegments] 读回已经解码的段,保证写和读是一套规则。
     */
    fun uri(key: String, generation: Int, action: String): Uri =
        Uri.Builder()
            .scheme(SCHEME)
            .authority(HOST)
            .appendPath(key)
            .appendPath(generation.toString())
            .appendPath(action)
            .build()

    /** 通知目标(`open` / `snooze` / `done`)。先看 data URI 的第三段,URI 不合法时退回 [EXTRA_ACTION]。 */
    fun actionOf(intent: Intent?): String? {
        val fromUri = segments(intent)?.getOrNull(2)?.takeIf { it in TARGETS }
        if (fromUri != null) return fromUri
        return intent?.getStringExtra(EXTRA_ACTION)?.takeIf { it in TARGETS }
    }

    /** 从 data URI 取 occurrence key;scheme/host/段数不对、key 为空都返回 null。 */
    fun keyOf(intent: Intent?): String? = segments(intent)?.getOrNull(0)?.takeIf { it.isNotBlank() }

    /** 从 data URI 取 generation(>= 0);不合法返回 null。 */
    fun generationOf(intent: Intent?): Int? = segments(intent)?.getOrNull(1)?.toIntOrNull()?.takeIf { it >= 0 }

    /** 校验 scheme/host,返回已解码的三段路径;不是提醒 URI 返回 null。 */
    private fun segments(intent: Intent?): List<String>? {
        val uri = intent?.data ?: return null
        if (!SCHEME.equals(uri.scheme, ignoreCase = true)) return null
        if (!HOST.equals(uri.host, ignoreCase = true)) return null
        // 拒绝带 userinfo/端口的伪造 authority;我们只会生成 mika://reminder/...
        if (!HOST.equals(uri.authority, ignoreCase = true)) return null
        val segments = uri.pathSegments
        return segments.takeIf { it.size == 3 }
    }
}
