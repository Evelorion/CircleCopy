package com.circlecopy.assistant.model

import android.graphics.Bitmap
import android.graphics.RectF
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.hypot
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
        get() = max(0f, bounds.right - bounds.left) * max(0f, bounds.bottom - bounds.top)
}

private fun makeRectF(l: Float, t: Float, r: Float, b: Float): RectF =
    RectF(l, t, r, b).also {
        it.left = l
        it.top = t
        it.right = r
        it.bottom = b
    }

/**
 * 屏幕原位单个字符单元（用于实现像原版 Circle to Search 一样的点词高亮 + 左右水滴手柄逐字拖选）
 */
data class ScreenCharCell(
    val globalIndex: Int,
    val lineId: Int,
    val char: Char,
    val bounds: RectF,
    val wordStartIndex: Int,
    val wordEndIndex: Int,
    val lineStartIndex: Int,
    val lineEndIndex: Int
)

/**
 * 整屏字符流文档：将融合后的所有文本行拆解为原位字符网格与语义词组区间
 */
class ScreenTextDocument(
    val lines: List<DetectedTextBlock>,
    val chars: List<ScreenCharCell>
) {
    val isEmpty: Boolean get() = chars.isEmpty()

    /**
     * 点击屏幕 (x, y) 时定位命中的字符（带适度点击热区容差，优先命中最近字符）
     */
    fun findCharAtTap(x: Float, y: Float, slopPx: Float): ScreenCharCell? {
        if (chars.isEmpty()) return null
        var best: ScreenCharCell? = null
        var bestDist = Float.MAX_VALUE
        for (cell in chars) {
            val r = cell.bounds
            if (x >= r.left - slopPx && x <= r.right + slopPx &&
                y >= r.top - slopPx && y <= r.bottom + slopPx
            ) {
                val dx = when {
                    x < r.left -> r.left - x
                    x > r.right -> x - r.right
                    else -> 0f
                }
                val dy = when {
                    y < r.top -> r.top - y
                    y > r.bottom -> y - r.bottom
                    else -> 0f
                }
                // 优先同行垂直对齐
                val score = dx + dy * 2.2f
                if (score < bestDist) {
                    bestDist = score
                    best = cell
                }
            }
        }
        return best
    }

    /**
     * 拖动水滴游标手柄时：全屏寻找距离手指最近的字符索引，支持跨行顺滑拖选
     */
    fun findNearestCharForHandle(x: Float, y: Float): Int {
        if (chars.isEmpty()) return -1
        var bestIdx = 0
        var bestScore = Float.MAX_VALUE
        for (cell in chars) {
            val cx = (cell.bounds.left + cell.bounds.right) * 0.5f
            val cy = (cell.bounds.top + cell.bounds.bottom) * 0.5f
            val lineH = max(16f, cell.bounds.bottom - cell.bounds.top)
            // 如果垂直方向在同一行高度范围内，水平距离权重主导；跨行时垂直距离放大防止乱跳行
            val dy = abs(y - cy)
            val dx = abs(x - cx)
            val score = if (dy <= lineH * 0.65f) {
                dx + dy * 0.5f
            } else {
                dx + dy * 3.2f + lineH
            }
            if (score < bestScore) {
                bestScore = score
                bestIdx = cell.globalIndex
            }
        }
        return bestIdx
    }

    /**
     * 获取选区 [startIdx .. endIdx] 对应的真实文本（跨行自动插入换行符）
     */
    fun getSelectedText(startIdx: Int, endIdx: Int): String {
        if (chars.isEmpty()) return ""
        val s = min(startIdx, endIdx).coerceIn(0, chars.lastIndex)
        val e = max(startIdx, endIdx).coerceIn(0, chars.lastIndex)
        val sb = StringBuilder(e - s + 4)
        var prevLine = chars[s].lineId
        for (i in s..e) {
            val c = chars[i]
            if (c.lineId != prevLine) {
                sb.append('\n')
                prevLine = c.lineId
            }
            sb.append(c.char)
        }
        return sb.toString().trim()
    }

    /**
     * 将选区 [startIdx .. endIdx] 按行合并成连贯圆润的矩形条列表，用于绘制高亮选区
     */
    fun getMergedSelectionLineRects(startIdx: Int, endIdx: Int): List<RectF> {
        if (chars.isEmpty()) return emptyList()
        val s = min(startIdx, endIdx).coerceIn(0, chars.lastIndex)
        val e = max(startIdx, endIdx).coerceIn(0, chars.lastIndex)
        val rects = mutableListOf<RectF>()
        var currentLine = -1
        var curRect: RectF? = null

        for (i in s..e) {
            val c = chars[i]
            if (c.lineId != currentLine || curRect == null) {
                curRect?.let { rects.add(it) }
                currentLine = c.lineId
                curRect = makeRectF(c.bounds.left, c.bounds.top, c.bounds.right, c.bounds.bottom)
            } else {
                curRect.left = min(curRect.left, c.bounds.left)
                curRect.top = min(curRect.top, c.bounds.top)
                curRect.right = max(curRect.right, c.bounds.right)
                curRect.bottom = max(curRect.bottom, c.bounds.bottom)
            }
        }
        curRect?.let { rects.add(it) }
        return rects
    }

    companion object {
        val EMPTY = ScreenTextDocument(emptyList(), emptyList())

        // 匹配单号、金额、验证码、网址、邮箱、连续英文数字词、或 2~3 字中文词组
        private val WORD_SPAN_REGEX = Regex(
            """https?://[^\s\u4e00-\u9fa5]+|[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}|[¥￥$€£]\s*\d+(?:[.,]\d+)*|\d+(?:[-./:]\d+)+|[A-Za-z0-9_]{2,}|[\u4e00-\u9fa5]{1,4}|\S"""
        )

        fun build(mergedBlocks: List<DetectedTextBlock>): ScreenTextDocument {
            if (mergedBlocks.isEmpty()) return EMPTY

            // 1. 先把包含多行换行符的原生控件块按行高均匀拆成独立单行，防止出现一整个巨型段落框
            val singleLines = mutableListOf<DetectedTextBlock>()
            for (b in mergedBlocks) {
                val rawLines = b.text.lines().map { it.trim() }.filter { it.isNotEmpty() }
                if (rawLines.isEmpty()) continue
                if (rawLines.size == 1) {
                    singleLines.add(b.copy(text = rawLines[0]))
                } else {
                    val lineH = (b.bounds.bottom - b.bounds.top) / rawLines.size.toFloat()
                    for ((idx, lineStr) in rawLines.withIndex()) {
                        val top = b.bounds.top + idx * lineH
                        val bottom = top + lineH
                        singleLines.add(
                            DetectedTextBlock(
                                id = "${b.id}_L$idx",
                                text = lineStr,
                                bounds = makeRectF(b.bounds.left, top, b.bounds.right, bottom),
                                source = b.source
                            )
                        )
                    }
                }
            }

            val orderedLines = TextMergerAndTokenizer.sortReadingOrder(singleLines)
            val allChars = ArrayList<ScreenCharCell>(256)

            for ((lineId, lineBlock) in orderedLines.withIndex()) {
                val text = lineBlock.text
                if (text.isEmpty()) continue

                val lineStartGlobal = allChars.size
                val lineEndGlobal = lineStartGlobal + text.length - 1

                // 计算该行内每个字符所属的词区间 [localWordStart .. localWordEnd]
                val localWordStart = IntArray(text.length) { it }
                val localWordEnd = IntArray(text.length) { it }
                for (m in WORD_SPAN_REGEX.findAll(text)) {
                    val ws = m.range.first
                    val we = m.range.last
                    for (k in ws..we) {
                        localWordStart[k] = ws
                        localWordEnd[k] = we
                    }
                }

                // 按视觉字符宽度比例切分该行的水平像素区间
                val weights = FloatArray(text.length) { i -> charVisualWeight(text[i]) }
                val totalWeight = max(0.1f, weights.sum())
                val totalWidth = max(4f, lineBlock.bounds.right - lineBlock.bounds.left)

                var cursorX = lineBlock.bounds.left
                for (i in text.indices) {
                    val w = totalWidth * (weights[i] / totalWeight)
                    val charRect = makeRectF(
                        cursorX,
                        lineBlock.bounds.top,
                        cursorX + w,
                        lineBlock.bounds.bottom
                    )
                    cursorX += w
                    allChars.add(
                        ScreenCharCell(
                            globalIndex = lineStartGlobal + i,
                            lineId = lineId,
                            char = text[i],
                            bounds = charRect,
                            wordStartIndex = lineStartGlobal + localWordStart[i],
                            wordEndIndex = lineStartGlobal + localWordEnd[i],
                            lineStartIndex = lineStartGlobal,
                            lineEndIndex = lineEndGlobal
                        )
                    )
                }
            }

            return ScreenTextDocument(orderedLines, allChars)
        }

        private fun charVisualWeight(c: Char): Float = when {
            c == ' ' || c == '\t' -> 0.36f
            c in 'i'..'l' || c == '1' || c in ".,:;!'|()[]{}" -> 0.42f
            c in 'a'..'z' || c in '0'..'9' -> 0.56f
            c in 'A'..'Z' -> 0.66f
            c.code > 0x2E80 -> 1.0f // 中日韩汉字与全角标点
            else -> 0.62f
        }
    }
}

