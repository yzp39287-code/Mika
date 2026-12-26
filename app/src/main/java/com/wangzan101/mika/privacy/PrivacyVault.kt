package com.wangzan101.mika.privacy

import android.content.Context

/**
 * 当前解锁会话的隐私 DB 句柄(仅进程内、仅内存):解锁时打开,上锁/退出时立刻关闭。
 * 不写全局目录、不暴露给全局 ConversationStore/TaskService。
 */
object PrivacyVault {
    @Volatile
    private var db: PrivacyDb? = null

    @Synchronized
    fun open(context: Context, dek: ByteArray, generation: Long): PrivacyDb {
        check(PrivacySession.active && generation == PrivacySession.generation)
        closeLocked()
        val opened = PrivacyDb.open(context, dek)
        db = opened
        return opened
    }

    @Synchronized
    fun current(): PrivacyDb? = db

    @Synchronized
    fun close() {
        closeLocked()
    }

    private fun closeLocked() {
        db?.close()
        db = null
    }
}
