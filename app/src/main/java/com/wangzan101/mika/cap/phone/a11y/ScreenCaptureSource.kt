package com.wangzan101.mika.cap.phone.a11y

import android.graphics.Bitmap
import com.wangzan101.mika.privacy.PrivacySession
import kotlinx.coroutines.CancellationException

/**
 * 屏幕视觉兜底的统一通道(T0 → T3):
 * - T0 无障碍树([CaptureLevel.Tree]):能读树时不截图,树交给读屏;
 * - T1 虚拟屏帧([CaptureLevel.VirtualDisplayFrame]) / 主屏 `AccessibilityService.takeScreenshot`([CaptureLevel.MainScreenshot]);
 * - T2 用户同意的 MediaProjection 单帧([CaptureLevel.MediaProjection],见 [MediaProjectionCapture]);
 * - T3 可选 shell 截图([CaptureLevel.Shell],默认关闭,只有用户显式打开且有内置助手时才给);
 * - 都不行就交还用户([CaptureLevel.Handoff]),不反复重试,也不绕过 FLAG_SECURE。
 *
 * 隐私对话([PrivacySession.active])进行时一律不抓屏。
 */
enum class CaptureLevel { Tree, VirtualDisplayFrame, MainScreenshot, MediaProjection, Shell, Handoff }

/** 捕获前看到的现状;策略是纯函数,便于单测。 */
data class CaptureProbe(
    /** T0:控件树够不够用(够用就不截图)。 */
    val treeAdequate: Boolean = false,
    /** T1:是否有可用的虚拟屏帧(Agent 屏)。 */
    val virtualFrameReady: Boolean = false,
    /** 当前页是系统防截屏/安全页:任何通道都拿不到画面,直接交还用户。 */
    val secureWindow: Boolean = false,
    /** T2:用户是否已在前台显式同意屏幕共享(单帧、用后即停)。 */
    val projectionConsented: Boolean = false,
    /** T3:是否允许内置助手 shell 截图兜底(默认关)。 */
    val shellAllowed: Boolean = false,
)

/** 一次捕获的结果:[source] 是给诊断用的固定码,不记录画面内容。 */
data class CaptureOutcome(
    val bitmap: Bitmap?,
    val level: CaptureLevel,
    val source: String,
    val failure: String? = null,
    val elapsedMs: Long = 0L,
) {
    val ok: Boolean get() = bitmap != null
}

object CapturePolicy {
    /** 按优先级排出的尝试顺序;安全页直接 [CaptureLevel.Handoff]。 */
    fun plan(probe: CaptureProbe): List<CaptureLevel> = buildList {
        if (probe.secureWindow) {
            add(CaptureLevel.Handoff)
            return@buildList
        }
        if (probe.treeAdequate) add(CaptureLevel.Tree)
        if (probe.virtualFrameReady) add(CaptureLevel.VirtualDisplayFrame)
        add(CaptureLevel.MainScreenshot)
        if (probe.projectionConsented) add(CaptureLevel.MediaProjection)
        if (probe.shellAllowed) add(CaptureLevel.Shell)
        add(CaptureLevel.Handoff)
    }

    /** 诊断里的来源码(不写画面内容)。 */
    fun sourceTag(level: CaptureLevel): String = when (level) {
        CaptureLevel.Tree -> "tree"
        CaptureLevel.VirtualDisplayFrame -> "virtual_display"
        CaptureLevel.MainScreenshot -> "accessibility_screenshot"
        CaptureLevel.MediaProjection -> "media_projection"
        CaptureLevel.Shell -> "shell"
        CaptureLevel.Handoff -> "handoff"
    }

    /** 失败码:统一小写短码,只进诊断。 */
    const val FAIL_SECURE = "secure"
    const val FAIL_PRIVACY = "privacy_active"
    const val FAIL_UNAVAILABLE = "unavailable"
    const val FAIL_BLACK_FRAME = "black_frame"
}

/**
 * 统一的屏幕捕获入口:给主屏截图、只读日历之外的"看屏"兜底共用。
 * 各通道做成可注入的 lambda:生产用 [MainScreenCapture]/[MediaProjectionCapture]/[AgentDisplay],
 * 单测用假实现验证优先级、失败降级与隐私拦截。
 */
class ScreenCaptureSource(
    private val virtualFrame: (() -> Bitmap?)? = null,
    private val mainScreenshot: (suspend () -> Bitmap?)? = null,
    private val projection: (suspend () -> Bitmap?)? = null,
    private val shell: (suspend () -> Bitmap?)? = null,
    /** 只记来源/耗时/失败码,不记录画面内容。 */
    private val onDiagnostic: (String) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /**
     * 按 [probe] 尝试抓一张图。树够用时不会调用任何截图通道(调用方用树),返回
     * `bitmap == null, level == Tree, failure == null`。安全页直接 Handoff,不尝试任何通道。
     */
    suspend fun capture(probe: CaptureProbe): CaptureOutcome {
        if (PrivacySession.active) {
            return finish(CaptureOutcome(null, CaptureLevel.Handoff, CapturePolicy.sourceTag(CaptureLevel.Handoff), CapturePolicy.FAIL_PRIVACY, 0L))
        }
        val started = clock()
        if (probe.secureWindow) {
            return finish(CaptureOutcome(null, CaptureLevel.Handoff, CapturePolicy.sourceTag(CaptureLevel.Handoff), CapturePolicy.FAIL_SECURE, 0L))
        }
        val plan = CapturePolicy.plan(probe)
        if (plan.firstOrNull() == CaptureLevel.Tree) {
            return finish(CaptureOutcome(null, CaptureLevel.Tree, CapturePolicy.sourceTag(CaptureLevel.Tree), null, clock() - started))
        }
        val hit = firstCapture(plan) { level ->
            when (level) {
                CaptureLevel.VirtualDisplayFrame -> virtualFrame?.invoke()
                CaptureLevel.MainScreenshot -> mainScreenshot?.invoke()
                CaptureLevel.MediaProjection -> projection?.invoke()
                CaptureLevel.Shell -> shell?.invoke()
                else -> null
            }?.takeIf { !it.isRecycled }
        }
        if (hit != null) {
            return finish(CaptureOutcome(hit.second, hit.first, CapturePolicy.sourceTag(hit.first), null, clock() - started))
        }
        return finish(CaptureOutcome(null, CaptureLevel.Handoff, CapturePolicy.sourceTag(CaptureLevel.Handoff), CapturePolicy.FAIL_UNAVAILABLE, clock() - started))
    }

    private fun finish(outcome: CaptureOutcome): CaptureOutcome {
        runCatching {
            onDiagnostic(
                "screen_capture_source=${outcome.source} elapsed_ms=${outcome.elapsedMs}" +
                    (outcome.failure?.let { " failure=$it" } ?: ""),
            )
        }
        return outcome
    }
}

/**
 * 纯逻辑:按 [plan] 依次尝试,返回第一个非空结果与所在级别;通道抛异常(非取消除外)按这一级没拿到继续下一级,
 * 不反复重试同一级;遇到 [CaptureLevel.Handoff] 停止。测试用泛型 T 替换 Bitmap,免得在 JVM 上碰 Android 图形对象。
 */
internal suspend fun <T : Any> firstCapture(plan: List<CaptureLevel>, fetch: suspend (CaptureLevel) -> T?): Pair<CaptureLevel, T>? {
    for (level in plan) {
        if (level == CaptureLevel.Handoff) break
        val value = try {
            fetch(level)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (value != null) return level to value
    }
    return null
}
