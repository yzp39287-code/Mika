package com.wangzan101.mika.ui.zone

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaMotion
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType

/** 手机断点:宽度 < 640dp 或高度 < 480dp(和 [com.wangzan101.mika.ui.AdaptiveLayout] 的侧栏条件一致)。 */
fun isPhoneLayout(maxWidthDp: Float, maxHeightDp: Float): Boolean = maxWidthDp < 640f || maxHeightDp < 480f

/** 底部双区 Tab 什么时候显示:手机、当前区在根页面、且输入法没弹起(键盘弹出时让位给输入栏)。 */
fun bottomTabsVisible(phone: Boolean, atRoot: Boolean, imeBottomPx: Int): Boolean = phone && atRoot && imeBottomPx <= 0

/** 两区的页面状态键:加区前缀,避免 Chat 和 Work 的同名页共享滚动/输入状态。 */
fun zonePageKey(zone: Zone, page: String): String = "${zone.name.lowercase()}:$page"

/**
 * 通知/深链带来的对话编号要不要打开:空编号、隐私对话编号(`pv_`,P4;不进 ConversationStore)一律忽略。
 */
fun conversationOpenable(id: String?): Boolean = !id.isNullOrBlank() && !id.startsWith("pv_")

/**
 * 按 ConversationStore 的区标记决定落到哪个区:只有 `work` 落干事区;`chat`、缺省(旧数据)和读不懂的都落对话区。
 */
fun zoneForConversation(zoneTag: String?): Zone = if (zoneTag == CONVERSATION_ZONE_WORK) Zone.Work else Zone.Chat

/** 底部栏总高(不含手势条):两只 Tab 各占一半,触控目标远大于 48dp。 */
private val ZoneTabHeight = 56.dp

/** 侧栏里区切换的每一段高度:48dp,满足最小触控目标。 */
private val ZoneSwitchItemHeight = 48.dp

/**
 * 手机底部双 Tab:对话 / 干事。只在区根页面且键盘收起时由 [DualZoneShell] 显示。
 * 选中项用正文色加粗,未选用辅助色;手势条、刘海由 [WindowInsets.navigationBars] / [WindowInsets.displayCutout] 让出。
 */
@Composable
fun ZoneTabBar(selected: Zone, onSelect: (Zone) -> Unit, modifier: Modifier = Modifier) {
    val c = MikaTheme.colors
    val reduce = MikaTheme.reduceMotion
    Column(modifier.fillMaxWidth().background(c.surface)) {
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.hair))
        Row(
            Modifier.fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout))
                .height(ZoneTabHeight),
        ) {
            Zone.entries.forEach { zone ->
                val on = zone == selected
                val interaction = remember { MutableInteractionSource() }
                val tint by animateColorAsState(if (on) c.ink else c.ink3, MikaMotion.switch(reduce), label = "zone-tab-tint")
                val label = stringResource(if (zone == Zone.Chat) R.string.zone_tab_chat else R.string.zone_tab_work)
                Column(
                    Modifier.weight(1f).fillMaxHeight()
                        .selectable(
                            selected = on,
                            interactionSource = interaction,
                            indication = LocalIndication.current,
                            role = Role.Tab,
                        ) { if (!on) onSelect(zone) }
                        .testTag(if (zone == Zone.Chat) "zone-tab-chat" else "zone-tab-work"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        if (zone == Zone.Chat) MikaIcons.Chats else MikaIcons.ListChecks,
                        contentDescription = null,
                        modifier = Modifier.size(23.dp),
                        tint = tint,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        label,
                        style = if (on) MikaType.Micro.copy(fontWeight = FontWeight.SemiBold) else MikaType.Micro,
                        color = tint,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * 平板/折叠屏侧栏顶部的区切换:两段等宽的分段控件,选中一段浮起。
 * 放在 Chat 侧栏顶部(经 [com.wangzan101.mika.chat.ui.ChatWithDrawer] 的 zoneBar)和 [com.wangzan101.mika.work.ui.WorkSidebar] 顶部。
 */
@Composable
fun ZoneSwitch(selected: Zone, onSelect: (Zone) -> Unit, modifier: Modifier = Modifier) {
    val c = MikaTheme.colors
    val reduce = MikaTheme.reduceMotion
    Row(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
            .background(c.fill, MikaShapes.Card).padding(3.dp),
    ) {
        Zone.entries.forEach { zone ->
            val on = zone == selected
            val interaction = remember { MutableInteractionSource() }
            val bg by animateColorAsState(if (on) c.surface else Color.Transparent, MikaMotion.switch(reduce), label = "zone-switch-bg")
            val fg by animateColorAsState(if (on) c.ink else c.ink2, MikaMotion.switch(reduce), label = "zone-switch-fg")
            Box(
                Modifier.weight(1f).height(ZoneSwitchItemHeight)
                    .then(
                        if (on) Modifier.shadow(1.dp, MikaShapes.Chip, clip = false, ambientColor = c.cardShadow, spotColor = c.cardShadow)
                        else Modifier,
                    )
                    .background(bg, MikaShapes.Chip)
                    .clip(MikaShapes.Chip)
                    .selectable(
                        selected = on,
                        interactionSource = interaction,
                        indication = LocalIndication.current,
                        role = Role.Tab,
                    ) { if (!on) onSelect(zone) }
                    .testTag(if (zone == Zone.Chat) "zone-switch-chat" else "zone-switch-work"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(if (zone == Zone.Chat) R.string.zone_tab_chat else R.string.zone_tab_work),
                    style = MikaType.Body.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal),
                    color = fg,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * 对话 / 干事双区壳。
 *
 * 手机([isPhoneLayout]):区内内容占满、底部 [ZoneTabBar] 固定在内容下方;输入法弹起或当前区不在根页面时
 * 由调用方传 `showTabs = false`(以及壳自己看输入法高度)隐藏底部栏。底部栏显示时,内容区消费掉
 * [WindowInsets.navigationBars],避免内容里的输入栏再叠一层手势条留白;手势条只由底部栏让一次。
 * 平板:内容由调用方按 [com.wangzan101.mika.ui.AdaptiveLayout] 自己排(左栏 ChatWithDrawer / WorkSidebar + 右侧详情),
 * 区切换由调用方放在侧栏顶部([ZoneSwitch] 经 `zoneBar` 传入);壳只负责按区显示对应内容。
 *
 * 切区不重建两区各自的 NavStack / PageStates:调用方用两个栈、两套页面状态,内容 lambda 每次按当前区组合。
 */
@Composable
fun DualZoneShell(
    zone: Zone,
    onZoneChange: (Zone) -> Unit,
    showTabs: Boolean,
    modifier: Modifier = Modifier,
    chat: @Composable () -> Unit,
    work: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val phone = isPhoneLayout(maxWidth.value, maxHeight.value)
        val imeBottom = WindowInsets.ime.getBottom(LocalDensity.current)
        val tabs = bottomTabsVisible(phone = phone, atRoot = showTabs, imeBottomPx = imeBottom)
        if (phone) {
            Column(Modifier.fillMaxSize()) {
                Box(
                    Modifier.weight(1f).fillMaxWidth()
                        .then(if (tabs) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier),
                ) {
                    if (zone == Zone.Chat) chat() else work()
                }
                if (tabs) ZoneTabBar(zone, onZoneChange)
            }
        } else {
            if (zone == Zone.Chat) chat() else work()
        }
    }
}
