package com.wangzan101.mika.task

import com.wangzan101.mika.diag.MikaLog
import android.content.Context
import android.content.SharedPreferences
import com.wangzan101.mika.settings.KeyCipher
import com.wangzan101.mika.settings.KeystoreKeyCipher
import com.wangzan101.mika.shell.IMikaShell
import com.wangzan101.mika.cap.phone.shell.SharedShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Base64

/** 持久化的一组「原值」;值为 null 表示原本没有这一项。没有记录时 [load] 返回 null。 */
interface MarkerStore {
    fun load(): Map<String, String?>?
    fun save(values: Map<String, String?>)
    fun clear()
}

/** 存在 SharedPreferences 里,同步提交:必须先落盘再去改系统状态。 */
class PrefsMarker(private val prefs: SharedPreferences, private val name: String) : MarkerStore {
    override fun load(): Map<String, String?>? {
        val keys = prefs.getStringSet("$name.keys", null) ?: return null
        return keys.associateWith { prefs.getString("$name.v.$it", null) }
    }

    override fun save(values: Map<String, String?>) {
        val e = prefs.edit()
        clearInto(e)
        e.putStringSet("$name.keys", values.keys.toSet())
        values.forEach { (k, v) -> e.putString("$name.v.$k", v) }
        e.commit()
    }

    override fun clear() {
        prefs.edit().also { clearInto(it) }.commit()
    }

    private fun clearInto(e: SharedPreferences.Editor) {
        prefs.all.keys.filter { it.startsWith("$name.") }.forEach { e.remove(it) }
    }
}

/**
 * Mika 借剪贴板粘贴期间用户原来的剪贴板文字(和 Mika 放进去的文字)的加密留底:外壳进程随 Mika 一起被杀时,
 * 它内存里的原剪贴板就没了,下次启动只能靠这份把用户的内容还回去。用 [cipher] 加密后存成一段文字,还原后删掉。
 */
class ClipBackup(private val read: () -> String?, private val write: (String?) -> Unit, private val cipher: KeyCipher) {
    fun save(original: String, ours: String) {
        val plain = buildJsonObject { put("original", original); put("ours", ours) }.toString().toByteArray()
        write(Base64.getEncoder().encodeToString(cipher.encrypt(plain)))
    }

    /** (原来的文字, Mika 放进去的文字);没有留底、或解不开(密钥已换)时为 null。 */
    fun load(): Pair<String, String>? = runCatching {
        val data = read() ?: return null
        val o = Json.parseToJsonElement(String(cipher.decrypt(Base64.getDecoder().decode(data)))).jsonObject
        o.getValue("original").jsonPrimitive.content to o.getValue("ours").jsonPrimitive.content
    }.getOrNull()

    fun clear() = write(null)
}

/**
 * Mika 异常退出后留下的系统改动(粘贴期间暂时换掉的剪贴板、关掉的系统动画),在下次启动时恢复。
 * 任务期间的改动由任务自己收尾,恢复只处理没人收尾的那些:还在跑的任务([live])的记录不动,
 * 有任务在跑时也不还原剪贴板(那时它可能正借着剪贴板粘贴)。
 * 由 App 建一份、经 [Owner] 给出([live] 要在各任务间共用);等助手时用进程里共用的那条 [sharedShell]。
 */
class TaskRecovery(context: Context, private val sharedShell: SharedShell) {
    private val app = context.applicationContext
    private val clipCipher by lazy { KeystoreKeyCipher(CLIP_KEY_ALIAS) }

    /** 恢复与任务开工时的登记共用,保证二者不交错。 */
    val lock = Mutex()

    /** 还在跑的任务;进程被杀后为空,所有记录都归恢复处理。 */
    private val live = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun pending(): Boolean =
        live.isEmpty() && (prefs().getBoolean(CLIP_HELD, false) || animations(null).holding)

    /** 系统动画的开关;[shell] 只在本进程没有 WRITE_SECURE_SETTINGS 时用。 */
    private fun animations(shell: IMikaShell?) = AnimationHold(GlobalSettings(app) { shell }, PrefsMarker(prefs(), ANIMATIONS))

    /** 任务收尾([endRun] 之后):没有别的任务在跑了就还原系统动画;还原不了的留给下次恢复。 */
    suspend fun releaseAnimations(shell: IMikaShell?) = lock.withLock {
        if (live.isEmpty()) withContext(Dispatchers.IO) {
            if (runCatching { animations(shell).restore() }.getOrDefault(false) != true) MikaLog.w(TAG, "animations not restored yet")
        }
    }

    /** 任务开工:先恢复没人收尾的遗留,再登记为在跑。 */
    suspend fun beginRun(shell: IMikaShell, runKey: String) = lock.withLock {
        withContext(Dispatchers.IO) { recoverWith(shell) }
        live += runKey
    }

