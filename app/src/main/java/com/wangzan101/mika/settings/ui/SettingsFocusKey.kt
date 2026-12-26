package com.wangzan101.mika.settings.ui

/**
 * 设置页内部条目的定位标识: 搜索索引([SettingsSearchIndex])
 * 和各设置子页的定位高亮共用这里的常量,避免字符串手写拼错。
 */
object SettingsFocusKey {
    // 手机操作
    const val AUTONOMOUS = "autonomous"
    const val OPERATING_PACE = "operating_pace"
    const val ACCESSIBILITY = "accessibility"
    const val WIRELESS = "wireless_debugging"
    const val SPLASH_SKIP = "splash_skip"
    // 手机操作 › 熄屏和锁屏时
    const val LOCK_SCREEN_TASKS = "lock_screen_tasks"
    const val LOCK_SCREEN_CREDENTIAL = "lock_screen_credential"
    const val SCREEN_OFF_BATTERY = "screen_off_battery"
    const val SCREEN_OFF_ALARM = "screen_off_alarm"
    // 权限
    const val PERM_NOTIFICATIONS = "perm_notifications"
    const val PERM_CALENDAR = "perm_calendar"

    // 语言与外观
    const val APPEARANCE = "appearance"
    const val ACCENT_COLOR = "accent_color"
    const val BACKGROUND_SKIN = "background_skin"
    const val CUSTOM_LOGO = "custom_logo"
    const val APP_LANGUAGE = "app_language"

    /** 全部页内定位标识,供单测核对索引没有漏标或拼错。 */
    val ALL: Set<String> = setOf(
        LOCK_SCREEN_TASKS,
        LOCK_SCREEN_CREDENTIAL,
        SCREEN_OFF_BATTERY,
        SCREEN_OFF_ALARM,
        PERM_NOTIFICATIONS,
        PERM_CALENDAR,
        AUTONOMOUS,
        OPERATING_PACE,
        ACCESSIBILITY,
        WIRELESS,
        SPLASH_SKIP,
        APPEARANCE,
        ACCENT_COLOR,
        BACKGROUND_SKIN,
        CUSTOM_LOGO,
        APP_LANGUAGE,
    )
}
