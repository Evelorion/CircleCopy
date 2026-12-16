package com.circlecopy.assistant.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.os.SystemClock
import com.benjaminwan.ocrlibrary.OcrEngine
import com.circlecopy.assistant.model.BlockSource
import com.circlecopy.assistant.model.DetectedTextBlock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.max

data class OcrBatchOutcome(
    val blocks: List<DetectedTextBlock>,
    val elapsedMs: Long
)

/**
 * 基于百度飞桨 PP-OCRv5_mobile + RapidOCR C++ Native (OpenCV + ONNX Runtime) 的纯离线高速引擎：
 * - 内置 18,383 字符大词表（覆盖简繁中文、英文、数字、货币符号、日韩文与常见符号）；
 * - 支持后台静默预热 ONNX 会话，消除首次长按小白条的模型加载延迟；
 * - 自动将 HDR (RGBA_F16) / HARDWARE 屏幕截图安全转换为 ARGB_8888 供 NDK 读取。
 */
object OfflineOcrEngine {

    private val engineMutex = Mutex()
    private val warmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var nativeEngine: OcrEngine? = null

    fun prewarmAsync(context: Context) {
        if (nativeEngine != null) return
        val appCtx = context.applicationContext
        warmScope.launch {
            getOrCreateEngine(appCtx)
        }
    }

    private suspend fun getOrCreateEngine(appContext: Context): OcrEngine? {
        nativeEngine?.let { return it }
        return engineMutex.withLock {
            nativeEngine?.let { return@withLock it }
            try {
                OcrEngine(appContext).also { nativeEngine = it }
            } catch (_: Throwable) {
                null
            }
        }
    }

    suspend fun recognizeBitmap(
        context: Context,
        rawBitmap: Bitmap,
        targetWidth: Int,
        targetHeight: Int
    ): OcrBatchOutcome = withContext(Dispatchers.Default) {
        val t0 = SystemClock.elapsedRealtime()
        val argbBitmap = ensureArgb8888Bitmap(rawBitmap)
            ?: return@withContext OcrBatchOutcome(emptyList(), 0L)
        val createdTempInput = argbBitmap !== rawBitmap

        try {
            val engine = getOrCreateEngine(context.applicationContext)
                ?: return@withContext OcrBatchOutcome(emptyList(), 0L)

            val scaleX = if (argbBitmap.width > 0 && targetWidth > 0) {
                targetWidth.toFloat() / argbBitmap.width.toFloat()
            } else {
                1f
            }
            val scaleY = if (argbBitmap.height > 0 && targetHeight > 0) {
                targetHeight.toFloat() / argbBitmap.height.toFloat()
            } else {
                1f
            }

            // 针对手机长屏截图调优：将检测长边控制在 1280px，兼顾密集小字精度与百毫秒级响应
            val maxDim = max(argbBitmap.width, argbBitmap.height)
            val maxSideLen = maxDim.coerceAtMost(1280)

            val ocrResult = engineMutex.withLock {
                val scratchBox = Bitmap.createBitmap(
                    argbBitmap.width,
                    argbBitmap.height,
                    Bitmap.Config.ARGB_8888
                )
                try {
                    engine.detect(argbBitmap, scratchBox, maxSideLen)
                } finally {
                    if (!scratchBox.isRecycled) {
                        scratchBox.recycle()
                    }
                }
            }

            val detected = mutableListOf<DetectedTextBlock>()
            var idx = 0
            for (tb in ocrResult.textBlocks) {
                val text = tb.text.trim()
                if (text.isEmpty() || tb.boxPoint.isEmpty()) continue
                if (tb.boxScore < 0.42f) continue

                val avgCharScore = if (tb.charScores.isNotEmpty()) {
                    tb.charScores.average().toFloat()
                } else {
                    1f
                }
                if (avgCharScore < 0.45f) continue

                var minX = Int.MAX_VALUE
                var minY = Int.MAX_VALUE
                var maxX = Int.MIN_VALUE
                var maxY = Int.MIN_VALUE
                for (pt in tb.boxPoint) {
                    if (pt.x < minX) minX = pt.x
                    if (pt.y < minY) minY = pt.y
                    if (pt.x > maxX) maxX = pt.x
                    if (pt.y > maxY) maxY = pt.y
                }

                val left = (minX * scaleX).coerceAtLeast(0f)
                val top = (minY * scaleY).coerceAtLeast(0f)
                val right = (maxX * scaleX)
                val bottom = (maxY * scaleY)
                if (right - left < 4f || bottom - top < 4f) continue

                idx++
                detected.add(
                    DetectedTextBlock(
                        id = "ppocr5_$idx",
                        text = text,
                        bounds = RectF(left, top, right, bottom),
                        source = BlockSource.OCR
                    )
                )
            }

            val elapsed = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
            OcrBatchOutcome(detected, elapsed)
        } catch (_: Throwable) {
            OcrBatchOutcome(emptyList(), 0L)
        } finally {
            if (createdTempInput && !argbBitmap.isRecycled) {
                argbBitmap.recycle()
            }
        }
    }

    private fun ensureArgb8888Bitmap(bitmap: Bitmap): Bitmap? {
        return try {
            if (bitmap.config != Bitmap.Config.ARGB_8888) {
                bitmap.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                bitmap
            }
        } catch (_: Throwable) {
            null
        }
    }
}
