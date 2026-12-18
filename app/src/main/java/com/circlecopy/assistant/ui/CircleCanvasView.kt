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
import com.circlecopy.assistant.model.DetectedTextBlock
import com.circlecopy.assistant.model.ScreenTextDocument
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class SelectionSnapshot(
    val text: String,
    val startIndex: Int,
    val endIndex: Int,
    val boundingBox: RectF,
    val isWholeLine: Boolean
)

/**
 * 1:1 还原 Google Circle to Search（即圈即搜）原位选字交互画布：
 * 1. 【轻点文字】：精准只高亮手指点中的那个词/单号/验证码，绝不全部全选；若再次轻点同一选区则扩选至整行；
 * 2. 【左右蓝色水滴游标手柄 (💧 Handles)】：按住左右水滴手柄即可在定格画面原位置逐字丝滑调整选区范围；
 * 3. 【手指划过文字】：从起笔字到落笔字精准划选局部文字（像在网页里直接拖选）；
 * 4. 【画圈包围】：手指画圈包围一片区域时，自动选中圈内文字并同样支持水滴手柄微调。
 */
class CircleCanvasView(context: Context) : View(context) {

    var onSelectionChanged: ((SelectionSnapshot?) -> Unit)? = null
    var onGestureActiveChanged: ((Boolean) -> Unit)? = null
    var onEmptyAreaTapped: (() -> Unit)? = null

    private var screenshotBitmap: Bitmap? = null
    private var document: ScreenTextDocument = ScreenTextDocument.EMPTY

    // 当前选中的字符起止索引（闭区间 [selStart .. selEnd]，-1 表示未选中）
    private var selStart: Int = -1
    private var selEnd: Int = -1

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val handleRadius = 10.5f * density
    private val handleTouchRadius = 30f * density

    // 水滴手柄中心触控坐标缓存
    private val startHandleCenter = PointF(-1000f, -1000f)
    private val endHandleCenter = PointF(-1000f, -1000f)

    private enum class TouchMode {
        NONE,
        DRAG_START_HANDLE,
        DRAG_END_HANDLE,
        SWIPE_TEXT_OR_CIRCLE
    }

    private var touchMode = TouchMode.NONE
    private var downX = 0f
    private var downY = 0f
    private var isDragging = false
    private var swipeAnchorCharIdx: Int = -1
    private var handleDragOffsetX = 0f
    private var handleDragOffsetY = 0f

    private val gesturePath = Path()
    private val gesturePoints = mutableListOf<PointF>()
    private val handlePath = Path()

    private var introGlowProgress = 0f
    private var glowAnimator: ValueAnimator? = null

