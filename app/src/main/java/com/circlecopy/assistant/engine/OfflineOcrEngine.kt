package com.circlecopy.assistant.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.os.SystemClock
import android.util.Log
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

object OfflineOcrEngine {

    private const val TAG = "OfflineOcrEngine"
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
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to init PP-OCRv5 engine", e)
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

            // 保持手机竖屏横向分辨率 >= 920px（长边上限 2048px），彻底解决 20:9 长屏缩小后小字糊成一团漏检的问题
            val maxDim = max(argbBitmap.width, argbBitmap.height)
            val maxSideLen = maxDim.coerceAtMost(2048)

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
                if (tb.boxScore < 0.34f) continue

                val avgCharScore = if (tb.charScores.isNotEmpty()) {
                    tb.charScores.average().toFloat()
                } else {
                    1f
                }
                if (avgCharScore < 0.35f) continue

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
        } catch (e: Throwable) {
            Log.e(TAG, "PP-OCRv5 recognizeBitmap failed", e)
            OcrBatchOutcome(emptyList(), 0L)
        } finally {
            if (createdTempInput && !argbBitmap.isRecycled) {
                argbBitmap.recycle()
            }
        }
    }

    private fun ensureArgb8888Bitmap(bitmap: Bitmap): Bitmap? {
        if (bitmap.isRecycled) return null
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
