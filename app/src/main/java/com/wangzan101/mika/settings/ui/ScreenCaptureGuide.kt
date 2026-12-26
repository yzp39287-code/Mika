package com.wangzan101.mika.settings.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.wangzan101.mika.R
import com.wangzan101.mika.cap.phone.a11y.MediaProjectionCapture
import com.wangzan101.mika.cap.phone.setup.ShellGrantHints
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.theme.MikaIcons

/**
 * 手机操作页/配对阶段的「保活与视觉兜底」引导:
 * - 按厂商族列出手动保活与安全开关(文案见 ShellGrantHints;品牌字面量只在 DeviceProfile.kt 的资源映射里);
 * - 屏幕共享兜底(MediaProjection 单帧):只有用户点这一行、并在系统同意页允许后才可用,单帧即停;
 *   隐私对话进行时不会启动,也不提供任何静默捕获入口。
 */
@Composable
fun ScreenCaptureGuide(modifier: Modifier = Modifier, includeProjection: Boolean = true) {
    val context = LocalContext.current
    val pairing = remember { ShellGrantHints.pairingHints() }
    val keepAlive = remember { ShellGrantHints.keepAliveHints() }
    var consented by remember { mutableStateOf(MediaProjectionCapture.hasConsent) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        MediaProjectionCapture.setConsent(result.resultCode, result.data)
        consented = MediaProjectionCapture.hasConsent
    }

    if (pairing.isNotEmpty() || keepAlive.isNotEmpty()) {
        GroupLabel(stringResource(R.string.capture_guide_title), modifier)
        GroupCard {
            var first = true
            pairing.forEach { hint ->
                ListRow(
                    icon = MikaIcons.Shield,
                    title = stringResource(hint),
                    first = first,
                    titleMaxLines = 4,
                )
                first = false
            }
            keepAlive.forEach { hint ->
                ListRow(
                    icon = MikaIcons.Sun,
                    title = stringResource(hint),
                    first = first,
                    titleMaxLines = 3,
                )
                first = false
            }
        }
    }

    if (includeProjection) {
        GroupLabel(stringResource(R.string.capture_share_section), modifier)
        GroupCard {
            ListRow(
                icon = MikaIcons.Screens,
                title = stringResource(R.string.capture_share_title),
                subtitle = stringResource(if (consented) R.string.capture_share_granted else R.string.capture_share_sub),
                first = true,
                onClick = {
                    // 只在前台 Activity 里、由用户点按才弹系统同意页;拒绝了就保持未授权
                    MediaProjectionCapture.createIntent(context)?.let { intent ->
                        runCatching { launcher.launch(intent) }
                    }
                },
                modifier = Modifier.testTag("screen-capture-share"),
            ) { RowChevron() }
        }
    }
}

/** 用户是否已允许单帧屏幕共享(供设置页/自检显示;只是进程内状态,不落盘)。 */
internal fun screenShareGranted(): Boolean = MediaProjectionCapture.hasConsent

/** 测试/退出时重置进程内同意状态。 */
internal fun resetScreenShareConsent() = MediaProjectionCapture.clearConsent()