    private val dimOverlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(46, 8, 14, 26)
        style = Paint.Style.FILL
    }

    // 未选中文字行的极淡微光提示（保持画面干净清爽，不画满屏刺眼方框）
    private val subtleHintFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(18, 255, 255, 255)
        style = Paint.Style.FILL
    }

    private val subtleHintUnderlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(68, 168, 202, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1.1f * density
    }

    // Google 原版选中文字蓝色半透明高亮层
    private val selectedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(108, 66, 133, 244)
        style = Paint.Style.FILL
    }

    private val selectedStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(138, 180, 248)
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
    }

    // Google 原生蓝色水滴游标手柄画笔
    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(66, 133, 244)
        style = Paint.Style.FILL
    }

    private val handleBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
    }

    private val trailOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(88, 138, 180, 248)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 16f * density
    }

    private val trailInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 4f * density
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
        // 如果已有选中的文字，在 OCR 完成后尽量保留对应的选中区域不丢失
        val previousSelectedText = getCurrentSelectionSnapshot()?.text
        val previousCenter = getCurrentSelectionSnapshot()?.boundingBox?.let {
            PointF(it.centerX(), it.centerY())
        }

        document = ScreenTextDocument.build(newBlocks)

        if (document.isEmpty) {
            selStart = -1
            selEnd = -1
        } else if (previousCenter != null && !previousSelectedText.isNullOrEmpty()) {
            // 尝试在新文档相同位置恢复选区
            val hit = document.findCharAtTap(previousCenter.x, previousCenter.y, 18f * density)
            if (hit != null) {
                selStart = hit.wordStartIndex
                selEnd = hit.wordEndIndex
            } else {
                selStart = -1
                selEnd = -1
            }
        } else {
            selStart = -1
            selEnd = -1
        }

        notifySelection()
        invalidate()
    }

    fun startIntroAnimation() {
        glowAnimator?.cancel()
        glowAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 720L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                introGlowProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun expandSelectionToWholeLine() {
        if (document.isEmpty || selStart < 0 || selEnd < 0) return
        val s = min(selStart, selEnd).coerceIn(0, document.chars.lastIndex)
        val e = max(selStart, selEnd).coerceIn(0, document.chars.lastIndex)
        selStart = document.chars[s].lineStartIndex
        selEnd = document.chars[e].lineEndIndex
        tickHaptic()
        notifySelection()
        invalidate()
    }

    fun selectAll() {
        if (document.isEmpty) return
        selStart = 0
        selEnd = document.chars.lastIndex
        tickHaptic()
        notifySelection()
        invalidate()
    }

    fun clearSelection() {
        if (selStart < 0 && selEnd < 0) return
        selStart = -1
        selEnd = -1
        notifySelection()
        invalidate()
    }

    fun hasSelection(): Boolean = !document.isEmpty && selStart >= 0 && selEnd >= 0

    fun getCurrentSelectionSnapshot(): SelectionSnapshot? {
        if (!hasSelection()) return null
        val s = min(selStart, selEnd).coerceIn(0, document.chars.lastIndex)
        val e = max(selStart, selEnd).coerceIn(0, document.chars.lastIndex)
        val text = document.getSelectedText(s, e)
        if (text.isEmpty()) return null

        val rects = document.getMergedSelectionLineRects(s, e)
        if (rects.isEmpty()) return null
        val union = RectF(rects[0])
        for (i in 1 until rects.size) {
            union.union(rects[i])
        }
        val firstChar = document.chars[s]
        val lastChar = document.chars[e]
        val isWholeLine = s == firstChar.lineStartIndex && e == lastChar.lineEndIndex
        return SelectionSnapshot(
            text = text,
            startIndex = s,
            endIndex = e,
            boundingBox = union,
            isWholeLine = isWholeLine
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            borderGlowPaint.shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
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

        // 1. 绘制清晰定格屏幕快照
        val bmp = screenshotBitmap
        if (bmp != null && !bmp.isRecycled) {
            dstRect.set(0f, 0f, width.toFloat(), height.toFloat())
            canvas.drawBitmap(bmp, null, dstRect, null)
        }

        // 2. 极轻柔遮罩让选中的蓝色高亮脱颖而出
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dimOverlayPaint)

        // 3. 对识别到的可点文本行仅绘制极淡微光底纹（清爽不杂乱，和 Google Circle to Search 一致）
        val hintCorner = 4f * density
        for (line in document.lines) {
            canvas.drawRoundRect(line.bounds, hintCorner, hintCorner, subtleHintFillPaint)
            canvas.drawLine(
                line.bounds.left + 2f * density,
                line.bounds.bottom,
                line.bounds.right - 2f * density,
                line.bounds.bottom,
                subtleHintUnderlinePaint
            )
        }

        // 4. 绘制当前原位高亮选区 + 左右蓝色水滴拖动手柄
        if (hasSelection()) {
            val s = min(selStart, selEnd).coerceIn(0, document.chars.lastIndex)
            val e = max(selStart, selEnd).coerceIn(0, document.chars.lastIndex)
            val lineRects = document.getMergedSelectionLineRects(s, e)
            val padX = 2f * density
            val padY = 2.5f * density
            val corner = 6f * density

            for (r in lineRects) {
                paddedRect.set(r.left - padX, r.top - padY, r.right + padX, r.bottom + padY)
                canvas.drawRoundRect(paddedRect, corner, corner, selectedFillPaint)
                canvas.drawRoundRect(paddedRect, corner, corner, selectedStrokePaint)
            }

            // 计算并绘制左水滴手柄（位于首字符左下角）和右水滴手柄（位于末字符右下角）
            val startBounds = document.chars[s].bounds
            val endBounds = document.chars[e].bounds
            drawSelectionTeardropHandle(
                canvas = canvas,
                anchorX = startBounds.left,
                anchorY = startBounds.bottom + padY,
                isLeftHandle = true,
                outCenter = startHandleCenter
            )
            drawSelectionTeardropHandle(
                canvas = canvas,
                anchorX = endBounds.right,
                anchorY = endBounds.bottom + padY,
                isLeftHandle = false,
                outCenter = endHandleCenter
            )
        } else {
            startHandleCenter.set(-1000f, -1000f)
            endHandleCenter.set(-1000f, -1000f)
        }

        // 5. 绘制画圈/划选手指流光轨迹（仅当在空白处画圈时展示明显轨迹）
        if (!gesturePath.isEmpty && touchMode == TouchMode.SWIPE_TEXT_OR_CIRCLE && swipeAnchorCharIdx < 0) {
            canvas.drawPath(gesturePath, trailOuterPaint)
            canvas.drawPath(gesturePath, trailInnerPaint)
        }

        // 6. 入场极光呼吸光圈
        if (introGlowProgress in 0.001f..0.999f) {
            val alpha = ((1f - introGlowProgress) * 235f).toInt().coerceIn(0, 255)
            borderGlowPaint.alpha = alpha
            val inset = 4f * density
            paddedRect.set(inset, inset, width - inset, height - inset)
            canvas.drawRoundRect(paddedRect, 24f * density, 24f * density, borderGlowPaint)
        }
    }

    /**
     * 绘制原生 Android / Google Circle to Search 风格的水滴形选字拖动手柄
     */
    private fun drawSelectionTeardropHandle(
        canvas: Canvas,
        anchorX: Float,
        anchorY: Float,
        isLeftHandle: Boolean,
        outCenter: PointF
    ) {
        val r = handleRadius
        val cx = if (isLeftHandle) anchorX - r else anchorX + r
        val cy = anchorY + r
        outCenter.set(cx, cy)

        handlePath.reset()
        // 水滴由一个圆 + 朝向锚点一角的小方块融合而成
        handlePath.addCircle(cx, cy, r, Path.Direction.CW)
        if (isLeftHandle) {
            // 右上角尖端指向 anchorX, anchorY
            handlePath.addRect(cx, anchorY, anchorX, cy, Path.Direction.CW)
        } else {
            // 左上角尖端指向 anchorX, anchorY
            handlePath.addRect(anchorX, anchorY, cx, cy, Path.Direction.CW)
        }
        canvas.drawPath(handlePath, handleFillPaint)
        canvas.drawCircle(cx, cy, r, handleBorderPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = x
                downY = y
                isDragging = false

                // 1. 优先检查手指是否按在左/右水滴游标手柄上
                if (hasSelection()) {
                    val distStart = hypot(x - startHandleCenter.x, y - startHandleCenter.y)
                    val distEnd = hypot(x - endHandleCenter.x, y - endHandleCenter.y)
                    if (distStart <= handleTouchRadius || distEnd <= handleTouchRadius) {
                        // 确保 selStart <= selEnd 后再绑定手柄
                        val normStart = min(selStart, selEnd)
                        val normEnd = max(selStart, selEnd)
                        selStart = normStart
                        selEnd = normEnd

                        if (distStart <= distEnd) {
                            touchMode = TouchMode.DRAG_START_HANDLE
                            val sb = document.chars[selStart].bounds
                            handleDragOffsetX = sb.centerX() - x
                            handleDragOffsetY = sb.centerY() - y
                        } else {
                            touchMode = TouchMode.DRAG_END_HANDLE
                            val eb = document.chars[selEnd].bounds
                            handleDragOffsetX = eb.centerX() - x
                            handleDragOffsetY = eb.centerY() - y
                        }
                        onGestureActiveChanged?.invoke(true)
                        tickHaptic()
                        return true
                    }
                }

                // 2. 普通按下：记录起笔点是否直接落在某个字上（若是则支持网页式直接划字选词；若在空白处则支持画圈选词）
                touchMode = TouchMode.SWIPE_TEXT_OR_CIRCLE
                val hitChar = document.findCharAtTap(x, y, 10f * density)
                swipeAnchorCharIdx = hitChar?.globalIndex ?: -1

                gesturePoints.clear()
                gesturePoints.add(PointF(x, y))
                gesturePath.reset()
                gesturePath.moveTo(x, y)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                when (touchMode) {
                    TouchMode.DRAG_START_HANDLE -> {
                        val targetX = x + handleDragOffsetX
                        val targetY = y + handleDragOffsetY
                        val nearest = document.findNearestCharForHandle(targetX, targetY)
                        if (nearest >= 0 && nearest != selStart) {
                            selStart = nearest
                            tickHaptic()
                            invalidate()
                        }
                        return true
                    }

                    TouchMode.DRAG_END_HANDLE -> {
                        val targetX = x + handleDragOffsetX
                        val targetY = y + handleDragOffsetY
                        val nearest = document.findNearestCharForHandle(targetX, targetY)
                        if (nearest >= 0 && nearest != selEnd) {
                            selEnd = nearest
                            tickHaptic()
                            invalidate()
                        }
                        return true
                    }

                    TouchMode.SWIPE_TEXT_OR_CIRCLE -> {
                        val dist = hypot(x - downX, y - downY)
                        if (!isDragging && dist > touchSlop) {
                            isDragging = true
                            onGestureActiveChanged?.invoke(true)
                        }
                        if (isDragging) {
                            val last = gesturePoints.lastOrNull()
                            if (last != null) {
                                gesturePath.quadTo(last.x, last.y, (last.x + x) * 0.5f, (last.y + y) * 0.5f)
                            } else {
                                gesturePath.lineTo(x, y)
                            }
                            gesturePoints.add(PointF(x, y))

                            if (swipeAnchorCharIdx >= 0) {
                                // 起笔就在文字上：像原生文本选择一样实时逐字划选 [anchor .. current]
                                val curIdx = document.findNearestCharForHandle(x, y)
                                if (curIdx >= 0 && (selStart != swipeAnchorCharIdx || selEnd != curIdx)) {
                                    selStart = swipeAnchorCharIdx
                                    selEnd = curIdx
                                    tickHaptic()
                                }
                            }
                            invalidate()
                        }
                        return true
                    }

                    TouchMode.NONE -> return false
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                when (touchMode) {
                    TouchMode.DRAG_START_HANDLE, TouchMode.DRAG_END_HANDLE -> {
                        if (hasSelection() && selStart > selEnd) {
                            val tmp = selStart
                            selStart = selEnd
                            selEnd = tmp
                        }
                        onGestureActiveChanged?.invoke(false)
                        notifySelection()
                    }

                    TouchMode.SWIPE_TEXT_OR_CIRCLE -> {
                        if (!isDragging) {
                            handleSingleTap(x, y)
                        } else {
                            if (swipeAnchorCharIdx < 0) {
                                // 空白处起笔拖拽：解析画圈或涂抹命中的字符区间
                                commitCircleGesture()
                            } else if (hasSelection() && selStart > selEnd) {
                                val tmp = selStart
                                selStart = selEnd
                                selEnd = tmp
                            }
                            onGestureActiveChanged?.invoke(false)
                            notifySelection()
                        }
                    }

                    TouchMode.NONE -> Unit
                }

                touchMode = TouchMode.NONE
                isDragging = false
                swipeAnchorCharIdx = -1
                gesturePath.reset()
                gesturePoints.clear()
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    /**
     * 核心轻点逻辑（与 Google Circle to Search 完全一致）：
     * - 点在某个文字上 -> 仅精准高亮该位置的那个词组/单号/数字（绝不整屏全选！）；
     * - 若点在已经选中的词上 -> 自动扩选至当前整行；
     * - 点在无字空白处 -> 若当前有选区则取消选区；若当前无选区则直接退出定格界面。
     */
    private fun handleSingleTap(x: Float, y: Float) {
        val tappedCell = document.findCharAtTap(x, y, 14f * density)
        if (tappedCell != null) {
            val curS = min(selStart, selEnd)
            val curE = max(selStart, selEnd)
            if (hasSelection() && tappedCell.globalIndex in curS..curE) {
                // 二次点击已选中的词：丝滑扩选到该整行
                if (curS == tappedCell.lineStartIndex && curE == tappedCell.lineEndIndex) {
                    clearSelection()
                } else {
                    selStart = tappedCell.lineStartIndex
                    selEnd = tappedCell.lineEndIndex
                    tickHaptic()
                    notifySelection()
                }
            } else {
                // 首次点击文字：精准只选中该词！
                selStart = tappedCell.wordStartIndex
                selEnd = tappedCell.wordEndIndex
                tickHaptic()
                notifySelection()
            }
        } else {
            if (hasSelection()) {
                clearSelection()
            } else {
                onEmptyAreaTapped?.invoke()
            }
        }
    }

    /**
     * 当用户在空白处起笔画圈或划过文字时，提取圈内/轨迹擦过的字符范围
     */
    private fun commitCircleGesture() {
        if (document.isEmpty || gesturePoints.size < 3) return
        val bounds = RectF()
        gesturePath.computeBounds(bounds, true)
        val pm = PathMeasure(gesturePath, false)
        val pathLen = pm.length
        val start = gesturePoints.first()
        val end = gesturePoints.last()
        val endToStartDist = hypot(end.x - start.x, end.y - start.y)
        val diag = hypot(bounds.width(), bounds.height())

        val isClosedLoop = bounds.width() > 30f * density &&
            bounds.height() > 20f * density &&
            pathLen > diag * 1.35f &&
            endToStartDist < max(diag * 0.65f, 76f * density)

        var firstHit = Int.MAX_VALUE
        var lastHit = Int.MIN_VALUE

        if (isClosedLoop) {
            val closedPath = Path(gesturePath).apply { close() }
            val clipRegion = Region(
                bounds.left.toInt(),
                bounds.top.toInt(),
                bounds.right.toInt() + 1,
                bounds.bottom.toInt() + 1
            )
            val loopRegion = Region()
            val valid = loopRegion.setPath(closedPath, clipRegion)
            for (c in document.chars) {
                val cx = c.bounds.centerX().toInt()
                val cy = c.bounds.centerY().toInt()
                val inside = if (valid) {
                    loopRegion.contains(cx, cy)
                } else {
                    bounds.contains(c.bounds.centerX(), c.bounds.centerY())
                }
                if (inside) {
                    if (c.globalIndex < firstHit) firstHit = c.globalIndex
                    if (c.globalIndex > lastHit) lastHit = c.globalIndex
                }
            }
        } else {
            // 涂抹轨迹命中检测
            val r = 12f * density
            for (pt in gesturePoints) {
                val hit = document.findCharAtTap(pt.x, pt.y, r)
                if (hit != null) {
                    if (hit.globalIndex < firstHit) firstHit = hit.globalIndex
                    if (hit.globalIndex > lastHit) lastHit = hit.globalIndex
                }
            }
        }

        if (firstHit <= lastHit && firstHit != Int.MAX_VALUE) {
            selStart = firstHit
            selEnd = lastHit
            tickHaptic()
        }
    }

    private fun notifySelection() {
        onSelectionChanged?.invoke(getCurrentSelectionSnapshot())
    }

    private fun tickHaptic() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            performHapticFeedback(HapticFeedbackConstants.SEGMENT_FREQUENT_TICK)
        } else {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }
}
