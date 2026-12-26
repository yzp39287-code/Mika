package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.R
import com.wangzan101.mika.settings.ui.SettingsDestination.ModelRoute
import com.wangzan101.mika.settings.ui.SettingsDestination.Page

/**
 * 设置搜索能找到的页面和页内条目。顺序就是同分时的先后,按设置首页从上到下、再到各级子页排。
 *
 * 加了新的设置子页([SettingsPage]),在这里登记一条,或者在 [unindexedPages] 写明为什么不登记;
 * `SettingsSearchIndexTest` 会核对两边。条目的标题、所在位置和同义选项都用设置里本来的字符串资源,
 * 所以各界面语言自动跟上,不另写关键词。
 */
internal object SettingsSearchIndex {
    private val MODEL = R.string.settings_model
    private val PERMISSIONS = R.string.settings_permissions
    private val ADVANCED = R.string.settings_advanced
    /** 侧栏功能列表里的功能不在设置里,搜索照样能找到,位置写「侧栏」。 */
    private val SIDEBAR = R.string.settings_path_sidebar

    private fun pageItem(
        page: SettingsPage,
        key: String,
        title: Int,
        path: List<Int>,
        requires: SettingsRequirement? = null,
        aliases: List<Int> = emptyList(),
    ) = SettingsSearchEntry(key, Page(page, key), title, path, requires, aliases)

    private fun modelRoute(
        id: String,
        route: SettingsModelRoute,
        title: Int,
        path: List<Int> = listOf(MODEL),
    ) = SettingsSearchEntry(id, ModelRoute(route), title, path, SettingsRequirement.ModelSubPages)

