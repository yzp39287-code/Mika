package com.wangzan101.mika

import com.wangzan101.mika.cap.phone.shell.SystemIntents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 精简后的清单静态核对:保留组件的全名、导出与权限不变(系统授权/闹钟绑定依赖这些名字);
 * 已删功能的组件、权限、硬件特性不再出现;FileProvider 的 grantUriPermissions 配置好;相机仍是可选特性。
 */
class ManifestProvidersTest {
    private val androidNs = "http://schemas.android.com/apk/res/android"

    private fun manifest(): Element = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml")).documentElement

    private fun Element.components(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private fun Element.byName(tag: String, name: String): Element =
        components(tag).singleOrNull { it.getAttributeNS(androidNs, "name") == name }
            ?: error("manifest 里没有 <$tag android:name=\"$name\">")

    @Test
    fun fileProvidersGrantUriPermissionsAndStayPrivate() {
        val doc = manifest()
        val providers = doc.components("provider")
        val fileProviders = providers.filter { p ->
            val metas = p.getElementsByTagName("meta-data")
            (0 until metas.length).any {
                (metas.item(it) as Element).getAttributeNS(androidNs, "name") == "android.support.FILE_PROVIDER_PATHS"
            }
        }
        // 只留工作区/附件/任务报告用的三个 FileProvider;更新器、下载、安装包的 Provider 已随功能删除
        assertEquals(
            setOf(".media.VideoPlaybackFilesProvider", ".chat.AttachFilesProvider", ".ui.ReportFilesProvider"),
            fileProviders.map { it.getAttributeNS(androidNs, "name") }.toSet(),
        )
        for (p in fileProviders) {
            val name = p.getAttributeNS(androidNs, "name")
            // FileProvider.attachInfo 在 grantUriPermissions 不为 true 时抛 SecurityException,进程起不来
            assertEquals("$name grantUriPermissions", "true", p.getAttributeNS(androidNs, "grantUriPermissions"))
            assertEquals("$name exported", "false", p.getAttributeNS(androidNs, "exported"))
        }
    }

    @Test
    fun helperHandoffProviderIsOnlyReachableWithShellLevelPermission() {
        val p = manifest().byName("provider", ".shell.HelperHandoffProvider")
        // shell 要能调到它;普通 App 没有这个权限,连 provider 都拿不到
        assertEquals("true", p.getAttributeNS(androidNs, "exported"))
        assertEquals("android.permission.INTERACT_ACROSS_USERS_FULL", p.getAttributeNS(androidNs, "permission"))
        assertEquals("\${applicationId}.helper", p.getAttributeNS(androidNs, "authorities"))
    }

    /** 保留组件的全名、导出与权限;改名或放宽导出会让旧安装的授权/闹钟绑定失效。 */
    @Test
    fun retainedComponentsKeepTheirNamesAndExposure() {
        val doc = manifest()
        val main = doc.byName("activity", ".ui.MainActivity")
        assertEquals("true", main.getAttributeNS(androidNs, "exported"))
        val task = doc.byName("service", ".task.TaskService")
        assertEquals("false", task.getAttributeNS(androidNs, "exported"))
        assertEquals("specialUse", task.getAttributeNS(androidNs, "foregroundServiceType"))
        val signIn = doc.byName("service", ".settings.ChatGptSignInService")
        assertEquals("false", signIn.getAttributeNS(androidNs, "exported"))
        assertEquals("specialUse", signIn.getAttributeNS(androidNs, "foregroundServiceType"))
        for (name in listOf(".privacy.PrivacyChatActivity", ".self.SelfNotificationActivity", ".takeover.TakeoverActivity", ".ui.viewer.FileViewerActivity")) {
            assertEquals(name, "false", doc.byName("activity", name).getAttributeNS(androidNs, "exported"))
        }
        for (name in listOf(".task.reminder.ReminderActionReceiver", ".task.TriggerAlarmReceiver", ".setup.PairingCodeReceiver")) {
            assertEquals(name, "false", doc.byName("receiver", name).getAttributeNS(androidNs, "exported"))
        }
        for (name in listOf(".task.ScheduleRestoreReceiver", ".setup.BootRestoreReceiver")) {
            assertTrue("$name 由系统启动", doc.byName("receiver", name).getAttributeNS(androidNs, "exported") == "true")
        }
        val a11y = doc.byName("service", ".a11y.MikaAccessibilityService")
        assertEquals("true", a11y.getAttributeNS(androidNs, "exported"))
        assertEquals("android.permission.BIND_ACCESSIBILITY_SERVICE", a11y.getAttributeNS(androidNs, "permission"))
        val focus = doc.byName("activity", ".cap.phone.shell.ScreenOffFocusActivity")
        assertEquals("true", focus.getAttributeNS(androidNs, "exported"))
        assertEquals("android.permission.INTERACT_ACROSS_USERS_FULL", focus.getAttributeNS(androidNs, "permission"))
    }

    /** 已删功能的组件不再出现在清单里(通道/通话/小程序/胶囊/Skydive/MCP/远程/更新器/终端/主动学习…)。 */
    @Test
    fun removedFeatureComponentsAreGone() {
        val doc = manifest()
        val names = listOf("activity", "activity-alias", "service", "receiver", "provider")
            .flatMap { tag -> doc.components(tag).map { it.getAttributeNS(androidNs, "name") } }
        val gonePrefixes = listOf(
            ".calls.", ".voice.", ".voicecall.", ".channel.", ".skydive.", ".miniapp.", ".mcp.", ".capsule.",
            ".teach.", ".terminal.", ".plugin.", ".proactive.", ".sandbox.", ".download.",
        )
        for (n in names) assertTrue("已删组件仍在清单里: $n", gonePrefixes.none { n.startsWith(it) })
        assertFalse("CallStandbyRecoveryJob 已删", names.any { it.contains("CallStandby") })
        assertFalse("McpService 已删", names.any { it.contains("McpService") })
        assertFalse("CapsuleTileService 已删", names.any { it.contains("CapsuleTile") })
        assertFalse("更新 Provider 已删", names.any { it.contains("UpdateFilesProvider") })
        assertTrue(names.contains(".ui.MainActivity"))
    }

    /** 精简删掉的权限/硬件特性不再被声明;保留的权限仍在。 */
    @Test
    fun removedPermissionsAndFeaturesAreGone() {
        val doc = manifest()
        val permissions = doc.components("uses-permission").map { it.getAttributeNS(androidNs, "name") }.toSet()
        val removed = listOf(
            "android.permission.RECORD_AUDIO", "android.permission.CAMERA", "android.permission.CALL_PHONE",
            "android.permission.READ_PHONE_STATE", "android.permission.READ_SMS", "android.permission.SEND_SMS",
            "android.permission.RECEIVE_SMS", "android.permission.READ_CONTACTS", "android.permission.WRITE_CONTACTS",
            "android.permission.READ_CALL_LOG", "android.permission.WRITE_CALL_LOG", "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_COARSE_LOCATION", "android.permission.ACCESS_BACKGROUND_LOCATION",
            "android.permission.REQUEST_INSTALL_PACKAGES", "android.permission.WRITE_CALENDAR",
            "android.permission.FOREGROUND_SERVICE_MICROPHONE", "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
            "android.permission.MODIFY_AUDIO_SETTINGS", "android.permission.READ_MEDIA_VIDEO", "android.permission.READ_MEDIA_AUDIO",
            "android.permission.MANAGE_EXTERNAL_STORAGE", "android.permission.POST_PROMOTED_NOTIFICATIONS",
            "android.permission.CALL_COMPANION_APP", "android.permission.MANAGE_ONGOING_CALLS",
        )
        for (p in removed) assertFalse("已删权限仍在清单里: $p", p in permissions)
        assertTrue("health 权限已删", permissions.none { it.startsWith("android.permission.health.") })
        val keptPermissions = listOf(
            "android.permission.INTERNET", "android.permission.POST_NOTIFICATIONS", "android.permission.SCHEDULE_EXACT_ALARM",
            "android.permission.RECEIVE_BOOT_COMPLETED", "android.permission.WAKE_LOCK", "android.permission.READ_CALENDAR",
            "android.permission.FOREGROUND_SERVICE", "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
            "android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION", "android.permission.READ_MEDIA_IMAGES",
        )
        assertEquals("保留权限缺失", emptyList<String>(), keptPermissions.filterNot { it in permissions })
        val features = doc.components("uses-feature").associate { it.getAttributeNS(androidNs, "name") to it.getAttributeNS(androidNs, "required") }
        // 语音/通话/定位特性随功能删除;只留相机(可选)
        assertEquals(mapOf("android.hardware.camera" to "false"), features)
    }

    /** 清单里登记的组件都按全名找得到类(搬了代码的入口留着同名的薄壳)。 */
    @Test
    fun everyComponentClassExists() {
        val doc = manifest()
        val names = listOf("application", "activity", "service", "receiver", "provider").flatMap { tag ->
            doc.components(tag).map { it.getAttributeNS(androidNs, "name") }
        }
        assertTrue(names.size > 5)
        for (n in names) {
            val full = if (n.startsWith(".")) "com.wangzan101.mika$n" else n
            assertTrue("$full is not a class", runCatching { Class.forName(full, false, javaClass.classLoader) }.isSuccess)
        }
    }

    /**
     * 测试 APK 清单里的页面、服务运行在测试包自己的进程里,那里没有 Kotlin 标准库(和 App 重复的依赖不打进测试 APK):
     * 每个都要有同名的 Java 源文件。类名对不上、或写成 Kotlin,真机上一打开就崩,读屏只读到一块空屏。
     */
    @Test
    fun testApkComponentsAreJavaClassesWithMatchingNames() {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File("src/androidTest/AndroidManifest.xml"))
        val names = listOf("activity", "service", "receiver", "provider").flatMap { tag ->
            val nodes = doc.getElementsByTagName(tag)
            (0 until nodes.length).map { (nodes.item(it) as Element).getAttributeNS(androidNs, "name") }
        }
        assertTrue(names.isNotEmpty())
        for (n in names) {
            val path = "src/androidTest/java/${n.replace('.', '/')}"
            assertTrue("$n has no Java source at $path.java", File("$path.java").isFile)
        }
    }

