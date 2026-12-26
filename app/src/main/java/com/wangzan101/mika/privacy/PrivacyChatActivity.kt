package com.wangzan101.mika.privacy

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.wangzan101.mika.privacy.ui.PrivacyRoot
import com.wangzan101.mika.ui.theme.MikaTheme

/**
 * 密码锁独立「隐私对话」窗口(独立 task,不导出、无 intent-filter):
 * - FLAG_SECURE + API 33+ 禁最近任务截图;excludeFromRecents 在 Manifest 声明;
 * - 不解析外部 extras(onNewIntent 忽略);
 * - onStop(非配置变更)与 ACTION_SCREEN_OFF 立即上锁:清 DEK、关加密库、刷新锁定代号(界面先锁后清);
 * - 不假设切后台后可保留解锁态/草稿:每次回来都要重新输入隐私密码;进程死亡默认锁定;
 * - 不启动 FGS、不发通知、不注册任何全局监听。
 */
class PrivacyChatActivity : ComponentActivity() {
    private var lockEpoch by mutableIntStateOf(0)

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) lockNow("screen_off")
        }
    }

    /** 立即上锁:清会话 DEK、关 DB、推进锁定代号;不删数据、不弹通知。 */
    private fun lockNow(reason: String) {
        android.util.Log.i("MikaPrivacy", "lock=$reason")
        PrivacySession.deactivate()
        PrivacyVault.close()
        lockEpoch++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(false)
        // 进程重建/首次进入都是锁定态;不自动解锁、不恢复草稿
        lockNow("create")
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenOffReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(screenOffReceiver, filter)
        }
        setContent {
            MikaTheme(dark = isSystemInDarkTheme(), reduceMotion = true) {
                PrivacyRoot(lockEpoch = lockEpoch, onLeavePrivacy = { leavePrivacy() })
            }
        }
    }

    /** 只从应用内显式入口打开;新 Intent 一律忽略,不接外部 extras。 */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(Intent(this, PrivacyChatActivity::class.java))
    }

    override fun onStop() {
        super.onStop()
        // 旋转/配置变化(Manifest 声明了 configChanges)不误锁;其余切后台、息屏、被遮住立即上锁
        if (!isChangingConfigurations) lockNow("stop")
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenOffReceiver) }
        lockNow("destroy")
        super.onDestroy()
    }

    private fun leavePrivacy() {
        lockNow("leave")
        finishAndRemoveTask()
    }
}
