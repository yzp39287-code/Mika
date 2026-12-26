package com.wangzan101.mika.cap.phone.a11y

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.wangzan101.mika.R
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.privacy.PrivacySession

/**
 * MediaProjection 单帧捕获的前台服务(声明 `foregroundServiceType="mediaProjection"`):
 * 只在用户于前台 Activity 点了屏幕共享同意后才由 [MediaProjectionCapture.capture] 启动;
 * 抓到一帧立即释放 VirtualDisplay / ImageReader / MediaProjection 并 `stopSelf`,不做持续录屏。
 * 隐私对话([PrivacySession.active])进行时直接拒绝并停止。
 */
class MediaProjectionService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var finished = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_CAPTURE || PrivacySession.active) {
            MediaProjectionCapture.deliver(null)
            stopSelf()
            return START_NOT_STICKY
        }
        promoteToForeground()
        val code = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        val mp = if (manager != null && code != 0 && data != null) {
            runCatching { manager.getMediaProjection(code, data) }.getOrNull()
        } else null
        if (mp == null) {
            finish(null)
            return START_NOT_STICKY
        }
        projection = mp
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                // 用户从系统状态栏/弹窗停止共享:按截不到处理,清理并结束
                finish(null)
            }
        }, Handler(Looper.getMainLooper()))
        val metrics = resources.displayMetrics
        val width = metrics.widthPixels.coerceAtLeast(1)
        val height = metrics.heightPixels.coerceAtLeast(1)
        val imageReader = try {
            ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        } catch (e: Exception) {
            MikaLog.w(BUILD_TAG, "media projection reader unavailable", e)
            finish(null)
            return START_NOT_STICKY
        }
        reader = imageReader
        imageReader.setOnImageAvailableListener({ r ->
            if (finished) {
                runCatching { r.acquireLatestImage()?.close() }
                return@setOnImageAvailableListener
            }
            val image = runCatching { r.acquireLatestImage() }.getOrNull()
            val bitmap = image?.let { img ->
                try {
                    imageToBitmap(img, width, height)
                } catch (_: Exception) {
                    null
                } finally {
                    runCatching { img.close() }
                }
            }
            finish(bitmap)
        }, Handler(Looper.getMainLooper()))
        display = try {
            mp.createVirtualDisplay(
                "mika-screen-capture",
                width, height, metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader.surface, null, null,
            )
        } catch (e: Exception) {
            MikaLog.w(BUILD_TAG, "media projection display unavailable", e)
            finish(null)
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    /** 前台服务类型要在 startForeground 时带上 mediaProjection(Android 14+ 强制)。 */
    private fun promoteToForeground() {
        runCatching {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager?.getNotificationChannel(CHANNEL_CAPTURE) == null) {
                manager?.createNotificationChannel(
                    NotificationChannel(CHANNEL_CAPTURE, getString(R.string.screen_share_channel_name), NotificationManager.IMPORTANCE_LOW)
                        .apply { description = getString(R.string.screen_share_channel_desc); setShowBadge(false) },
                )
            }
            val notification: Notification = Notification.Builder(this, CHANNEL_CAPTURE)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(getString(R.string.screen_share_running_title))
                .setContentText(getString(R.string.screen_share_running_text))
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.onFailure { MikaLog.w(BUILD_TAG, "screen capture foreground failed", it) }
    }

    /** 一帧到手或失败:只做一次清理,释放全部系统资源,唤醒等待者并停止服务。 */
    private fun finish(bitmap: Bitmap?) {
        if (finished) return
        finished = true
        runCatching { display?.release() }
        display = null
        runCatching { reader?.close() }
        reader = null
        runCatching { projection?.stop() }
        projection = null
        MediaProjectionCapture.deliver(bitmap)
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() {
        if (!finished) {
            finished = true
            runCatching { display?.release() }
            runCatching { reader?.close() }
            runCatching { projection?.stop() }
            MediaProjectionCapture.deliver(null)
        }
        super.onDestroy()
    }

    private fun imageToBitmap(image: Image, width: Int, height: Int): Bitmap {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * width
        val paddedWidth = width + rowPadding / pixelStride
        val raw = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
        raw.copyPixelsFromBuffer(buffer)
        if (paddedWidth == width) return raw
        val cropped = Bitmap.createBitmap(raw, 0, 0, width, height)
        raw.recycle()
        return cropped
    }

    companion object {
        private const val BUILD_TAG = "MikaScreenCapture"
        const val ACTION_CAPTURE = "com.wangzan101.mika.cap.phone.a11y.CAPTURE_FRAME"
        const val EXTRA_RESULT_CODE = "mika.capture.resultCode"
        const val EXTRA_RESULT_DATA = "mika.capture.resultData"
        const val CHANNEL_CAPTURE = "screen_capture"
        const val NOTIFICATION_ID = 0x5C01
    }
}
