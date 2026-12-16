package com.circlecopy.assistant.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Region
import android.graphics.Shader
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import com.circlecopy.assistant.model.BlockSource
import com.circlecopy.assistant.model.DetectedTextBlock
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * 仿 Google Circle to Search 核心画布：
 * - 渲染定格屏幕快照与极光扫描入场光效
 * - 绘制识别出的屏幕文字块高亮框
 * - 同时支持 3 种直觉手势：
 *   1) 画圈圈选（闭合/半闭合圆圈包围文字）
 *   2) 荧光笔涂抹划选（手指划过一行或多行文字）
 *   3) 轻点单选/追加反选
 */
class CircleCanvasView(context: Context) : View(context) {

    var onSelectionChanged: ((List<DetectedTextBlock>) -> Unit)? = null
    var onEmptyAreaTapped: (() -> Unit)? = null

    private var screenshotBitmap: Bitmap? = null
    private var blocks: List<DetectedTextBlock> = emptyList()
    private val selectedIds = linkedSetOf<String>()

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    // 手势轨迹
    private val gesturePath = Path()
    private val gesturePoints = mutableListOf<PointF>()
    private var downX = 0f
    private var downY = 0f
    private var isDragging = false
    private val dragTemporaryHitIds = linkedSetOf<String>()

    // 入场极光动画进度 (0f -> 1f)
    private var introGlowProgress = 0f
    private var glowAnimator: ValueAnimator? = null

