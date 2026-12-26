package com.wangzan101.mika.cap.phone.a11y

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.projection.MediaProjectionManager
import com.wangzan101.mika.privacy.PrivacySession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * T2 主屏截图兜底:用户在前台显式同意的 MediaProjection **单帧**捕获。
 *
 * - 只在前台 Activity 里由用户点按触发 [createIntent];不静默申请、不后台启动;
 * - 单帧即停:[MediaProjectionService] 抓到一帧就释放 VirtualDisplay/ImageReader/MediaProjection 并 `stopSelf`;
 * - [PrivacySession.active] 时不捕获、不启动服务;
 * - 不保存结果到磁盘,不写画面内容到日志。
 *
 * 同意凭证只留在内存里(进程重启后需用户重新点一次),与 [android.media.projection.MediaProjection] 的一次性语义一致。
 */
object MediaProjectionCapture {
    @Volatile private var resultCode: Int = 0
    @Volatile private var resultData: Intent? = null
    @Volatile private var pending: CompletableDeferred<Bitmap?>? = null

    /** 此刻有没有可用的用户同意(进程内)。 */
    val hasConsent: Boolean get() = resultData != null && resultCode == Activity.RESULT_OK

    /** 生成系统的屏幕共享同意页 Intent;没有 MediaProjection 服务时返回 null。 */
    fun createIntent(context: Context): Intent? = runCatching {
        (context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager)?.createScreenCaptureIntent()
    }.getOrNull()

    /** 用户在系统同意页点了允许:记下这一次同意(只放内存)。 */
    fun setConsent(resultCode: Int, data: Intent?) {
        if (resultCode == Activity.RESULT_OK && data != null) {
            this.resultCode = resultCode
            this.resultData = data
        } else {
            clearConsent()
        }
    }

    /** 用户拒绝、撤销或离开页面:丢弃同意。 */
    fun clearConsent() {
        resultCode = 0
        resultData = null
    }

    /**
     * 抓一帧。没有同意、隐私对话正在进行、服务起不来或超时都返回 null(调用方按"截不到"交还用户)。
     * 超时默认 4 秒;超时后会停止服务并清掉等待,不会留下长驻的前台服务。
     */
    suspend fun capture(context: Context, timeoutMs: Long = 4_000L): Bitmap? {
        if (PrivacySession.active) return null
        val data = resultData ?: return null
        val code = resultCode
        if (code != Activity.RESULT_OK) return null
        val app = context.applicationContext ?: context
        val waiter = CompletableDeferred<Bitmap?>()
        pending = waiter
        val started = runCatching {
            app.startForegroundService(
                Intent(app, MediaProjectionService::class.java)
                    .setAction(MediaProjectionService.ACTION_CAPTURE)
                    .putExtra(MediaProjectionService.EXTRA_RESULT_CODE, code)
                    .putExtra(MediaProjectionService.EXTRA_RESULT_DATA, data),
            )
        }.isSuccess
        if (!started) {
            pending = null
            return null
        }
        return try {
            withTimeoutOrNull(timeoutMs) { waiter.await() }
        } finally {
            pending = null
            runCatching { app.stopService(Intent(app, MediaProjectionService::class.java)) }
        }
    }

    /** 由 [MediaProjectionService] 交回结果(只唤醒当前等待者)。 */
    internal fun deliver(bitmap: Bitmap?) {
        pending?.complete(bitmap)
    }
}
