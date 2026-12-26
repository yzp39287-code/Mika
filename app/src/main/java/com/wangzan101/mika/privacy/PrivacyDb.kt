package com.wangzan101.mika.privacy

import android.content.ContentValues
import android.content.Context
import java.io.Closeable
import java.io.File
import net.zetetic.database.sqlcipher.SQLiteDatabase

/** 隐私对话的会话(只存在于加密 DB,不进全局 ConversationStore)。 */
data class PrivacyConversation(val id: String, val title: String, val createdAtMs: Long, val updatedAtMs: Long)

/** 隐私对话的消息(role: user / assistant)。 */
data class PrivacyMessage(
    val id: Long,
    val conversationId: String,
    val role: String,
    val content: String,
    val reasoning: String?,
    val createdAtMs: Long,
    val status: String,
)

/** 隐私库打不开/读写失败:只报固定码,不泄露内容/密码。 */
class PrivacyDbException(val code: String, cause: Throwable? = null) : Exception(code, cause)

/**
 * 隐私专用加密数据库(SQLCipher,`noBackupFilesDir/privacy/chat.db`):
 * 只在解锁后以会话 DEK 作为口令打开;锁定时 [close] 关闭连接。
 * 表:conversations / messages;PRAGMA secure_delete=ON;不建 FTS、不写任何全局目录/账户/标题服务。
 */
class PrivacyDb private constructor(private val db: SQLiteDatabase) : Closeable {
    fun conversations(): List<PrivacyConversation> = guarded {
        val out = mutableListOf<PrivacyConversation>()
        db.query(
            "conversations",
            arrayOf("id", "title", "created_at", "updated_at"),
            null, null, null, null, "updated_at DESC",
        ).use { c ->
            while (c.moveToNext()) {
                out += PrivacyConversation(c.getString(0), c.getString(1), c.getLong(2), c.getLong(3))
            }
        }
        out
    }

    fun conversation(id: String): PrivacyConversation? = guarded {
        db.query(
            "conversations",
            arrayOf("id", "title", "created_at", "updated_at"),
            "id = ?", arrayOf(id), null, null, null,
        ).use { c ->
            if (c.moveToFirst()) PrivacyConversation(c.getString(0), c.getString(1), c.getLong(2), c.getLong(3)) else null
        }
    }

    fun createConversation(nowMs: Long, random: java.security.SecureRandom = java.security.SecureRandom()): PrivacyConversation {
        val id = PrivacyId.newConversationId(random)
        val title = "新对话"
        guarded {
            val values = ContentValues().apply {
                put("id", id)
                put("title", title)
                put("created_at", nowMs)
                put("updated_at", nowMs)
                put("pinned", 0)
            }
            if (db.insert("conversations", null, values) < 0) throw PrivacyDbException("insert_failed")
        }
        return PrivacyConversation(id, title, nowMs, nowMs)
    }

    fun renameConversation(id: String, title: String, nowMs: Long) {
        val safe = title.trim().take(TITLE_MAX)
        if (safe.isEmpty()) return
        guarded {
            val values = ContentValues().apply {
                put("title", safe)
                put("updated_at", nowMs)
            }
            db.update("conversations", values, "id = ?", arrayOf(id))
        }
    }

