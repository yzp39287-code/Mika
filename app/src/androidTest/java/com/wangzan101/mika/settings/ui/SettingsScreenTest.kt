package com.wangzan101.mika.settings.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.i18n.AppLanguage
import com.wangzan101.mika.memory.ui.MemorySummary
import com.wangzan101.mika.settings.AccessibilityState
import com.wangzan101.mika.settings.Problem
import com.wangzan101.mika.settings.SystemStatus
import com.wangzan101.mika.ui.awaitOne
import com.wangzan101.mika.ui.components.ValueTone
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 精简后的设置首页/高级/权限页:只留模型、手机操作、权限、技能、人格、记忆、语言与外观、备份、高级、隐私对话、关于;
 * MCP/消息渠道/连接电脑/悬浮胶囊/网页搜索/运行环境/插件/自主模式等入口随功能删除。
 */
@RunWith(AndroidJUnit4::class)
class SettingsScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val ready = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true)

    private fun home(
        status: SystemStatus = ready,
        mainModel: String? = "DeepSeek",
        onProblem: (Problem) -> Unit = {},
        opened: MutableList<String> = mutableListOf(),
        language: AppLanguage = AppLanguage.System,
        privacy: Boolean = true,
    ) {
        compose.setContent {
            SettingsContent(
                status = status, androidRelease = "14", mainModel = mainModel, onBack = {}, onProblem = onProblem,
                onOpenModels = { opened += "models" }, onOpenPhoneOps = { opened += "phone" },
                permissions = "全部已开启" to ValueTone.Ok, onOpenPermissions = { opened += "permissions" },
                memorySummary = MemorySummary(memories = 12, skills = 3),
                onOpenMemory = { opened += "memory" }, onOpenSkills = { opened += "skills" },
                onOpenPersonas = { opened += "personas" },
                language = language, onOpenLanguage = { opened += "language" },
                onOpenBackup = { opened += "backup" }, onOpenAdvanced = { opened += "advanced" },
                versionName = "0.1.0", onOpenAbout = { opened += "about" },
                onOpenPrivacy = if (privacy) ({ opened += "privacy" }) else null,
            )
        }
    }

    private fun click(text: String) {
        compose.awaitOne(text).performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test
    fun homeShowsStatusAndMainEntries() {
        home()
        // 一切正常时顶上不放状态卡
        compose.onNodeWithTag("settings-status").assertDoesNotExist()
        // 首页不写组名(「模型」只剩那一行本身)
        compose.onAllNodesWithText("模型").assertCountEquals(1)
        for (gone in listOf("能力", "远程", "偏好", "系统", "数据与隐私", "自动归档对话", "保存操作截图", "MCP 服务器", "消息渠道", "连接电脑", "悬浮胶囊", "网页搜索")) {
            compose.onAllNodesWithText(gone).assertCountEquals(0)
        }
        for (v in listOf("DeepSeek", "全部已开启", "3 个", "12 条", "0.1.0")) {
            compose.awaitOne(v).performScrollTo()
            compose.onNodeWithText(v).assertIsDisplayed()
        }
    }

    @Test
    fun homeRowsOpenTheirPages() {
        val opened = mutableListOf<String>()
        home(opened = opened)
        for (t in listOf("模型", "手机操作", "权限", "技能", "隐私对话", "人格", "记忆", "语言与外观", "备份与数据", "高级", "关于 Mika")) click(t)
        assertEquals(
            listOf("models", "phone", "permissions", "skills", "privacy", "personas", "memory", "language", "backup", "advanced", "about"),
            opened,
        )
        // 应用访问在手机操作页里,侧栏的定时任务/文件不在设置首页
        for (t in listOf("定时任务", "文件", "小应用", "记忆与技能", "常用任务", "应用访问", "任务运行")) compose.onAllNodesWithText(t).assertCountEquals(0)
    }

    /** 隐私对话入口只在给回调时出现(P4);没有隐私对话回调时不显示这一行。 */
    @Test
    fun privacyRowShowsOnlyWithCallback() {
        val opened = mutableListOf<String>()
        home(opened = opened, privacy = true)
        compose.onNodeWithTag("settings-privacy").performScrollTo().performClick()
        assertEquals(listOf("privacy"), opened)
    }

    @Test
    fun privacyRowHiddenWithoutCallback() {
        home(privacy = false)
        compose.onAllNodesWithTag("settings-privacy").assertCountEquals(0)
    }

    @Test
    fun languageRowShowsCurrentLanguage() {
        val opened = mutableListOf<String>()
        home(opened = opened, language = AppLanguage.SimplifiedChinese)
        compose.awaitOne("简体中文").performScrollTo().assertIsDisplayed()
        click("语言与外观")
        assertEquals(listOf("language"), opened)
    }

    /** 高级只剩网络代理和(有权限时)开发者选项;插件/运行环境/环境变量/网页搜索/手机目录/自检都不在这里。 */
    @Test
    fun advancedKeepsOnlyProxyAndDeveloper() {
        val opened = mutableListOf<String>()
        compose.setContent {
            AdvancedSettingsContent(
                onBack = {}, proxy = "http://192.168.1.10:7890", proxyNote = "http://192.168.1.10:7890",
                onOpenProxy = { opened += "proxy" }, showDeveloper = true, onOpenDeveloper = { opened += "dev" },
            )
        }
        for (t in listOf("恢复与修复", "环境变量", "网页搜索", "手机目录", "兼容性自检", "允许脚本创建定时任务", "插件", "运行环境", "沙箱", "重置运行环境")) {
            compose.onAllNodesWithText(t).assertCountEquals(0)
        }
        for (t in listOf("网络代理", "开发者选项")) {
            compose.onNodeWithText(t).performScrollTo().performClick()
        }
        assertEquals(listOf("proxy", "dev"), opened)
    }

    /** 发布版的高级里没有开发者选项。 */
    @Test
    fun developerRowHiddenInRelease() {
        compose.setContent { AdvancedSettingsContent(onBack = {}, showDeveloper = false) }
        compose.onAllNodesWithText("开发者选项").assertCountEquals(0)
    }

    /** 有问题时状态卡变成提示,按钮把问题交给 onProblem。 */
    @Test
    fun statusCardTurnsIntoFixPrompt() {
        val clicked = mutableListOf<Problem>()
        home(
            SystemStatus(34, BuiltinShellStatus.WirelessDebuggingOff, AccessibilityState.On, notificationsAllowed = true),
            onProblem = { clicked += it },
        )
        compose.onNodeWithText("无线调试关着").assertIsDisplayed()
        compose.onAllNodesWithText("一切就绪").assertCountEquals(0)
        compose.onNodeWithText("需要处理").assertIsDisplayed()
        compose.awaitOne("去打开").performClick()
        assertEquals(listOf<Problem>(Problem.PhoneHelper(BuiltinShellStatus.WirelessDebuggingOff)), clicked)
    }

    @Test
    fun noModelAndOldSystem() {
        home(SystemStatus(30, BuiltinShellStatus.Running, AccessibilityState.EnabledNotRunning, notificationsAllowed = false), mainModel = null)
        compose.onNodeWithText("手机操作不可用").assertIsDisplayed()
        compose.onNodeWithText("未设置").assertIsDisplayed()
        compose.onNodeWithText("不支持").assertIsDisplayed()
    }

    /** 权限页只列出保留的权限:无障碍、通知、电池、精确闹钟、只读日历。 */
    @Test
    fun permissionsPageListsRetainedPermissions() {
        compose.setContent { PermissionsScreen(ready, onBack = {}) }
        for (tag in listOf("perm-notifications", "perm-battery", "perm-exactalarm", "perm-calendar")) {
            compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        }
        for (gone in listOf("perm-phone", "perm-contacts", "perm-sms", "perm-calllog", "perm-location", "perm-notificationaccess")) {
            compose.onAllNodesWithTag(gone).assertCountEquals(0)
        }
    }
}
