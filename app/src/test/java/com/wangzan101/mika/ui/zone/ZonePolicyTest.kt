package com.wangzan101.mika.ui.zone

import com.wangzan101.mika.ui.PageStyle
import com.wangzan101.mika.ui.Route
import com.wangzan101.mika.ui.style
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZonePolicyTest {
    @Test fun crossZoneOnlyWithExplicitAction() {
        for (from in Zone.entries) for (to in Zone.entries) {
            assertTrue(ZonePolicy.canCrossZone(from, to, explicit = true))
            if (from != to) assertFalse(ZonePolicy.canCrossZone(from, to, explicit = false))
            else assertTrue(ZonePolicy.canCrossZone(from, to, explicit = false))
        }
    }

    @Test fun chatOnlyHandsOffToWorkWhenExplicit() {
        assertNull(ZonePolicy.handoffTarget(Zone.Chat, explicit = false))
        assertEquals(Zone.Work, ZonePolicy.handoffTarget(Zone.Chat, explicit = true))
    }

    @Test fun rootBackOnlyLeavesWorkForChat() {
        assertEquals(Zone.Chat, ZonePolicy.rootBack(Zone.Work))
        assertNull(ZonePolicy.rootBack(Zone.Chat))
    }

    @Test fun workRouteIsItsOwnPage() {
        assertEquals(PageStyle.Own, Route.Work.style)
    }
}
