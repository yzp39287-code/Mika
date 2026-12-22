package com.wangzan101.mika.privacy

import com.wangzan101.mika.backup.BackupEngine
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * 备份/规则静态核对(纯 JVM):隐私库在 noBackupFilesDir/privacy,提醒账本/诊断状态与隐私目录同时从
 * 系统云备份/设备迁移与应用内备份排除。
 */
class PrivacyBackupTest {
    private fun excludes(file: String, section: String? = null): Set<String> {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(file)).documentElement
        val scope = if (section == null) root else {
            val nodes = root.getElementsByTagName(section)
            (0 until nodes.length).map { nodes.item(it) as Element }.first()
        }
        val out = LinkedHashSet<String>()
        val found = scope.getElementsByTagName("exclude")
        for (i in 0 until found.length) {
            val e = found.item(i) as Element
            out += e.getAttribute("domain") + ":" + e.getAttribute("path")
        }
        return out
    }

    @Test fun systemBackupRulesExcludeReminderStateAndPrivacyDir() {
        val rules = "src/main/res/xml"
        val cloud = excludes("$rules/data_extraction_rules.xml", "cloud-backup")
        val transfer = excludes("$rules/data_extraction_rules.xml", "device-transfer")
        val legacy = excludes("$rules/backup_rules.xml")
        for (set in listOf(cloud, transfer, legacy)) {
            assertTrue("file:reminder-occurrences.json missing", "file:reminder-occurrences.json" in set)
            assertTrue("sharedpref:reminder-state.xml missing", "sharedpref:reminder-state.xml" in set)
            assertTrue("file:privacy/ missing", "file:privacy/" in set)
        }
    }

    @Test fun privacyStoragePathsStayLocalAndOutOfBackupZip() {
        // 隐私锁状态与 DB 都在 noBackupFilesDir/privacy(系统不备份),应用内备份也用同一目录名排除
        assertEquals("privacy", PrivacyLockStore.DIR_NAME)
        assertEquals("lock.datastore", PrivacyLockStore.LOCK_FILE)
        assertEquals("privacy", PrivacyDb.DIR_NAME)
        assertEquals("chat.db", PrivacyDb.DB_FILE)
        assertEquals("files/reminder-occurrences.json", BackupEngine.REMINDER_OCCURRENCES_ZIP)
        assertEquals("shared_prefs/reminder-state.xml", BackupEngine.REMINDER_STATE_ZIP)
        assertEquals("reminder-state.xml", BackupEngine.REMINDER_STATE_PREF)
        assertEquals("reminder-occurrences.json", BackupEngine.REMINDER_OCCURRENCES_FILE)
    }

    @Test fun legacyBackupPathsCannotReachPrivacyData() {
        // 系统备份排除规则里只有 file:privacy/;隐私库真实目录在 noBackupFilesDir,不是 filesDir
        val cloud = excludes("src/main/res/xml/data_extraction_rules.xml", "cloud-backup")
        assertTrue(cloud.any { it.contains("privacy") })
        assertTrue("隐私键别名不属于全局 Keystore alias 表", PrivacyKeystore.ALIAS_LOCK.startsWith("mika-privacy-"))
        assertTrue(PrivacyKeystore.ALIAS_DEK.startsWith("mika-privacy-"))
    }
}
