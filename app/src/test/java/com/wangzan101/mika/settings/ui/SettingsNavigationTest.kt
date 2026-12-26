package com.wangzan101.mika.settings.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 设置子页的上一层:顶栏返回按钮和系统返回键共用 [parent] 这一张表。
 * 精简后的子页只剩高级(开发者、运行统计)、手机操作(应用访问、应用节奏、文件夹、自检)、语言、备份、权限、推荐任务。
 */
class SettingsNavigationTest {
    /** 从别处直接打开的页(侧栏的常用任务、修复里的手机操作):返回回到原处,不先退到设置首页;往里点的下一层照常一层层回。 */
    @Test
    fun aPageOpenedDirectlyReturnsToWhereItWasOpenedFrom() {
        for (page in listOf(SettingsPage.Recommendations, SettingsPage.PhoneOps)) {
            assertEquals("$page 直接打开时返回离开设置", null, page.backTo(page))
            assertEquals("$page 从设置首页进来时回首页", SettingsPage.Home, page.backTo(null))
        }
    }

    /** 设置里跨分支跳过去的页(手机操作 › 权限 / 开发者 › 运行统计),返回回到跳出的那页,不退到 parent 那一支。 */
    @Test
    fun aPageJumpedToReturnsToWhereTheJumpStarted() {
        val jump = SettingsJump(SettingsPage.PhoneOps, SettingsPage.Permissions)
        assertEquals(SettingsPage.PhoneOps, SettingsPage.Permissions.backTo(null, jump))
        assertEquals(SettingsPage.Home, SettingsPage.Permissions.backTo(null))
        assertEquals(SettingsPage.Developer, SettingsPage.RunStats.backTo(null, SettingsJump(SettingsPage.Developer, SettingsPage.RunStats)))
    }

    @Test
    fun subPagesReturnToThePageTheyCameFrom() {
        assertEquals(SettingsPage.Home, SettingsPage.Home.parent())

        for (page in listOf(
            SettingsPage.Advanced, SettingsPage.PhoneOps,
            SettingsPage.Language, SettingsPage.Recommendations,
            SettingsPage.Backup, SettingsPage.Permissions,
        )) assertEquals("$page 应返回设置首页", SettingsPage.Home, page.parent())

        for (page in listOf(
            SettingsPage.DeviceDirectories, SettingsPage.AppAccess, SettingsPage.SelfCheck, SettingsPage.AppPace,
        )) assertEquals("$page 应返回手机操作", SettingsPage.PhoneOps, page.parent())

        assertEquals(SettingsPage.Advanced, SettingsPage.Developer.parent())
        assertEquals(SettingsPage.Developer, SettingsPage.RunStats.parent())
    }

    /** 每一页都能顺着上一层回到设置首页,没有环,也不会卡在中间。 */
    @Test
    fun everyPageReachesHomeWithoutCycles() {
        for (page in SettingsPage.entries) {
            var current = page
            val seen = mutableSetOf<SettingsPage>()
            while (current != SettingsPage.Home) {
                assertTrue("$page 的返回链有环:$seen", seen.add(current))
                current = current.parent()
            }
        }
    }
}
