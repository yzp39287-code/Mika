package com.wangzan101.mika.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemPermissionsTest {
    /** 只有用得到又没开的才算缺:功能没开时它要的权限不算,电池「已优化」能干活也不算。 */
    @Test
    fun onlyUsedAndOffCountsAsMissing() {
        assertTrue(PermissionRow(SystemPermission.Accessibility, PermissionLevel.Off, used = true).missing)
        assertFalse(PermissionRow(SystemPermission.Accessibility, PermissionLevel.Off, used = false).missing)
        assertFalse(PermissionRow(SystemPermission.Battery, PermissionLevel.Partly, used = true).missing)
        assertFalse(PermissionRow(SystemPermission.ExactAlarm, PermissionLevel.On, used = true).missing)
    }

    /** 干活一直要用的四项在上面一组,其余是功能用到时才要。 */
    @Test
    fun groups() {
        assertEquals(
            listOf(SystemPermission.Accessibility, SystemPermission.Notifications, SystemPermission.Battery, SystemPermission.ExactAlarm),
            SystemPermission.entries.filter { it.always },
        )
    }

    /** 只读日历不是「一直要开」的那一类:没授过不算缺,授权只能由用户点出来。 */
    @Test
    fun calendarIsAnOnDemandPermission() {
        assertFalse(SystemPermission.Calendar.always)
        assertEquals("perm_calendar", SystemPermission.Calendar.focusKey)
        assertEquals(listOf(android.Manifest.permission.READ_CALENDAR), SystemPermissions.CALENDAR)
    }

    /** 提醒频道被关掉/调低到不弹出/所在分组被屏蔽都要算「要处理」;还没建频道(首次发提醒才建)或高重要度不算。 */
    @Test
    fun reminderChannelLoweredCountsAsNeedingAttention() {
        assertFalse(SystemPermissions.reminderChannelNeedsAttention(null, groupBlocked = false))
        assertFalse(SystemPermissions.reminderChannelNeedsAttention(android.app.NotificationManager.IMPORTANCE_HIGH, groupBlocked = false))
        // 被关、被调低到不弹出(< HIGH)、分组被屏蔽
        assertTrue(SystemPermissions.reminderChannelNeedsAttention(android.app.NotificationManager.IMPORTANCE_NONE, groupBlocked = false))
        assertTrue(SystemPermissions.reminderChannelNeedsAttention(android.app.NotificationManager.IMPORTANCE_DEFAULT, groupBlocked = false))
        assertTrue(SystemPermissions.reminderChannelNeedsAttention(android.app.NotificationManager.IMPORTANCE_LOW, groupBlocked = false))
        assertTrue(SystemPermissions.reminderChannelNeedsAttention(android.app.NotificationManager.IMPORTANCE_HIGH, groupBlocked = true))
    }
}
