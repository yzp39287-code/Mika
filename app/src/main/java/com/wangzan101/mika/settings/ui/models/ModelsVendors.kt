package com.wangzan101.mika.settings.ui.models

import androidx.compose.foundation.layout.Arrangement
import com.wangzan101.mika.ui.components.pressScale
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.settings.Ability
import com.wangzan101.mika.settings.Provider
import com.wangzan101.mika.settings.Vendor
import com.wangzan101.mika.settings.Vendors
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.PillTone
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.SearchField
import com.wangzan101.mika.ui.components.SelectChip
import com.wangzan101.mika.ui.components.StatusPill
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme

@Composable
internal fun abilityName(a: Ability): String = stringResource(
    when (a) {
        Ability.Chat -> R.string.vendor_ability_chat
        Ability.Image -> R.string.vendor_ability_image
        Ability.Video -> R.string.vendor_ability_video
        Ability.Listen -> R.string.vendor_ability_listen
        Ability.Speak -> R.string.vendor_ability_speak
        Ability.Realtime -> R.string.vendor_ability_realtime
        Ability.Search -> R.string.vendor_ability_search
    },
)

/** 「能用来：聊天」。 */
@Composable
internal fun abilityLine(list: List<Ability>): String =
    stringResource(R.string.vendor_can, list.map { abilityName(it) }.joinToString(" · "))

/** 已添加的聊天服务商这把 Key 能用来做的事:表里和聊天同一把 Key 的那几样。 */
internal fun Provider.keyAbilities(): List<Ability> = Vendors.of(this)?.let { v -> v.abilities.filter(v::sharesKey) }
    ?: listOf(Ability.Chat)

/** 已经接好的服务商:聊天服务商。 */
internal class AddedVendors(val providers: List<Provider>) {
    fun has(v: Vendor): Boolean = providers.any { Vendors.of(it) == v }
}

/**
 * 「服务商」页:上面列出所有接好的服务商,每家写清这把 Key 能用来做什么、在给哪些用途干活;
 * 下面直接摊开「添加服务商」目录,不用再进一层页面。
 */
@Composable
internal fun VendorProvidersSection(
    ui: ModelSetupUi, actions: ModelSetupActions, added: AddedVendors,
    directory: VendorDirectoryActions, initialFilter: VendorFilter = VendorFilter.All,
) {
    GroupCard {
        // 一家聊天服务商都没有:先说一句为什么要接,下面就是「添加服务商」
        if (ui.providers.isEmpty()) {
            ListRow(null, stringResource(R.string.vendor_empty), ModelSetupCopy.LEAD, first = true, modifier = Modifier.testTag("vendor-empty"))
        }
        ui.providers.forEachIndexed { i, p ->
            val line = if (ui.signedOut(p)) ModelsCopy.CHATGPT_SIGNED_OUT else ModelsCopy.providerLine(p, ui)
            val warning = ModelsCopy.UNVERIFIED.takeIf {
                ui.unverified(p).isNotEmpty() || (ui.untested(p) && ui.rolesOf(p).isNotEmpty())
            }
            ProviderRow(p, abilityLine(p.keyAbilities()) + "\n" + line, first = i == 0, warning = warning) { actions.openProvider(p.id) }
        }
    }
    ProbeNote(ui, actions)
    GroupLabel(ModelsCopy.ADD_PROVIDER)
    VendorDirectoryContent(added, initialFilter, directory)
    com.wangzan101.mika.ui.components.FooterNote(ModelsCopy.KEY_NOTE)
}

/** 目录筛选:全部、聊天。 */
enum class VendorFilter {
    All, Chat;

    companion object {
        fun of(a: Ability?): VendorFilter = if (a == null) All else Chat
    }
}

@Composable
internal fun filterName(f: VendorFilter): String = when (f) {
    VendorFilter.All -> stringResource(R.string.vendor_filter_all)
    VendorFilter.Chat -> abilityName(Ability.Chat)
}

