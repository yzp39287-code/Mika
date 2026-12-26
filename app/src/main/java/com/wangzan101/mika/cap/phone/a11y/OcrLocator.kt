package com.wangzan101.mika.cap.phone.a11y

import android.graphics.Bitmap
import com.wangzan101.mika.core.screen.uistate.VisibleTextLine

/** 本地 OCR 定位到的一处文字;坐标是截图像素中心点,`source` 固定 `ocr`,只是本地识别,不等于界面事实。 */
data class OcrHit(
    val text: String,
    val x: Int,
    val y: Int,
    val source: String = "ocr",
    val confident: Boolean = true,
)

/**
 * 没有视觉模型时的本地 OCR 定位(ML Kit 中文+拉丁,见 [PhoneOcr]):
 * 在识别出的文字行里按「原文精确匹配 > 包含匹配」挑一条,返回中心点并标 `source=ocr`;
 * 置信度低或没有匹配时不猜(返回 null),由调用方交还用户或让模型用坐标重试。
 *
 * [best] 是纯函数,便于 JVM 单测;[locate] 会消费传入的位图(由 [PhoneOcr] 在两套识别器完成后释放),
 * 调用方需要保留原图时先 `copy`。
 */
object OcrLocator {
    /** 置信度门槛(ML Kit 有的模型不给置信度,为 null 时按可用处理)。 */
    const val MIN_CONFIDENCE = 0.5f

    fun best(lines: List<VisibleTextLine>, target: String, text: String?): OcrHit? {
        val want = text?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val goal = target.trim().lowercase().takeIf { it.isNotEmpty() } ?: want ?: return null
        val scored = lines.mapNotNull { line ->
            val value = line.text.trim()
            if (value.isEmpty()) return@mapNotNull null
            val hay = value.lowercase()
            val score = when {
                hay == goal -> 4
                want != null && hay == want -> 4
                hay.contains(goal) -> 3
                want != null && hay.contains(want) -> 2
                // 目标是较长描述时,允许行里包含目标里的一个显著片段(不少于 2 个字)
                goal.length >= 4 && goal.split(' ', '　', ',', '，', '。', '/', '(').any { it.length >= 2 && hay.contains(it) } -> 1
                else -> 0
            }
            if (score == 0) null else Triple(line, score, line.confidence ?: 1f)
        }.sortedWith(compareByDescending<Triple<VisibleTextLine, Int, Float>> { it.second }.thenByDescending { it.third })

        val chosen = scored.firstOrNull() ?: return null
        val bounds = chosen.first.bounds
        if (bounds.size < 4) return null
        val left = minOf(bounds[0], bounds[2]).coerceAtLeast(0)
        val right = maxOf(bounds[0], bounds[2])
        val top = minOf(bounds[1], bounds[3]).coerceAtLeast(0)
        val bottom = maxOf(bounds[1], bounds[3])
        val x = ((left + right) / 2).coerceAtLeast(0)
        val y = ((top + bottom) / 2).coerceAtLeast(0)
        val confident = (chosen.first.confidence ?: 1f) >= MIN_CONFIDENCE
        return OcrHit(chosen.first.text.trim(), x, y, source = "ocr", confident = confident)
    }

    /** 识别一帧并定位;识别失败/没字/没匹配都返回 null,不抛异常。 */
    suspend fun locate(bitmap: Bitmap, target: String, text: String?): OcrHit? {
        val lines = runCatching { PhoneOcr.read(bitmap) }.getOrNull() ?: return null
        return best(lines, target, text)
    }
}