    /**
     * 相机能力走系统相机/照片选择器,但清单里声明用到相机、且不是必需(没有相机的设备照常安装)。
     * 这条声明不能删:有的系统按 APK 特征给应用分类,没有它时 Mika 可能被当成游戏、限制刷新率。
     */
    @Test
    fun cameraIsDeclaredAsOptionalFeature() {
        val features = manifest().components("uses-feature")
        val camera = features.singleOrNull { it.getAttributeNS(androidNs, "name") == "android.hardware.camera" }
        assertTrue("uses-feature android.hardware.camera is missing", camera != null)
        assertEquals("false", camera!!.getAttributeNS(androidNs, "required"))
    }

    /**
     * 兼容性自检的测试页对外开放只为让内置助手(shell)开它:调用方必须持有 INTERACT_ACROSS_USERS_FULL,普通 App 打不开;
     * 没有 intent-filter,只能按组件名开;单独一个任务、不进最近任务。助手认的类名和清单一致。
     */
    @Test
    fun selfCheckTargetIsOnlyStartableWithShellLevelPermission() {
        val a = manifest().byName("activity", ".selfcheck.SelfCheckTargetActivity")
        assertEquals("true", a.getAttributeNS(androidNs, "exported"))
        assertEquals("android.permission.INTERACT_ACROSS_USERS_FULL", a.getAttributeNS(androidNs, "permission"))
        assertEquals(0, a.getElementsByTagName("intent-filter").length)
        assertEquals(SystemIntents.OWN_PAGE_CLASS, "com.wangzan101.mika" + a.getAttributeNS(androidNs, "name"))
        assertEquals("true", a.getAttributeNS(androidNs, "excludeFromRecents"))
        assertTrue(a.hasAttributeNS(androidNs, "taskAffinity"))
        assertEquals("", a.getAttributeNS(androidNs, "taskAffinity"))
    }