    private val dimOverlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(72, 8, 14, 28)
        style = Paint.Style.FILL
    }

    private val unselectedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(26, 255, 255, 255)
        style = Paint.Style.FILL
    }

    private val unselectedStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(95, 175, 208, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }

    private val ocrHintStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(105, 130, 235, 195)
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }

    private val selectedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(92, 66, 133, 244)
        style = Paint.Style.FILL
    }

    private val selectedStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(138, 180, 248)
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
    }

    private val trailOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(95, 138, 180, 248)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 18f * density
    }

    private val trailInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 4.5f * density
    }

    private val borderGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 8f * density
    }

    private val dstRect = RectF()
    private val paddedRect = RectF()

    fun setScreenshot(bitmap: Bitmap?) {
        screenshotBitmap = bitmap
        invalidate()
    }

    fun setBlocks(newBlocks: List<DetectedTextBlock>) {
        val validIds = newBlocks.mapTo(hashSetOf()) { it.id }
        selectedIds.retainAll(validIds)
        blocks = newBlocks
        notifySelection()
        invalidate()
    }

    fun startIntroAnimation() {
        glowAnimator?.cancel()
        glowAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 780L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                introGlowProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun selectAll() {
        if (blocks.isEmpty()) return
        selectedIds.clear()
        blocks.forEach { selectedIds.add(it.id) }
        tickHaptic()
        notifySelection()
        invalidate()
    }

    fun clearSelection() {
        if (selectedIds.isEmpty()) return
        selectedIds.clear()
        notifySelection()
        invalidate()
    }

    fun getSelectedBlocks(): List<DetectedTextBlock> {
        if (selectedIds.isEmpty()) return emptyList()
        return blocks.filter { it.id in selectedIds || it.id in dragTemporaryHitIds }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            borderGlowPaint.shader = LinearGradient(
                0f,
                0f,
                w.toFloat(),
                h.toFloat(),
                intArrayOf(
                    Color.rgb(66, 133, 244),
                    Color.rgb(161, 66, 244),
                    Color.rgb(52, 168, 83),
                    Color.rgb(251, 188, 5)
                ),
                null,
                Shader.TileMode.CLAMP
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        // 1. 绘制屏幕定格快照
        val bmp = screenshotBitmap
        if (bmp != null && !bmp.isRecycled) {
            dstRect.set(0f, 0f, width.toFloat(), height.toFloat())
            canvas.drawBitmap(bmp, null, dstRect, null)
        }

        // 2. 微暗蒙层突出高亮文字块
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dimOverlayPaint)

        // 3. 绘制所有检测到的文字块矩形
        val pad = 3f * density
        val corner = 6f * density
        for (block in blocks) {
            val isSelected = block.id in selectedIds || block.id in dragTemporaryHitIds
            paddedRect.set(
                block.bounds.left - pad,
                block.bounds.top - pad,
                block.bounds.right + pad,
                block.bounds.bottom + pad
            )
            if (isSelected) {
                canvas.drawRoundRect(paddedRect, corner, corner, selectedFillPaint)
                canvas.drawRoundRect(paddedRect, corner, corner, selectedStrokePaint)
            } else {
                canvas.drawRoundRect(paddedRect, corner, corner, unselectedFillPaint)
                val stroke = if (block.source == BlockSource.OCR) ocrHintStrokePaint else unselectedStrokePaint
                canvas.drawRoundRect(paddedRect, corner, corner, stroke)
            }
        }

        // 4. 绘制手指正在画圈/涂抹的荧光轨迹
        if (!gesturePath.isEmpty) {
            canvas.drawPath(gesturePath, trailOuterPaint)
            canvas.drawPath(gesturePath, trailInnerPaint)
        }

        // 5. 入场四周极光光晕呼吸渐变
        if (introGlowProgress in 0.001f..0.999f) {
            val alpha = ((1f - introGlowProgress) * 235f).toInt().coerceIn(0, 255)
            borderGlowPaint.alpha = alpha
            val inset = 4f * density
            paddedRect.set(inset, inset, width - inset, height - inset)
            canvas.drawRoundRect(paddedRect, 24f * density, 24f * density, borderGlowPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = x
                downY = y
                isDragging = false
                dragTemporaryHitIds.clear()
                gesturePoints.clear()
                gesturePoints.add(PointF(x, y))
                gesturePath.reset()
                gesturePath.moveTo(x, y)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dist = hypot(x - downX, y - downY)
                if (!isDragging && dist > touchSlop) {
                    isDragging = true
                }
                if (isDragging) {
                    val last = gesturePoints.lastOrNull()
                    if (last != null) {
                        val midX = (last.x + x) * 0.5f
                        val midY = (last.y + y) * 0.5f
                        gesturePath.quadTo(last.x, last.y, midX, midY)
                    } else {
                        gesturePath.lineTo(x, y)
                    }
                    gesturePoints.add(PointF(x, y))

                    // 实时涂抹命中检测（像荧光笔划过文字）
                    val brushRadius = 14f * density
                    var newlyHit = false
                    for (block in blocks) {
                        if (block.id !in dragTemporaryHitIds && block.id !in selectedIds) {
                            if (circleIntersectsRect(x, y, brushRadius, block.bounds)) {
                                dragTemporaryHitIds.add(block.id)
                                newlyHit = true
                            }
                        }
                    }
                    if (newlyHit) {
                        tickHaptic()
                        notifySelection()
                    }
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!isDragging) {
                    // 轻点单选/反选：若命中某个文字块则切换选中；若存在重叠，优先选面积更精细的块
                    val tapped = blocks
                        .filter { pointInPaddedRect(x, y, it.bounds, 6f * density) }
                        .minByOrNull { it.area }

                    if (tapped != null) {
                        if (tapped.id in selectedIds) {
                            selectedIds.remove(tapped.id)
                        } else {
                            selectedIds.add(tapped.id)
                        }
                        tickHaptic()
                        notifySelection()
                    } else {
                        if (selectedIds.isNotEmpty()) {
                            clearSelection()
                        } else {
                            onEmptyAreaTapped?.invoke()
                        }
                    }
                } else {
                    // 结束拖拽：判断是否为“画圈圈选 (Circle Gesture)”
                    commitCircleOrBrushSelection()
                }

                gesturePath.reset()
                gesturePoints.clear()
                dragTemporaryHitIds.clear()
                isDragging = false
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    /**
     * 智能区分「画圈包围」与「直线涂抹」：
     * - 如果轨迹总长度足够且包围盒有一定宽高，同时首尾距离较近（画了个圆圈/方框），
     *   则将该闭合圈内部包含的所有文字块一并选中！
     * - 同时保留轨迹沿途直接擦过的文字块。
     */
    private fun commitCircleOrBrushSelection() {
        var addedAny = false
        for (id in dragTemporaryHitIds) {
            if (selectedIds.add(id)) addedAny = true
        }

        if (gesturePoints.size >= 8) {
            val bounds = RectF()
            gesturePath.computeBounds(bounds, true)
            val pm = PathMeasure(gesturePath, false)
            val pathLen = pm.length
            val start = gesturePoints.first()
            val end = gesturePoints.last()
            val endToStartDist = hypot(end.x - start.x, end.y - start.y)
            val diag = hypot(bounds.width(), bounds.height())

            val isClosedLoop = bounds.width() > 36f * density &&
                bounds.height() > 24f * density &&
                pathLen > diag * 1.45f &&
                endToStartDist < max(diag * 0.62f, 72f * density)

            if (isClosedLoop) {
                val closedPath = Path(gesturePath).apply { close() }
                val clipRegion = Region(
                    bounds.left.toInt(),
                    bounds.top.toInt(),
                    bounds.right.toInt() + 1,
                    bounds.bottom.toInt() + 1
                )
                val loopRegion = Region()
                val pathValid = loopRegion.setPath(closedPath, clipRegion)

                for (block in blocks) {
                    val cx = block.bounds.centerX().toInt()
                    val cy = block.bounds.centerY().toInt()
                    val insideLoop = if (pathValid) {
                        loopRegion.contains(cx, cy) || overlapRatio(bounds, block.bounds) > 0.68f
                    } else {
                        bounds.contains(block.bounds.centerX(), block.bounds.centerY())
                    }
                    if (insideLoop) {
                        if (selectedIds.add(block.id)) addedAny = true
                    }
                }
            }
        }

        if (addedAny) {
            tickHaptic()
        }
        notifySelection()
    }

    private fun notifySelection() {
        onSelectionChanged?.invoke(getSelectedBlocks())
    }

    private fun pointInPaddedRect(x: Float, y: Float, rect: RectF, pad: Float): Boolean {
        return x >= rect.left - pad && x <= rect.right + pad &&
            y >= rect.top - pad && y <= rect.bottom + pad
    }

    private fun circleIntersectsRect(cx: Float, cy: Float, radius: Float, rect: RectF): Boolean {
        val closestX = cx.coerceIn(rect.left, rect.right)
        val closestY = cy.coerceIn(rect.top, rect.bottom)
        val dx = cx - closestX
        val dy = cy - closestY
        return (dx * dx + dy * dy) <= radius * radius
    }

    private fun overlapRatio(loopBounds: RectF, blockRect: RectF): Float {
        val left = max(loopBounds.left, blockRect.left)
        val top = max(loopBounds.top, blockRect.top)
        val right = min(loopBounds.right, blockRect.right)
        val bottom = min(loopBounds.bottom, blockRect.bottom)
        if (right <= left || bottom <= top) return 0f
        val inter = (right - left) * (bottom - top)
        return inter / max(1f, blockRect.width() * blockRect.height())
    }

    private fun tickHaptic() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            performHapticFeedback(HapticFeedbackConstants.SEGMENT_FREQUENT_TICK)
        } else {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }
}
