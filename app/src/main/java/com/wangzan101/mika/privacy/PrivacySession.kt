package com.wangzan101.mika.privacy

/** 隐私对话的 ID 前缀:不进全局 ConversationStore/搜索/任务/提醒。 */
object PrivacyId {
    const val PREFIX = "pv_"

    fun isPrivacyId(id: String?): Boolean = id != null && id.startsWith(PREFIX)

    fun newConversationId(random: java.security.SecureRandom = java.security.SecureRandom()): String {
        val bytes = ByteArray(16).also(random::nextBytes)
        return PREFIX + bytes.joinToString("") { "%02x".format(it) }
    }
}

/**
 * 进程内隐私解锁态(仅内存):
 * - [active] 为真时全局浮层/无障碍读屏/截屏/胶囊必须隐藏或跳过(PrivacySession 是唯一真源);
 * - DEK 只在这里和正在使用的 DB 连接里,锁定时 [Arrays.fill] 清零;
 * - 不上磁盘、不进 savedInstanceState、不进日志。
 */
object PrivacySession {
    @Volatile
    var active: Boolean = false
        private set

    @Volatile
    private var dek: ByteArray? = null

    @Volatile
    internal var generation = 0L
        private set

    @Synchronized
    internal fun activateIfCurrent(expected: Long, newDek: ByteArray): Boolean {
        if (generation != expected) return false
        activate(newDek)
        return true
    }

    @Synchronized
    fun activate(newDek: ByteArray) {
        require(newDek.isNotEmpty()) { "empty DEK" }
        wipeLocked()
        dek = newDek.copyOf()
        active = true
    }

    @Synchronized
    fun deactivate() {
        generation++
        wipeLocked()
        active = false
    }

    @Synchronized
    fun dekCopy(): ByteArray? = dek?.copyOf()

    private fun wipeLocked() {
        dek?.fill(0)
        dek = null
    }
}