    val entries: List<SettingsSearchEntry> = listOf(
        SettingsSearchEntry("models", SettingsDestination.Models, MODEL),
        modelRoute("usage", SettingsModelRoute.Usage, R.string.usage_title),

        SettingsSearchEntry("phone_ops", Page(SettingsPage.PhoneOps), R.string.settings_phone_ops, emptyList()),
        SettingsSearchEntry(
            "helper", Page(SettingsPage.PhoneOps, SettingsFocusKey.WIRELESS), R.string.phone_connection, listOf(R.string.settings_phone_ops),
            SettingsRequirement.Recovery,
            aliases = listOf(R.string.selfcheck_check_helper, R.string.phone_transport_wireless, R.string.phone_start_usb),
        ),
        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.SPLASH_SKIP, R.string.settings_splash_skip, listOf(R.string.settings_phone_ops)),
        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.LOCK_SCREEN_TASKS, R.string.device_local_title, listOf(R.string.settings_phone_ops, R.string.plans_screen_off_title)),
        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.LOCK_SCREEN_CREDENTIAL, R.string.device_access_credential, listOf(R.string.settings_phone_ops, R.string.plans_screen_off_title)),
        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.AUTONOMOUS, R.string.dev_autonomy, listOf(R.string.settings_phone_ops, R.string.phone_ops_group_work)),
        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.OPERATING_PACE, R.string.settings_pace, listOf(R.string.settings_phone_ops, R.string.phone_ops_group_work)),
        SettingsSearchEntry("app_pace", Page(SettingsPage.AppPace), R.string.settings_pace_per_app, listOf(R.string.settings_phone_ops, R.string.settings_pace)),

        SettingsSearchEntry("permissions", Page(SettingsPage.Permissions), R.string.settings_permissions, emptyList()),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.ACCESSIBILITY, R.string.settings_a11y, listOf(PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.PERM_NOTIFICATIONS, R.string.perm_notifications, listOf(PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.SCREEN_OFF_BATTERY, R.string.perm_battery, listOf(PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.SCREEN_OFF_ALARM, R.string.plans_screen_off_alarm, listOf(PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.PERM_CALENDAR, R.string.perm_calendar, listOf(PERMISSIONS)),
        SettingsSearchEntry("device_directories", Page(SettingsPage.DeviceDirectories), R.string.device_dirs_entry, listOf(R.string.settings_phone_ops, R.string.phone_ops_group_work)),
        SettingsSearchEntry("app_access", Page(SettingsPage.AppAccess), R.string.appaccess_title, listOf(R.string.settings_phone_ops)),

        SettingsSearchEntry("language", Page(SettingsPage.Language), R.string.settings_language_appearance, emptyList()),
        pageItem(
            SettingsPage.Language,
            SettingsFocusKey.APPEARANCE,
            R.string.appearance_group,
            listOf(R.string.settings_language_appearance),
            aliases = listOf(R.string.appearance_light, R.string.appearance_dark),
        ),
        pageItem(SettingsPage.Language, SettingsFocusKey.ACCENT_COLOR, R.string.accent_group, listOf(R.string.settings_language_appearance)),
        pageItem(SettingsPage.Language, SettingsFocusKey.BACKGROUND_SKIN, R.string.skin_group, listOf(R.string.settings_language_appearance)),
        pageItem(SettingsPage.Language, SettingsFocusKey.CUSTOM_LOGO, R.string.logo_group, listOf(R.string.settings_language_appearance)),
        pageItem(SettingsPage.Language, SettingsFocusKey.APP_LANGUAGE, R.string.language_title, listOf(R.string.settings_language_appearance)),

        SettingsSearchEntry("personas", SettingsDestination.Personas, R.string.persona_title, emptyList(), SettingsRequirement.Personas),

        SettingsSearchEntry("backup", Page(SettingsPage.Backup), R.string.backup_title, emptyList()),

        SettingsSearchEntry("advanced", Page(SettingsPage.Advanced), ADVANCED, emptyList()),
        SettingsSearchEntry("skills", SettingsDestination.Skills, R.string.memory_skills, emptyList(), SettingsRequirement.Memory),
        SettingsSearchEntry("memory", SettingsDestination.Memory, R.string.memory_memory, emptyList(), SettingsRequirement.Memory),
        SettingsSearchEntry("proxy", SettingsDestination.Proxy, R.string.net_proxy, listOf(ADVANCED, R.string.settings_advanced_other)),
        SettingsSearchEntry("self_check", Page(SettingsPage.SelfCheck), R.string.selfcheck_title, listOf(R.string.settings_phone_ops), SettingsRequirement.Recovery),
        SettingsSearchEntry("developer", Page(SettingsPage.Developer), R.string.settings_developer, listOf(ADVANCED, R.string.settings_advanced_other), SettingsRequirement.Developer),
        SettingsSearchEntry("run_stats", Page(SettingsPage.RunStats), R.string.metrics_title, listOf(ADVANCED, R.string.settings_developer), SettingsRequirement.Developer),

        SettingsSearchEntry("about", SettingsDestination.About, R.string.settings_about, emptyList()),

        // 侧栏功能列表里的功能,和侧栏默认顺序一样
        SettingsSearchEntry("plans", SettingsDestination.Plans, R.string.drawer_plans, listOf(SIDEBAR)),
        SettingsSearchEntry("files", SettingsDestination.Files, R.string.file_library_title, listOf(SIDEBAR)),
        SettingsSearchEntry("recommendations", Page(SettingsPage.Recommendations), R.string.recommendations_title, listOf(SIDEBAR)),
    )

    /** 设置里有、但不进搜索的子页,和不登记的原因。 */
    val unindexedPages: Map<SettingsPage, String> = mapOf(
        SettingsPage.Home to "设置首页本身,搜索框就在这一页",
    )

    /** 在 [have] 这些能力下设置里看得到的条目。 */
    fun available(have: Set<SettingsRequirement>): List<SettingsSearchEntry> =
        entries.filter { e -> e.requires.let { it == null || it in have } }

    /** 按当前界面语言取字([text] 由字符串资源编号取字)。 */
    fun resolve(entries: List<SettingsSearchEntry>, text: (Int) -> String): List<SettingsSearchItem> =
        entries.map { e ->
            SettingsSearchItem(e, text(e.title), e.path.joinToString(PATH_SEPARATOR) { text(it) }, e.aliases.map(text))
        }

    private const val PATH_SEPARATOR = " › "
}
