package com.wangzan101.mika.ui.zone

import com.wangzan101.mika.ui.adaptiveLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 双区壳的纯判定:手机/平板断点(和 AdaptiveLayout 的 640 侧栏、840 加宽一致)、底部 Tab 何时显示、
 * 两区页面状态键前缀,以及跨区规则(ZonePolicy)。不需要 Compose 运行时。
 */
class DualZoneShellTest {
    @Test fun phoneLayoutMatchesAdaptiveSidebarBreakpoints() {
        // 手机(OPPO Find X8 Ultra 竖屏)
        assertTrue(isPhoneLayout(412f, 915f))
        // 断点边界:宽 < 640 或高 < 480 都算手机
        assertTrue(isPhoneLayout(639f, 800f))
        assertTrue(isPhoneLayout(640f, 479f))
        assertTrue(isPhoneLayout(900f, 412f)) // 横屏手机:宽够了但高 < 480
        assertFalse(isPhoneLayout(640f, 480f)) // 刚好够平板
        assertFalse(isPhoneLayout(800f, 600f)) // 折叠屏展开
        assertFalse(isPhoneLayout(1280f, 800f)) // iQOO Pad2 横屏
    }

    @Test fun phoneLayoutAgreesWithAdaptiveLayoutNavigationWidth() {
        // 同一组断点:壳说是手机时,AdaptiveLayout 不给常驻侧栏;是平板时按 640 给 280、840 起给 304
        assertEquals(0f, adaptiveLayout(639f, 800f, emptyList(), true).navigationWidth)
        assertEquals(false, adaptiveLayout(639f, 800f, emptyList(), true).hasNavigation)
        assertEquals(0f, adaptiveLayout(900f, 479f, emptyList(), true).navigationWidth)
        assertEquals(false, adaptiveLayout(900f, 479f, emptyList(), true).hasNavigation)
        // 640/840 边界
        assertEquals(280f, adaptiveLayout(640f, 480f, emptyList(), true).navigationWidth)
        assertEquals(0f, adaptiveLayout(639.9f, 480f, emptyList(), true).navigationWidth)
        assertEquals(280f, adaptiveLayout(839f, 900f, emptyList(), true).navigationWidth)
        assertEquals(304f, adaptiveLayout(840f, 900f, emptyList(), true).navigationWidth)
        assertEquals(304f, adaptiveLayout(1280f, 800f, emptyList(), true).navigationWidth)
        // 不要求导航时(非侧栏页)不给侧栏
        assertEquals(false, adaptiveLayout(1280f, 800f, emptyList(), navigation = false).hasNavigation)
    }

    @Test fun bottomTabsOnlyOnPhoneRootWithoutKeyboard() {
        assertTrue(bottomTabsVisible(phone = true, atRoot = true, imeBottomPx = 0))
        assertFalse("键盘弹起时藏底部栏", bottomTabsVisible(phone = true, atRoot = true, imeBottomPx = 720))
        assertFalse("子页不显示底部栏", bottomTabsVisible(phone = true, atRoot = false, imeBottomPx = 0))
        assertFalse("平板的区切换在侧栏", bottomTabsVisible(phone = false, atRoot = true, imeBottomPx = 0))
    }

    @Test fun pageStateKeysArePrefixedByZone() {
        assertEquals("chat:Plans", zonePageKey(Zone.Chat, "Plans"))
        assertEquals("work:Plans", zonePageKey(Zone.Work, "Plans"))
        assertEquals("work:Work", zonePageKey(Zone.Work, "Work"))
        // 同名页在两区不是同一个键,滚动/输入状态不会串
        assertTrue(zonePageKey(Zone.Chat, "Plans") != zonePageKey(Zone.Work, "Plans"))
    }

    @Test fun chatToWorkOnlyExplicit() {
        assertNull(ZonePolicy.handoffTarget(Zone.Chat, explicit = false))
        assertEquals(Zone.Work, ZonePolicy.handoffTarget(Zone.Chat, explicit = true))
        assertFalse(ZonePolicy.canCrossZone(Zone.Chat, Zone.Work, explicit = false))
        assertFalse(ZonePolicy.canCrossZone(Zone.Work, Zone.Chat, explicit = false))
        assertTrue(ZonePolicy.canCrossZone(Zone.Chat, Zone.Work, explicit = true))
        // 同区本来就可以
        assertTrue(ZonePolicy.canCrossZone(Zone.Chat, Zone.Chat, explicit = false))
        assertTrue(ZonePolicy.canCrossZone(Zone.Work, Zone.Work, explicit = false))
    }

    @Test fun rootBackSemantics() {
        // Work 根按返回 → 回对话区;Chat 根交回系统/抽屉
        assertEquals(Zone.Chat, ZonePolicy.rootBack(Zone.Work))
        assertNull(ZonePolicy.rootBack(Zone.Chat))
        assertEquals("chat", CONVERSATION_ZONE_CHAT)
        assertEquals("work", CONVERSATION_ZONE_WORK)
    }

    @Test fun notificationRoutingPicksZoneByStoredTag() {
        // 只有 work 落干事区;chat、旧数据(读不到标记 null)和读不懂的值都落对话区
        assertEquals(Zone.Work, zoneForConversation(CONVERSATION_ZONE_WORK))
        assertEquals(Zone.Chat, zoneForConversation(CONVERSATION_ZONE_CHAT))
        assertEquals(Zone.Chat, zoneForConversation(null))
        assertEquals(Zone.Chat, zoneForConversation(""))
        assertEquals(Zone.Chat, zoneForConversation("bogus"))
        // 空编号和隐私对话编号(pv_)不打开
        assertFalse(conversationOpenable(null))
        assertFalse(conversationOpenable(""))
        assertFalse(conversationOpenable("   "))
        assertFalse(conversationOpenable("pv_abc123"))
        assertTrue(conversationOpenable("conv-1"))
    }
}
