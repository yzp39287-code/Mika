package com.wangzan101.mika.task.reminder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import com.wangzan101.mika.R
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.settings.SystemPermissions
import com.wangzan101.mika.task.ReminderOccurrence
import com.wangzan101.mika.ui.MainActivity

/**
 * 提醒通知:专用频道 [CHANNEL_REMINDER]、私密可见(锁屏只露通用标题)、三个动作(去做 / 推迟 15 分钟 / 已完成)。
 *
 * 身份:tag 固定 [TAG_REMINDER],id 由 `"$key#$generation"` 稳定派生;动作 PendingIntent 全部显式组件、
 * `FLAG_IMMUTABLE or FLAG_UPDATE_CURRENT`,data URI 与 requestCode 都不同,不靠 extras 区分。
 * 不启动任何服务,不用全屏 Intent,不绕过勿扰,不用闹钟类通知。
 */
object ReminderNotifier {
    const val CHANNEL_REMINDER = "task_reminder"
    const val TAG_REMINDER = "reminder"

    private const val SLOT_CONTENT = 0
    private const val SLOT_OPEN = 1
    private const val SLOT_SNOOZE = 2
    private const val SLOT_DONE = 3
    private const val PENDING_FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    private const val MAX_BODY_CHARS = 1000
    private const val TARGET_OPEN = "open"
    private const val TARGET_SNOOZE = "snooze"
    private const val TARGET_DONE = "done"

    /** 通知 id:同一 occurrence 的同一 generation 稳定不变,取消时用同一个 id。 */
    fun notificationId(key: String, generation: Int): Int = "$key#$generation".hashCode()