    /** 任务收尾之后调用;没恢复成的留在记录里,下次由恢复处理。 */
    fun endRun(runKey: String) {
        live -= runKey
    }

    /** 粘贴期间剪贴板是 Mika 的;进程在这期间结束,下次启动让 shell 把用户原来的剪贴板还回去。 */
    fun markClipHeld(held: Boolean) {
        prefs().edit().putBoolean(CLIP_HELD, held).apply { if (!held) remove(CLIP_BACKUP) }.commit()
    }

    private fun clipBackup() = ClipBackup(
        { prefs().getString(CLIP_BACKUP, null) },
        { v -> prefs().edit().apply { if (v == null) remove(CLIP_BACKUP) else putString(CLIP_BACKUP, v) }.commit() },
        clipCipher,
    )

    /** 换剪贴板成功后留底;加密失败就不留(只是少了进程被杀后的还原)。 */
    fun saveClip(original: String, ours: String) {
        runCatching { clipBackup().save(original, ours) }.onFailure { MikaLog.w(TAG, "clipboard backup not saved", it) }
    }

    /** 已持有 [lock] 时调用。 */
    fun recoverWith(shell: IMikaShell) {
        if (live.isNotEmpty()) return
        if (!runCatching { animations(shell).restore() }.getOrDefault(false)) MikaLog.w(TAG, "animations not restored yet")
        // shell 进程还在就还原它记着的原剪贴板(剪贴板已被用户换掉时它不会动);
        // shell 也被杀过就按加密留底还原,两步都只在剪贴板仍是 Mika 的时才换
        val inShell = runCatching { shell.restoreClip() }.getOrDefault(false)
        val fromBackup = restoreClip(clipBackup()) { o, u -> shell.restoreClipText(o, u) }
        if (inShell && fromBackup) markClipHeld(false)
    }

    /**
     * 启动时调用:有遗留改动就等内置助手连上后恢复;等不到就留到下次(系统动画本进程能写时不等助手)。
     * 等助手时不占锁,免得新任务跟着等;拿到锁后再确认一次还有没有遗留。
     */
    suspend fun recover() {
        if (!pending()) return
        // 系统动画不靠助手:本进程有 WRITE_SECURE_SETTINGS 就先还原(手机重启后助手往往不在)
        lock.withLock {
            if (live.isEmpty()) withContext(Dispatchers.IO) { runCatching { animations(null).restore() } }
        }
        if (!pending()) return
        val connection = sharedShell.acquire()
        try {
            val shell = withTimeoutOrNull(SHELL_WAIT_MS) { connection.shell.filterNotNull().first() } ?: return
            lock.withLock { if (pending()) recoverWith(shell) }
        } finally {
            sharedShell.release()
        }
    }

    private fun prefs() = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 给出进程里那一份的 Application。 */
    interface Owner {
        val taskRecovery: TaskRecovery
    }

    companion object {
        private const val TAG = "MikaTask"
        private const val PREFS = "task_recovery"
        private const val SHELL_WAIT_MS = 60_000L
        private const val CLIP_HELD = "clip_held"
        private const val CLIP_BACKUP = "clip_backup"
        private const val CLIP_KEY_ALIAS = "mika-clip-backup"
        /** 旧版本关动画前记下的原值(见 [AnimationHold]),还原完就清掉。 */
        private const val ANIMATIONS = "animations"

        /**
         * Mika 为干活关着系统动画时,用户原来的动画时长缩放(没设过为 1);没关着时为 null。
         * Mika 自己的界面按它决定要不要动效,不跟着 Mika 临时设的 0 走。
         */
        fun userAnimatorScale(context: Context): Float? {
            val saved = PrefsMarker(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE), ANIMATIONS).load() ?: return null
            val key = android.provider.Settings.Global.ANIMATOR_DURATION_SCALE
            // 这一项已经还原(只剩别的项没还原)时按系统当前值
            if (key !in saved) return null
            return saved[key]?.toFloatOrNull() ?: 1f
        }

        fun of(context: Context): TaskRecovery = (context.applicationContext as? Owner)?.taskRecovery
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement TaskRecovery.Owner to give the task recovery")

        /** 按留底把用户原来的剪贴板还回去;只有已还原、用户已复制别的或没有留底时才删掉留底,读不到时留给下次。 */
        fun restoreClip(backup: ClipBackup, restore: (original: String, ours: String) -> Boolean): Boolean {
            val (original, ours) = backup.load() ?: return true.also { backup.clear() }
            return runCatching { restore(original, ours) }
                .onSuccess { finished -> if (finished) backup.clear() }
                .getOrDefault(false)
        }
    }
}