/** 目录里点了一家之后去哪:有聊天预设的去填 Key 表单。 */
class VendorDirectoryActions(
    val pick: (Vendor) -> Unit,
    val signIn: () -> Unit,
    val local: () -> Unit,
    val custom: () -> Unit,
)

/**
 * 「添加服务商」目录:上面按名字搜,下面按能做什么筛;每家写清能做什么,已经接好的标「已接」。
 * 账号登录、本地模型、自定义接口是筛选下面一行小按钮。搜索时这一行收起,搜不到的话给一行「自定义接口」。
 */
@Composable
internal fun VendorDirectoryContent(added: AddedVendors, initial: VendorFilter, actions: VendorDirectoryActions) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(initial) }
    androidx.compose.runtime.LaunchedEffect(initial) {
        filter = initial
        query = ""
    }
    SearchField(query, { query = it }, stringResource(R.string.vendor_search_hint), Modifier.padding(top = 4.dp, bottom = 10.dp),
        onClear = { query = "" })
    // 筛选一行排开,放不下时横着滑
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        VendorFilter.entries.forEach { f ->
            SelectChip(filterName(f), filter == f, { filter = f }, Modifier.testTag("vendor-filter-${f.name}"))
        }
    }
    val q = query.trim()
    val ways = OtherWay.entries
    if (q.isEmpty() && ways.isNotEmpty()) OtherWaysRow(ways, actions, Modifier.padding(bottom = 14.dp))
    val shown = Vendors.all.filter { v ->
        (filter == VendorFilter.All || v.can(Ability.Chat)) &&
            (q.isEmpty() || v.name.contains(q, ignoreCase = true) || v.presets.any { it.contains(q, ignoreCase = true) })
    }
    if (shown.isEmpty()) {
        com.wangzan101.mika.ui.components.FooterNote(stringResource(R.string.vendor_none))
        GroupCard(Modifier.padding(top = 12.dp)) {
            ListRow(MikaIcons.Link, stringResource(R.string.vendor_custom), stringResource(R.string.vendor_custom_sub), first = true,
                onClick = actions.custom, modifier = Modifier.testTag("vendor-custom")) { RowChevron() }
        }
    } else {
        GroupCard {
            shown.forEachIndexed { i, v ->
                ListRow(null, v.name, abilityLine(v.abilities), first = i == 0, onClick = { actions.pick(v) },
                    modifier = Modifier.testTag("vendor-${v.id}")) {
                    if (added.has(v)) StatusPill(stringResource(R.string.vendor_added), PillTone.Neutral)
                    RowChevron()
                }
            }
        }
    }
}

/** 目录里服务商以外的三种接法:账号登录、本地模型、自定义接口。 */
private enum class OtherWay { SignIn, Local, Custom }

/** 一行三格的小按钮：图标加名字；不满三个时也按三分之一宽排，不拉满一行。 */
@Composable
private fun OtherWaysRow(ways: List<OtherWay>, actions: VendorDirectoryActions, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ways.forEach { w ->
            when (w) {
                OtherWay.SignIn -> WayButton(MikaIcons.Person, stringResource(R.string.vendor_signin), actions.signIn, "vendor-signin")
                OtherWay.Local -> WayButton(MikaIcons.Phone, stringResource(R.string.vendor_local), actions.local, "vendor-local")
                OtherWay.Custom -> WayButton(MikaIcons.Link, stringResource(R.string.vendor_custom), actions.custom, "vendor-custom")
            }
        }
        repeat(OtherWay.entries.size - ways.size) { Spacer(Modifier.weight(1f)) }
    }
}

@Composable
private fun RowScope.WayButton(icon: ImageVector, label: String, onClick: () -> Unit, tag: String) {
    val c = MikaTheme.colors
    Row(
        Modifier.weight(1f).height(40.dp).pressScale().clip(RoundedCornerShape(12.dp)).background(c.surface)
            .clickable(onClick = onClick).padding(horizontal = 6.dp).testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = c.ink2)
        Text(label, fontSize = 13.5.sp, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