    /** 能力层按组件名打开主界面,这个名字和主界面的类一致。 */
    @Test fun mainPageClassNameMatchesMainActivity() {
        assertEquals(com.wangzan101.mika.ui.MainActivity::class.java.name, SystemIntents.MAIN_PAGE_CLASS)
    }

    @Test fun mainActivityAcceptsSingleAndMultipleSharedFiles() {
        val main = manifest().byName("activity", ".ui.MainActivity")
        val filters = (0 until main.getElementsByTagName("intent-filter").length)
            .map { main.getElementsByTagName("intent-filter").item(it) as Element }
        for (actionName in listOf("android.intent.action.SEND", "android.intent.action.SEND_MULTIPLE")) {
            val matching = filters.filter { filter ->
                val actions = filter.getElementsByTagName("action")
                (0 until actions.length).any { (actions.item(it) as Element).getAttributeNS(androidNs, "name") == actionName }
            }
            assertEquals("Expected one intent-filter for $actionName", 1, matching.size)
            val filter = matching.single()
            val categories = filter.getElementsByTagName("category")
            assertTrue((0 until categories.length).any {
                (categories.item(it) as Element).getAttributeNS(androidNs, "name") == "android.intent.category.DEFAULT"
            })
            val data = filter.getElementsByTagName("data")
            assertTrue((0 until data.length).any {
                (data.item(it) as Element).getAttributeNS(androidNs, "mimeType") == "*/*"
            })
        }
    }

    /** 内置助手进程按这个全名启动。 */
    @Test
    fun helperEntryClassExists() {
        val c = Class.forName(com.wangzan101.mika.core.device.shell.HelperHandoff.HELPER_CLASS, false, javaClass.classLoader)
        assertTrue(c.methods.any { it.name == "main" && java.lang.reflect.Modifier.isStatic(it.modifiers) })
    }
}
