package com.wangzan101.mika.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaSize
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType

/**
 * 输入栏动作区的「交给干事」:对话区唯一能把手上的话/附件交给干事区的显式动作。
 * 克制的一颗浅底胶囊,触控高度 ≥48dp,颜色/字号只取 MikaTheme;没有字也没有附件时不显示(由调用方控制)。
 */
@Composable
fun HandoverButton(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = MikaTheme.colors
    val label = stringResource(R.string.chat_handover_action)
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clip(MikaShapes.Pill)
            .background(c.neutralSoft)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag("chat-handover"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(MikaIcons.Steer, null, Modifier.size(MikaSize.SmallIcon), tint = if (enabled) c.ink else c.ink3)
        Text(label, style = MikaType.Label, color = if (enabled) c.ink else c.ink3, maxLines = 1)
    }
}

/**
 * 顶栏隐私对话锁图标:对话页顶部自己的入口,不改变当前区、不进普通对话列表。
 * 48dp 触控区,图标和颜色沿用顶栏的 MikaTheme token;实际打开隐私对话由 P4 接独立 Activity。
 */
@Composable
internal fun PrivacyTopBarButton(onClick: () -> Unit) {
    val c = MikaTheme.colors
    val label = stringResource(R.string.chat_privacy_chat)
    Box(
        Modifier.size(48.dp).clip(TopBarShape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .testTag("chat-privacy"),
        contentAlignment = Alignment.Center,
    ) {
        Icon(MikaIcons.Lock, label, Modifier.size(MikaSize.Icon), tint = c.ink)
    }
}