    /**
     * 建提醒频道。首次以 [NotificationManager.IMPORTANCE_HIGH] 创建;已存在时不动它,
     * 用户调低或关闭的频道由系统保持原样,应用不会把它降级也不会假装升回去。
     */
    fun ensureChannel(context: Context) {
        runCatching {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return@runCatching
            if (manager.getNotificationChannel(CHANNEL_REMINDER) != null) return@runCatching
            val channel = NotificationChannel(
                CHANNEL_REMINDER,
                context.getString(R.string.reminder_channel_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { description = context.getString(R.string.reminder_channel_desc) }
            manager.createNotificationChannel(channel)
        }.onFailure { MikaLog.w("MikaTrigger", "reminder channel setup failed", it) }
    }

    /**
     * 发一条提醒通知。返回是否成功交给系统:通知总开关关着、频道被关/被组屏蔽、系统调用抛异常时返回 false
     * (不静默重试,由调用方把 occurrence 记成 Failed 并交代)。
     * [title] 由调用方按提醒类型给(普通/今日安排/测试),正文截断到 [MAX_BODY_CHARS] 字以内。
     */
    fun post(context: Context, occurrence: ReminderOccurrence, title: String, body: String): Boolean {
        val app = context.applicationContext ?: context
        return runCatching {
            val manager = app.getSystemService(NotificationManager::class.java) ?: return@runCatching false
            if (!SystemPermissions.notificationsOn(app)) return@runCatching false
            ensureChannel(app)
            val channel = manager.getNotificationChannel(CHANNEL_REMINDER) ?: return@runCatching false
            if (channel.importance == NotificationManager.IMPORTANCE_NONE) return@runCatching false
            if (channel.group?.let { manager.getNotificationChannelGroup(it)?.isBlocked } == true) return@runCatching false
            manager.notify(TAG_REMINDER, notificationId(occurrence.key, occurrence.generation), build(app, occurrence, title, body))
            true
        }.onFailure { MikaLog.w("MikaTrigger", "reminder notification failed", it) }.getOrDefault(false)
    }

    /** 取消某个 occurrence 某 generation 的通知(与发的时候同一个 tag/id)。 */
    fun cancel(context: Context, key: String, generation: Int) {
        runCatching {
            context.getSystemService(NotificationManager::class.java)?.cancel(TAG_REMINDER, notificationId(key, generation))
        }.onFailure { MikaLog.w("MikaTrigger", "reminder notification cancel failed", it) }
    }

    fun cancel(context: Context, occurrence: ReminderOccurrence) = cancel(context, occurrence.key, occurrence.generation)

    private fun build(context: Context, occurrence: ReminderOccurrence, title: String, body: String): Notification {
        val text = truncateBody(body)
        val icon = Icon.createWithResource(context, R.drawable.ic_notification)
        val openIntent = openIntent(context, occurrence)
        val content = PendingIntent.getActivity(
            context, requestCode(occurrence.key, occurrence.generation, SLOT_CONTENT), openIntent, PENDING_FLAGS,
        )
        val open = PendingIntent.getActivity(
            context, requestCode(occurrence.key, occurrence.generation, SLOT_OPEN), openIntent, PENDING_FLAGS,
        )
        val snooze = actionPendingIntent(context, occurrence, ReminderIntents.ACTION_SNOOZE, TARGET_SNOOZE, SLOT_SNOOZE)
        val done = actionPendingIntent(context, occurrence, ReminderIntents.ACTION_DONE, TARGET_DONE, SLOT_DONE)
        // 锁屏/通知栏的公开版本只露通用文案,不露提醒原文,也不带动作。
        val publicTitle = context.getString(R.string.reminder_public_title)
        val publicVersion = Notification.Builder(context, CHANNEL_REMINDER)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(publicTitle)
            .setContentText(publicTitle)
            .build()
        return Notification.Builder(context, CHANNEL_REMINDER)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(content)
            .setAutoCancel(false)
            .addAction(Notification.Action.Builder(icon, context.getString(R.string.reminder_action_open), open).build())
            .addAction(Notification.Action.Builder(icon, context.getString(R.string.reminder_action_snooze), snooze).build())
            .addAction(Notification.Action.Builder(icon, context.getString(R.string.reminder_action_done), done).build())
            .build()
    }

    /** 打开 MainActivity 的 Work 区;正文点击与「去做」动作共用这个 Intent,靠不同 requestCode 区分 PendingIntent。 */
    private fun openIntent(context: Context, occurrence: ReminderOccurrence): Intent =
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .setData(ReminderIntents.uri(occurrence.key, occurrence.generation, TARGET_OPEN))
            .putExtra(ReminderIntents.EXTRA_OPEN_ZONE, ReminderIntents.ZONE_WORK)
            .putExtra(ReminderIntents.EXTRA_OPEN_REMINDER_KEY, occurrence.key)
            .putExtra(ReminderIntents.EXTRA_OPEN_REMINDER_GENERATION, occurrence.generation)
            .putExtra(ReminderIntents.EXTRA_OPEN_REMINDER_TRIGGER_ID, occurrence.triggerId)
            .putExtra(ReminderIntents.EXTRA_OPEN_REMINDER_ACTION, TARGET_OPEN)
            .putExtra(ReminderIntents.EXTRA_ACTION, TARGET_OPEN)
            .putExtra(ReminderIntents.EXTRA_OCCURRENCE_KEY, occurrence.key)
            .putExtra(ReminderIntents.EXTRA_GENERATION, occurrence.generation)
            .putExtra(ReminderIntents.EXTRA_TRIGGER_ID, occurrence.triggerId)
            .putExtra(ReminderIntents.EXTRA_THREAD_ID, occurrence.threadId)

    private fun actionPendingIntent(
        context: Context, occurrence: ReminderOccurrence, action: String, target: String, slot: Int,
    ): PendingIntent {
        val intent = Intent(context, ReminderActionReceiver::class.java)
            .setAction(action)
            .setData(ReminderIntents.uri(occurrence.key, occurrence.generation, target))
            .putExtra(ReminderIntents.EXTRA_OCCURRENCE_KEY, occurrence.key)
            .putExtra(ReminderIntents.EXTRA_GENERATION, occurrence.generation)
            .putExtra(ReminderIntents.EXTRA_TRIGGER_ID, occurrence.triggerId)
            .putExtra(ReminderIntents.EXTRA_THREAD_ID, occurrence.threadId)
            .putExtra(ReminderIntents.EXTRA_ACTION, target)
        return PendingIntent.getBroadcast(
            context, requestCode(occurrence.key, occurrence.generation, slot), intent, PENDING_FLAGS,
        )
    }

    private fun requestCode(key: String, generation: Int, slot: Int): Int = "$key#$generation#$slot".hashCode()

    /** 正文截断到通知适合的长度,末尾留一个省略号;不把代理对切成半个字符。 */
    private fun truncateBody(body: String): String {
        val trimmed = body.trim()
        if (trimmed.length <= MAX_BODY_CHARS) return trimmed
        var cut = trimmed.take(MAX_BODY_CHARS - 1)
        if (cut.isNotEmpty() && cut.last().isHighSurrogate()) cut = cut.dropLast(1)
        return "$cut…"
    }
}