    fun deleteConversation(id: String) {
        guarded {
            db.beginTransaction()
            try {
                db.delete("messages", "conversation_id = ?", arrayOf(id))
                db.delete("conversations", "id = ?", arrayOf(id))
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    fun messages(conversationId: String): List<PrivacyMessage> = guarded {
        val out = mutableListOf<PrivacyMessage>()
        db.query(
            "messages",
            arrayOf("id", "conversation_id", "role", "content", "reasoning", "created_at", "status"),
            "conversation_id = ?", arrayOf(conversationId), null, null, "id ASC",
        ).use { c ->
            while (c.moveToNext()) {
                out += PrivacyMessage(
                    id = c.getLong(0),
                    conversationId = c.getString(1),
                    role = c.getString(2),
                    content = c.getString(3),
                    reasoning = if (c.isNull(4)) null else c.getString(4),
                    createdAtMs = c.getLong(5),
                    status = c.getString(6),
                )
            }
        }
        out
    }

    /** 追加一条消息并推进会话更新时间;会话标题还是默认时用首条用户消息前 30 字做本地标题(不调任何全局模型)。 */
    fun appendMessage(conversationId: String, role: String, content: String, nowMs: Long, status: String = "done"): Long = guarded {
        db.beginTransaction()
        try {
            val values = ContentValues().apply {
                put("conversation_id", conversationId)
                put("role", role)
                put("content", content)
                put("created_at", nowMs)
                put("status", status)
            }
            val id = db.insert("messages", null, values)
            if (id < 0) throw PrivacyDbException("insert_failed")
            val update = ContentValues().apply { put("updated_at", nowMs) }
            db.update("conversations", update, "id = ?", arrayOf(conversationId))
            if (role == "user") {
                val current = conversation(conversationId)
                if (current != null && current.title == DEFAULT_TITLE) {
                    val local = content.trim().replace(Regex("\\s+"), " ").take(TITLE_MAX)
                    if (local.isNotEmpty()) {
                        db.update("conversations", ContentValues().apply { put("title", local) }, "id = ?", arrayOf(conversationId))
                    }
                }
            }
            db.setTransactionSuccessful()
            id
        } finally {
            db.endTransaction()
        }
    }

    /** 解锁后只在本机加密库里搜;返回命中的会话(按更新时间倒序)。 */
    fun search(query: String): List<PrivacyConversation> {
        val q = query.trim()
        if (q.isEmpty()) return conversations()
        val like = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        val ids = guarded {
            val found = linkedSetOf<String>()
            db.query(
                "messages", arrayOf("conversation_id"), "content LIKE ? ESCAPE '\\'", arrayOf(like),
                null, null, "id DESC",
            ).use { c -> while (c.moveToNext()) found += c.getString(0) }
            found
        }
        if (ids.isEmpty()) return emptyList()
        return conversations().filter { it.id in ids || it.title.contains(q, ignoreCase = true) }
    }

    fun wipeAll() {
        guarded {
            db.beginTransaction()
            try {
                db.delete("messages", null, null)
                db.delete("conversations", null, null)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    override fun close() {
        runCatching { db.close() }.onFailure { privacyFailure("db_close", it) }
    }

    private inline fun <T> guarded(block: () -> T): T = try {
        block()
    } catch (e: PrivacyDbException) {
        privacyFailure(e.code, e)
        throw e
    } catch (e: Exception) {
        privacyFailure("db_error", e)
        throw PrivacyDbException("db_error", e)
    }

    companion object {
        const val DIR_NAME = "privacy"
        const val DB_FILE = "chat.db"
        const val DEFAULT_TITLE = "新对话"
        private const val TITLE_MAX = 60

        /**
         * 用会话 DEK 打开/创建 SQLCipher 数据库。DEK 以十六进制串作为 SQLCipher 口令(SQLCipher 内部再做 KDF)。
         * 文件不存在会新建并建表;已存在但口令不对/损坏会抛 [PrivacyDbException]。
         */
        fun open(context: Context, dek: ByteArray): PrivacyDb {
            val app = context.applicationContext ?: context
            val dir = File(app.noBackupFilesDir, DIR_NAME).apply { mkdirs() }
            val file = File(dir, DB_FILE)
            val passphrase = dek.joinToString("") { "%02x".format(it) }
            try {
                System.loadLibrary("sqlcipher")
            } catch (e: Throwable) {
                throw PrivacyDbException("sqlcipher_unavailable", e)
            }
            val db = try {
                // Never let the default corruption handler delete the private database.
                SQLiteDatabase.openOrCreateDatabase(
                    file.absolutePath, passphrase, null,
                    { _, cause -> throw PrivacyDbException("db_corrupt", cause) },
                    null,
                )
            } catch (e: PrivacyDbException) {
                throw e
            } catch (e: Exception) {
                throw PrivacyDbException("db_open_failed", e)
            } catch (e: Error) {
                throw PrivacyDbException("db_open_failed", e)
            }
            try {
                // This assignment returns one row. execSQL is for statements without results.
                db.rawQuery("PRAGMA secure_delete = ON", emptyArray<String>()).use { cursor ->
                    if (!cursor.moveToFirst() || cursor.getInt(0) != 1) throw PrivacyDbException("db_secure_delete")
                }
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS conversations(" +
                        "id TEXT PRIMARY KEY, title TEXT NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, " +
                        "pinned INTEGER NOT NULL DEFAULT 0, model_binding_id TEXT)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS messages(" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT, conversation_id TEXT NOT NULL, role TEXT NOT NULL, " +
                        "content TEXT NOT NULL, reasoning TEXT, created_at INTEGER NOT NULL, status TEXT NOT NULL DEFAULT 'done')",
                )
            } catch (e: Exception) {
                runCatching { db.close() }.onFailure { privacyFailure("db_close", it) }
                if (e is PrivacyDbException) throw e
                throw PrivacyDbException("db_schema_failed", e)
            }
            return PrivacyDb(db)
        }
    }
}