/**
 * 带递增会话 ID 的跨组件快照载体：
 * 彻底杜绝上一个 Activity 异步延迟执行 onDestroy() 时误清空新一次长按小白条刚截到的屏幕图片！
 */
object CapturePayloadHolder {
    private val seq = AtomicLong(0L)

    @Volatile
    var currentSessionId: Long = 0L
        private set

    @Volatile
    var screenshot: Bitmap? = null
        private set

    @Volatile
    var treeBlocks: List<DetectedTextBlock> = emptyList()
        private set

    @Volatile
    var isSandboxDemo: Boolean = false
        private set

    fun publish(
        screenshot: Bitmap?,
        treeBlocks: List<DetectedTextBlock>,
        isSandboxDemo: Boolean
    ): Long {
        val id = seq.incrementAndGet()
        this.screenshot = screenshot
        this.treeBlocks = treeBlocks
        this.isSandboxDemo = isSandboxDemo
        this.currentSessionId = id
        return id
    }

    fun clearIfMatches(sessionId: Long) {
        if (sessionId == currentSessionId) {
            screenshot = null
            treeBlocks = emptyList()
            isSandboxDemo = false
        }
    }
}

object TextMergerAndTokenizer {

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

    /**
     * 双引擎融合升级：
     * - PP-OCR 按真实视觉单行框出精确位置，非常适合原位点词与水滴游标定位；
     * - 原生控件树 100% 无错别字，0ms 瞬时响应；
     * - 当 OCR 单行与原生单行重合时保留字符最准确的原生行；当原生块是多行大容器而内部有精细 OCR 单行时，优先采用精细单行坐标；
     * - 图片、WebView、自绘 Canvas、小红书/微信/游戏内无障碍拿不到的文字，全部由 OCR 完整补齐！
     */
    private fun smartMerge(
        treeBlocks: List<DetectedTextBlock>,
        ocrBlocks: List<DetectedTextBlock>
    ): List<DetectedTextBlock> {
        if (ocrBlocks.isEmpty()) return treeBlocks
        if (treeBlocks.isEmpty()) return ocrBlocks

        val result = mutableListOf<DetectedTextBlock>()
        val replacedLargeTreeIds = mutableSetOf<String>()

        val keptOcr = mutableListOf<DetectedTextBlock>()
        for (ocr in ocrBlocks) {
            var duplicatedWithTightTree = false
            for (tree in treeBlocks) {
                val iou = computeIoU(ocr.bounds, tree.bounds)
                val overlapRatioOfOcr = intersectionArea(ocr.bounds, tree.bounds) / max(1f, ocr.area)
                val isTreeMultiLine = tree.text.contains('\n') ||
                    (tree.bounds.height() > ocr.bounds.height() * 1.9f)

                if (!isTreeMultiLine && (iou > 0.42f || overlapRatioOfOcr > 0.72f)) {
                    // 仅当原生块文字长度不少于 OCR 文字（避免部分控件只暴露简短标签而漏了真实内容）时才去重
                    if (tree.text.length >= (ocr.text.length * 0.7f).toInt()) {
                        duplicatedWithTightTree = true
                        break
                    }
                } else if (isTreeMultiLine && overlapRatioOfOcr > 0.7f) {
                    replacedLargeTreeIds.add(tree.id)
                }
            }
            if (!duplicatedWithTightTree) {
                keptOcr.add(ocr)
            }
        }

        for (tree in treeBlocks) {
            if (tree.id in replacedLargeTreeIds) {
                val coveredLines = keptOcr.count {
                    intersectionArea(it.bounds, tree.bounds) / max(1f, it.area) > 0.65f
                }
                if (coveredLines >= 1) continue
            }
            result.add(tree)
        }
        result.addAll(keptOcr)
        return result
    }

    fun sortReadingOrder(blocks: List<DetectedTextBlock>): List<DetectedTextBlock> {
        return blocks.sortedWith { a, b ->
            val lineThreshold = min(a.bounds.height(), b.bounds.height()) * 0.5f
            val dy = a.bounds.centerY() - b.bounds.centerY()
            if (abs(dy) <= max(12f, lineThreshold)) {
                a.bounds.left.compareTo(b.bounds.left)
            } else {
                a.bounds.top.compareTo(b.bounds.top)
            }
        }
    }

    private val TOKEN_REGEX = Regex(
        """https?://[^\s\u4e00-\u9fa5]+|[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}|[¥￥$€£]?\d+(?:[.,]\d+)+|\d{4,}|[A-Za-z0-9_-]{2,}|[\u4e00-\u9fa5]{1,3}|\d+"""
    )

    fun tokenizeSmart(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val tokens = mutableListOf<String>()
        for (match in TOKEN_REGEX.findAll(text)) {
            val value = match.value.trim()
            if (value.isNotEmpty()) {
                tokens.add(value)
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
