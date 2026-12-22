package com.wangzan101.mika.cap.calendar

import com.wangzan101.mika.cap.phonedata.Access
import com.wangzan101.mika.cap.phonedata.autoGrantable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 个人版只读日历的硬性约束:清单只要 READ_CALENDAR、没有任何写日历的入口,日历权限也不经内置助手授予。
 * 这些都是能在电脑上机械查的,写日历的代码一旦回来,这里先红。
 */
class CalendarReadOnlyTest {
    private val androidNs = "http://schemas.android.com/apk/res/android"

    private fun manifest(): org.w3c.dom.Document = DocumentBuilderFactory.newInstance()
        .apply { isNamespaceAware = true }
        .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))

    @Test fun manifestAsksForReadCalendarAndNothingElse() {
        val permissions = manifest().getElementsByTagName("uses-permission")
        val names = (0 until permissions.length).map { (permissions.item(it) as Element).getAttributeNS(androidNs, "name") }
        assertTrue("READ_CALENDAR 不见了", "android.permission.READ_CALENDAR" in names)
        assertFalse("个人版不申请写日历", "android.permission.WRITE_CALENDAR" in names)
    }

    /** 打开系统日历「新建日程」页的查询入口随写日历工具一起删掉。 */
    @Test fun manifestDoesNotQueryTheCalendarInsertPage() {
        val doc = manifest()
        val intents = doc.getElementsByTagName("intent")
        for (i in 0 until intents.length) {
            val intent = intents.item(i) as Element
            val actions = intent.getElementsByTagName("action")
            val inserts = (0 until actions.length).any {
                (actions.item(it) as Element).getAttributeNS(androidNs, "name") == "android.intent.action.INSERT"
            }
            assertFalse("清单里不该再查日历新建页", inserts)
        }
    }

    /** app 源码里不残留写日历权限名。 */
    @Test fun noWriteCalendarPermissionAnywhereInAppSources() {
        val root = File("src/main")
        val hits = root.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "xml") }
            .filter { it.readText().contains("WRITE_CALENDAR") }
            .map { it.path }.toList()
        assertEquals("源码里出现了 WRITE_CALENDAR", emptyList<String>(), hits)
    }

    /** 日历能力目录与只读兼容层里没有写 provider 的调用。 */
    @Test fun calendarCodeHasNoWriteCalls() {
        val files = listOf(
            File("src/main/java/com/wangzan101/mika/cap/calendar"),
            File("src/main/java/com/wangzan101/mika/cap/phonedata/CalendarData.kt"),
        ).flatMap { if (it.isDirectory) it.walkTopDown().filter { f -> f.isFile && f.extension == "kt" }.toList() else listOf(it) }
        assertTrue(files.isNotEmpty())
        val writes = listOf("resolver.insert(", "resolver.update(", "resolver.delete(", "applyBatch(", "ContentValues(")
        val hits = files.flatMap { f -> writes.filter { f.readText().contains(it) }.map { "${f.name}: $it" } }
        assertEquals("日历代码里出现了写调用", emptyList<String>(), hits)
    }

    /** 手机数据里的日历组只要读权限,且永不经内置助手补授。 */
    @Test fun phoneDataCalendarGroupIsReadOnlyAndNeverAutoGranted() {
        assertEquals(listOf("android.permission.READ_CALENDAR"), Access.Calendar.permissions)
        assertFalse(Access.Calendar.autoGrantable)
        assertTrue(Access.Contacts.autoGrantable)
    }
}
