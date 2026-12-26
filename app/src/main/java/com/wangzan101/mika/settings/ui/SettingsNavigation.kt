package com.wangzan101.mika.settings.ui

/** 设置里能进入的子页面;[Home] 是设置首页,[Advanced] 只放排查、调试用的入口。 */
enum class SettingsPage { Home, Advanced, AppAccess, PhoneOps, AppPace, Language, Recommendations, SelfCheck, Developer, DeviceDirectories, RunStats, Backup, Permissions }

/**
 * 子页的上一层。顶栏返回按钮和系统返回键都按这张表走,不要在各子页各记一遍——
 * 两处各写一套就会漏,返回时直接跳回设置首页。[Home] 没有上一层,返回自己。
 */
internal fun SettingsPage.parent(): SettingsPage = when (this) {
    SettingsPage.Home -> SettingsPage.Home
    SettingsPage.Advanced, SettingsPage.PhoneOps,
    SettingsPage.Language, SettingsPage.Recommendations,
    SettingsPage.Backup, SettingsPage.Permissions -> SettingsPage.Home
    SettingsPage.Developer -> SettingsPage.Advanced
    SettingsPage.DeviceDirectories, SettingsPage.AppAccess, SettingsPage.SelfCheck, SettingsPage.AppPace -> SettingsPage.PhoneOps
    SettingsPage.RunStats -> SettingsPage.Developer
}

/**
 * 在这一页按返回去哪:[entry] 是从别处直接打开的那一页(见 SettingsScreen 的 openPage),在它上面返回就离开设置(null),
 * 回到打开它的地方;[jump] 是设置里跨分支跳过来的那一页,返回回到跳出的那页;其余的页照 [parent] 一层层回去。
 */
internal fun SettingsPage.backTo(entry: SettingsPage?, jump: SettingsJump? = null): SettingsPage? = when {
    this == entry -> null
    jump != null && jump.to == this -> jump.from
    else -> parent()
}

/**
 * 设置里从一页跳到另一棵子树里的页(比如 手机操作 › 熄屏和锁屏时 里点权限去 权限页):
 * 在 [to] 上返回回到 [from],不按 [parent] 退到别的分支。
 */
internal data class SettingsJump(val from: SettingsPage, val to: SettingsPage)

/** Depth in the settings hierarchy for directional NavSlide transitions. */
internal fun SettingsPage.depth(): Int = when (this) {
    SettingsPage.Home -> 0
    else -> 1 + parent().depth()
}
