package com.wangzan101.mika.settings.ui.models

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.settings.Ability
import com.wangzan101.mika.settings.Vendors
import com.wangzan101.mika.ui.theme.MikaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 服务商目录精简后只保留「全部 / 聊天」两种筛选;图片/视频/语音/搜索筛选随功能删除。 */
@RunWith(AndroidJUnit4::class)
class VendorDirectoryTest {
    @get:Rule val compose = createComposeRule()

    private fun show(filter: VendorFilter, picked: MutableList<String>) {
        compose.setContent {
            MikaTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    VendorDirectoryContent(
                        AddedVendors(emptyList(), null, null), filter,
                        VendorDirectoryActions(pick = { picked += it.id }, signIn = { picked += "signin" },
                            local = { picked += "local" }, custom = { picked += "custom" }),
                    )
                }
            }
        }
    }

    @Test fun chatFilterListsChatVendors() {
        val picked = mutableListOf<String>()
        show(VendorFilter.Chat, picked)
        Vendors.all.forEach { v ->
            val node = compose.onNodeWithTag("vendor-${v.id}")
            if (v.can(Ability.Chat)) node.performScrollTo() else node.assertDoesNotExist()
        }
        compose.onNodeWithTag("vendor-openai").performScrollTo().performClick()
        assertEquals(listOf("openai"), picked)
    }

    @Test fun filterChipsOfferOnlyAllAndChat() {
        show(VendorFilter.All, mutableListOf())
        compose.onNodeWithTag("vendor-filter-All").assertExists()
        compose.onNodeWithTag("vendor-filter-Chat").assertExists()
        for (gone in listOf("Image", "Video", "Search", "Voice", "Speak")) {
            compose.onNodeWithTag("vendor-filter-$gone").assertDoesNotExist()
        }
    }

    @Test fun otherWaysSitAboveTheVendors() {
        val picked = mutableListOf<String>()
        show(VendorFilter.All, picked)
        compose.onNodeWithTag("vendor-signin").performScrollTo().performClick()
        compose.onNodeWithTag("vendor-local").performScrollTo().performClick()
        compose.onNodeWithTag("vendor-custom").performScrollTo().performClick()
        assertEquals(listOf("signin", "local", "custom"), picked)
    }

    /** 「其他接法」在服务商列表上面，一进来不用滑就能点到。 */
    @Test fun otherWaysAreAboveTheFirstVendor() {
        show(VendorFilter.All, mutableListOf())
        val way = compose.onNodeWithTag("vendor-custom").fetchSemanticsNode().boundsInRoot.top
        val first = compose.onNodeWithTag("vendor-deepseek").fetchSemanticsNode().boundsInRoot.top
        assertTrue(way < first)
    }
}
