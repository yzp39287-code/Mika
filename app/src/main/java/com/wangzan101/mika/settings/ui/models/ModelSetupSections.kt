package com.wangzan101.mika.settings.ui.models

import com.wangzan101.mika.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType

/**
 * 上手时的服务商一组。还没有服务商:「添加服务商」目录直接摊在这里,点一家进它的填 Key 页;
 * 接好以后:每家一行(写明在给哪些用途干活),加「添加服务商」(打开目录)。
 */
@Composable
internal fun ProvidersSection(ui: ModelSetupUi, actions: ModelSetupActions) {
    val c = MikaTheme.colors
    if (ui.providers.isEmpty()) {
        actions.directory?.let { VendorDirectoryContent(AddedVendors(ui.providers), VendorFilter.All, it) }
        return
    }
    GroupCard {
        ui.providers.forEachIndexed { i, p ->
            val line = if (ui.signedOut(p)) ModelsCopy.CHATGPT_SIGNED_OUT else ModelsCopy.providerLine(p, ui)
            // 有用着却没试通过的模型、或跳过测试存下且已经在用:这一行就提醒「没测试通过」
            val warning = ModelsCopy.UNVERIFIED.takeIf {
                ui.unverified(p).isNotEmpty() || (ui.untested(p) && ui.rolesOf(p).isNotEmpty())
            }
            ProviderRow(p, line, first = i == 0, warning = warning) { actions.openProvider(p.id) }
        }
        ListRow(
            MikaIcons.Plus, ModelsCopy.ADD_PROVIDER, titleColor = c.ink, tone = TileTone.Accent,
            onClick = { actions.openDirectory(VendorFilter.Chat) }, modifier = Modifier.testTag("vendor-add"),
        )
    }
    ProbeNote(ui, actions)
    FooterNote(ModelsCopy.KEY_NOTE)
}

/** 存下服务商时的说明;推荐的模型没试通过、还没有主模型时,给「选主模型」(选的时候先试调用)。 */
@Composable
internal fun ProbeNote(ui: ModelSetupUi, actions: ModelSetupActions) {
    val c = MikaTheme.colors
    // 首次上手:服务商一存下,摊开的表单就收起了,推荐的模型还在试调用,这里接着说一声
    if (ui.form.test == ListState.Running && !ui.formOpen && ui.providers.isNotEmpty()) {
        FooterNote(ModelSetupCopy.TESTING, Modifier.testTag("setup-probe-running"))
    }
    ui.probeNote?.let { FooterNote(it, Modifier.testTag("setup-probe-note"), color = c.warn) }
    // 刚存下的那家一个模型都没试通过:直接去选主模型(选的时候先试调用)
    if (ui.pickToProbe != null && !ui.roles.hasMain) {
        Text(
            ModelSetupCopy.PICK_MAIN,
            Modifier.padding(start = 16.dp, bottom = 12.dp).clickable { actions.pickRole(ModelRole.Main) }.testTag("setup-pick-main").padding(vertical = 4.dp),
            style = MikaType.Label, color = c.ink,
        )
    }
}

/** 模型页上列出来的用途:主模型、看图模型。轻量模型不设也照常工作(跟主模型),收在「高级设置」里。 */
internal val PAGE_ROLES = listOf(ModelRole.Main, ModelRole.Vision)

/** 模型页的用途卡。思考强度、上下文这些调法在「高级设置」([AdvancedModelsContent])。 */
@Composable
internal fun RolesSection(ui: ModelSetupUi, onPick: (ModelRole) -> Unit) {
    GroupCard {
        PAGE_ROLES.forEachIndexed { i, role ->
            RoleCard(ModelsCopy.roleIcon(role), ModelsCopy.roleLabel(role), ModelsCopy.roleLine(ui, role), first = i == 0, tag = "role-${role.name.lowercase()}") {
                onPick(role)
            }
        }
    }
}

/**
 * 模型 › 高级设置:不设也能正常用的调法都在这里——轻量模型、各用途的思考强度和上下文、出错时换谁、决策模型。
 * 每一项点进去还是原来那个页面或对话框。
 */
@Composable
internal fun AdvancedModelsContent(ui: ModelSetupUi, actions: ModelSetupActions) {
    GroupLabel(stringResource(R.string.models_advanced_run))
    GroupCard {
        val light = ModelRole.Light
        RoleCard(ModelsCopy.roleIcon(light), ModelsCopy.roleLabel(light), ModelsCopy.roleLine(ui, light), first = true, tag = "role-light") {
            actions.pickRole(light)
        }
        for (role in ModelRole.entries) ReasoningRow(ui, role, first = false) { actions.setReasoningEffort(role, it) }
        for (role in ModelRole.entries) ModelContextRow(ui, role, first = false, actions.setModelContext)
    }
    GroupLabel(stringResource(R.string.models_advanced_failover))
    GroupCard {
        val anyFallback = ModelRole.entries.any { ui.roles.fallbacks(it).isNotEmpty() }
        ListRow(ModelsCopy.FALLBACK_ICON, stringResource(R.string.models_fallbacks), first = true, onClick = actions.openFallbacks,
            modifier = Modifier.testTag("models-fallbacks")) {
            RowValue(if (anyFallback) stringResource(R.string.state_on) else ModelsCopy.UNSET)
            RowChevron()
        }
        ListRow(MikaIcons.Copy, ModelsCopy.GROUPS, onClick = actions.openGroups) { RowChevron() }
    }
    actions.openDecision?.let { openDecision ->
        GroupLabel(stringResource(R.string.settings_advanced_other))
        GroupCard {
            val context = androidx.compose.ui.platform.LocalContext.current
            val decision by remember { com.wangzan101.mika.settings.DecisionSettings.get(context) }.state.collectAsState()
            ListRow(MikaIcons.Route, stringResource(R.string.models_decision), first = true, onClick = openDecision,
                modifier = Modifier.testTag("models-decision")) {
                RowValue(stringResource(if (decision.enabled) R.string.state_on else R.string.state_turned_off))
                RowChevron()
            }
        }
    }
    FooterNote(stringResource(R.string.models_advanced_note))
}
