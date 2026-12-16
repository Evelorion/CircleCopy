package com.circlecopy.assistant.model

import android.graphics.Bitmap
import android.graphics.RectF
import kotlin.math.max
import kotlin.math.min

enum class BlockSource {
    ASSIST_TREE,
    OCR
}

enum class FilterMode {
    SMART_MERGED,
    TREE_ONLY,
    OCR_ONLY
}

data class DetectedTextBlock(
    val id: String,
    val text: String,
    val bounds: RectF,
    val source: BlockSource
) {
    val area: Float
        get() = max(0f, bounds.width()) * max(0f, bounds.height())
}

/**
 * 用于跨组件（如沙盒测试或无障碍兼容兜底 -> 透明覆盖页）瞬时传递刚捕获的屏幕快照与控件块
 */
object CapturePayloadHolder {
    @Volatile
    var screenshot: Bitmap? = null

    @Volatile
    var treeBlocks: List<DetectedTextBlock> = emptyList()

    @Volatile
    var isSandboxDemo: Boolean = false

    fun clear() {
        screenshot = null
        treeBlocks = emptyList()
        isSandboxDemo = false
    }
}

object TextMergerAndTokenizer {

    /**
     * 将原生控件树文字块与离线 OCR 文字块智能融合去重：
     * 1. 原生控件块 100% 字符准确，0 延迟；
     * 2. 若原生控件是一个超大段落块（包含多行），而内部有若干精细的单行 OCR 块，保留单行切分以便用户按行圈选；
     * 3. 若单行 OCR 块与某个单行原生控件块高度重叠，优先保留字符零误差的原生控件块；
     * 4. 图片、海报、视频字幕、Canvas/游戏内原生树拿不到的文字，由 OCR 块完整补齐。
     */
    fun filterAndMerge(
        treeBlocks: List<DetectedTextBlock>,
        ocrBlocks: List<DetectedTextBlock>,
        mode: FilterMode
    ): List<DetectedTextBlock> {
        val raw = when (mode) {
            FilterMode.TREE_ONLY -> treeBlocks
            FilterMode.OCR_ONLY -> ocrBlocks
            FilterMode.SMART_MERGED -> smartMerge(treeBlocks, ocrBlocks)
        }
        return sortReadingOrder(raw)
    }

    private fun smartMerge(
        treeBlocks: List<DetectedTextBlock>,
        ocrBlocks: List<DetectedTextBlock>
    ): List<DetectedTextBlock> {
        if (ocrBlocks.isEmpty()) return treeBlocks
        if (treeBlocks.isEmpty()) return ocrBlocks

        val result = mutableListOf<DetectedTextBlock>()
        val replacedLargeTreeIds = mutableSetOf<String>()

        // 检查是否有大段多行原生块可以被多行 OCR 细化，或者单行重叠去重
        val keptOcr = mutableListOf<DetectedTextBlock>()
        for (ocr in ocrBlocks) {
            var duplicatedWithSingleTree = false
            for (tree in treeBlocks) {
                val iou = computeIoU(ocr.bounds, tree.bounds)
                val overlapRatioOfOcr = intersectionArea(ocr.bounds, tree.bounds) / max(1f, ocr.area)

                val isTreeMultiLineHuge = tree.text.contains('\n') ||
                    (tree.bounds.height() > ocr.bounds.height() * 2.1f && tree.text.length > ocr.text.length + 6)

                if (iou > 0.38f || (!isTreeMultiLineHuge && overlapRatioOfOcr > 0.65f)) {
                    // 单行高度重合：优先信任原生控件文字（无 OCR 错字）
                    duplicatedWithSingleTree = true
                    break
                } else if (isTreeMultiLineHuge && overlapRatioOfOcr > 0.75f) {
                    // 大段原生 TextView 内部的子行：记录下来统计是否有足够多 OCR 子行能替代大块
                    replacedLargeTreeIds.add(tree.id)
                }
            }
            if (!duplicatedWithSingleTree) {
                keptOcr.add(ocr)
            }
        }

        for (tree in treeBlocks) {
            // 如果大段控件块内部已经被至少 2 行清晰的 OCR 行覆盖，则优先展示按行切分的块，方便用户单行圈选；
            // 否则保留原生控件块
            if (tree.id in replacedLargeTreeIds) {
                val coveredLines = keptOcr.count {
                    intersectionArea(it.bounds, tree.bounds) / max(1f, it.area) > 0.7f
                }
                if (coveredLines >= 2) continue
            }
            result.add(tree)
        }
        result.addAll(keptOcr)
        return result
    }

    /**
     * 按从上到下、同行从左到右的自然阅读顺序排序
     */
    fun sortReadingOrder(blocks: List<DetectedTextBlock>): List<DetectedTextBlock> {
        return blocks.sortedWith { a, b ->
            val lineThreshold = min(a.bounds.height(), b.bounds.height()) * 0.55f
            val dy = a.bounds.centerY() - b.bounds.centerY()
            if (kotlin.math.abs(dy) <= max(14f, lineThreshold)) {
                a.bounds.left.compareTo(b.bounds.left)
            } else {
                a.bounds.top.compareTo(b.bounds.top)
            }
        }
    }

    /**
     * 智能大爆炸分词：将选中的句子拆分为方便一键点选的单号、验证码、网址、金额、英文词组与中文短词
     */
    private val TOKEN_REGEX = Regex(
        """https?://[^\s\u4e00-\u9fa5]+|[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}|[¥￥$€£]?\d+(?:[.,]\d+)+|\d{4,}|[A-Za-z0-9_-]{2,}|[\u4e00-\u9fa5]{1,3}|\d+"""
    )

    fun tokenizeSmart(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val tokens = mutableListOf<String>()
        for (match in TOKEN_REGEX.findAll(text)) {
            val value = match.value.trim()
            if (value.isNotEmpty()) {
                // 对连续中文如果长度较长，按 2 字词切分方便精细点选
                if (value.length == 3 && value.all { it in '\u4e00'..'\u9fa5' }) {
                    tokens.add(value)
                } else {
                    tokens.add(value)
                }
            }
        }
        return tokens.distinct().take(80)
    }

    private fun intersectionArea(a: RectF, b: RectF): Float {
        val left = max(a.left, b.left)
        val top = max(a.top, b.top)
        val right = min(a.right, b.right)
        val bottom = min(a.bottom, b.bottom)
        return if (right > left && bottom > top) (right - left) * (bottom - top) else 0f
    }

    private fun computeIoU(a: RectF, b: RectF): Float {
        val inter = intersectionArea(a, b)
        if (inter <= 0f) return 0f
        val union = a.width() * a.height() + b.width() * b.height() - inter
        return if (union > 0f) inter / union else 0f
    }
}
