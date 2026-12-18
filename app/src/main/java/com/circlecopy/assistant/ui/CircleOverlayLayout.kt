package com.circlecopy.assistant.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.circlecopy.assistant.engine.OfflineOcrEngine
import com.circlecopy.assistant.model.DetectedTextBlock
import com.circlecopy.assistant.model.FilterMode
import com.circlecopy.assistant.model.TextMergerAndTokenizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * 1:1 仿 Google Circle to Search（即圈即搜）悬浮交互容器：
 * - 点击屏幕上任意文字 -> 原位高亮该词 + 左右水滴拖动手柄 + **紧贴文字正上方直接弹出 `[ 📋 复制 | 整行 | 分词 ]` 悬浮小气泡**；
 * - 点击气泡上的 `📋 复制` 立即复制当前选中词并退出，完全不再需要去底部抽屉点全部复制！
 */
class CircleOverlayLayout(
    context: Context,
    private val onDismissRequest: () -> Unit
) : FrameLayout(context) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * density + 0.5f).toInt()

    private var scope: CoroutineScope? = null
    private var ocrJob: Job? = null

    private var rawTreeBlocks: List<DetectedTextBlock> = emptyList()
    private var rawOcrBlocks: List<DetectedTextBlock> = emptyList()
    private var filterMode: FilterMode = FilterMode.SMART_MERGED
    private var isOcrRunning = false
    private var missingScreenshotHint = false
    private var lastOcrElapsedMs: Long = 0L

    private var topSafeInset: Int = dp(32)
    private var bottomSafeInset: Int = dp(20)
    private var currentSnapshot: SelectionSnapshot? = null
    private var isGestureDragging = false

    val canvasView = CircleCanvasView(context)

    // 顶部极简胶囊状态栏
    private val topBar = LinearLayout(context)
    private val statusText = TextView(context)
    private val modeBadge = TextView(context)
    private val closeBtn = TextView(context)

    // 底部轻提示胶囊（未选中文字时展示）
    private val guidePill = TextView(context)

    // Google 原版风格：紧贴选中文字上方的悬浮操作气泡！
    private val floatingToolbar = LinearLayout(context)
    private val copyPrimaryBtn = TextView(context)
    private val expandLineBtn = TextView(context)
    private val copyStayBtn = TextView(context)
    private val splitWordsBtn = TextView(context)

    // 按需点击「分词」时才展开的精巧分词卡片（默认隐藏，绝不干扰画面）
    private val tokenPopupCard = LinearLayout(context)
    private val tokenWrapGroup = FlowChipGroup(context, dp(6), dp(6))

    init {
        setBackgroundColor(Color.TRANSPARENT)
        buildUi()
        bindInteractions()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (scope == null) {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        }
        requestApplyInsets()
    }

    override fun onDetachedFromWindow() {
        ocrJob?.cancel()
        scope?.cancel()
        scope = null
        super.onDetachedFromWindow()
    }

    @Suppress("DEPRECATION")
    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        topSafeInset = insets.systemWindowInsetTop.coerceAtLeast(dp(28))
        bottomSafeInset = insets.systemWindowInsetBottom.coerceAtLeast(dp(16))

        (topBar.layoutParams as? LayoutParams)?.let { lp ->
            lp.topMargin = topSafeInset + dp(8)
            topBar.layoutParams = lp
        }
        (guidePill.layoutParams as? LayoutParams)?.let { lp ->
            lp.bottomMargin = bottomSafeInset + dp(20)
            guidePill.layoutParams = lp
        }
        (tokenPopupCard.layoutParams as? LayoutParams)?.let { lp ->
            lp.bottomMargin = bottomSafeInset + dp(16)
            tokenPopupCard.layoutParams = lp
        }
        return super.onApplyWindowInsets(insets)
    }

    fun resetForNewSession() {
        ocrJob?.cancel()
        rawTreeBlocks = emptyList()
        rawOcrBlocks = emptyList()
        lastOcrElapsedMs = 0L
        isOcrRunning = false
        missingScreenshotHint = false
        currentSnapshot = null
        floatingToolbar.visibility = View.GONE
        tokenPopupCard.visibility = View.GONE
        guidePill.visibility = View.VISIBLE
        canvasView.setScreenshot(null)
        canvasView.setBlocks(emptyList())
        updateStatusHeader()
    }

    fun playIntroEffect() {
        canvasView.startIntroAnimation()
    }

    fun bindCaptureData(
        screenshot: Bitmap?,
        initialTreeBlocks: List<DetectedTextBlock>
    ) {
        ocrJob?.cancel()
        missingScreenshotHint = (screenshot == null && initialTreeBlocks.isEmpty())
        currentSnapshot = null
        floatingToolbar.visibility = View.GONE
        tokenPopupCard.visibility = View.GONE
        guidePill.visibility = View.VISIBLE

        canvasView.setScreenshot(screenshot)
        canvasView.startIntroAnimation()
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)

        rawTreeBlocks = initialTreeBlocks
        rawOcrBlocks = emptyList()
        lastOcrElapsedMs = 0L
        refreshMergedBlocks()

        if (screenshot != null) {
            runOfflineOcrAsync(screenshot)
        } else {
            isOcrRunning = false
            updateStatusHeader()
        }
    }

    fun updateAssistTreeBlocks(blocks: List<DetectedTextBlock>) {
        rawTreeBlocks = blocks
        refreshMergedBlocks()
    }

    fun updateScreenshotAndRunOcr(bitmap: Bitmap?) {
        canvasView.setScreenshot(bitmap)
        if (bitmap != null) {
            missingScreenshotHint = false
            runOfflineOcrAsync(bitmap)
        } else {
            isOcrRunning = false
            updateStatusHeader()
        }
    }

    fun notifyMissingScreenshotPermission() {
        isOcrRunning = false
        missingScreenshotHint = true
        updateStatusHeader()
    }

    private suspend fun awaitCanvasSize(): Pair<Int, Int> {
        if (canvasView.width > 0 && canvasView.height > 0) {
            return canvasView.width to canvasView.height
        }
        return suspendCancellableCoroutine { cont ->
            val task = Runnable {
                if (cont.isActive) {
                    val w = canvasView.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
                    val h = canvasView.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
                    cont.resume(w to h)
                }
            }
            canvasView.post(task)
            cont.invokeOnCancellation { canvasView.removeCallbacks(task) }
        }
    }

    private fun runOfflineOcrAsync(bitmap: Bitmap) {
        if (scope == null) {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        }
        isOcrRunning = true
        missingScreenshotHint = false
        updateStatusHeader()
        ocrJob?.cancel()
        ocrJob = scope?.launch {
            val (targetW, targetH) = awaitCanvasSize()
            val outcome = OfflineOcrEngine.recognizeBitmap(context, bitmap, targetW, targetH)
            rawOcrBlocks = outcome.blocks
            lastOcrElapsedMs = outcome.elapsedMs
            isOcrRunning = false
            refreshMergedBlocks()
        }
    }

    private fun refreshMergedBlocks() {
        val merged = TextMergerAndTokenizer.filterAndMerge(
            treeBlocks = rawTreeBlocks,
            ocrBlocks = rawOcrBlocks,
            mode = filterMode
        )
        canvasView.setBlocks(merged)
        updateStatusHeader()
    }

    private fun updateStatusHeader() {
        val total = TextMergerAndTokenizer.filterAndMerge(rawTreeBlocks, rawOcrBlocks, filterMode).size
        val costTag = if (lastOcrElapsedMs > 0L) " · PP-OCRv5 ${lastOcrElapsedMs}ms" else ""
        statusText.text = when {
            isOcrRunning && total > 0 -> "⚡ 已就绪 $total 行 · 正在精识图片文字…"
            isOcrRunning -> "⏳ 正在识别屏幕文字…"
            total == 0 && missingScreenshotHint -> "⚠️ 未拿到屏幕截图：请开启无障碍或打开默认助理“使用屏幕截图”"
            total == 0 -> "当前画面未检测到文字"
            else -> "✨ 点击文字即可复制 ($total 行$costTag)"
        }
        modeBadge.text = when (filterMode) {
            FilterMode.SMART_MERGED -> "智能双引擎"
            FilterMode.TREE_ONLY -> "仅控件(${rawTreeBlocks.size})"
            FilterMode.OCR_ONLY -> "仅OCR(${rawOcrBlocks.size})"
        }
    }

    private fun buildUi() {
        // 1. 全屏原位选字画布
        addView(
            canvasView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )

        // 2. 顶部迷你悬浮状态胶囊
        topBar.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillDrawable(Color.argb(220, 20, 25, 36), dp(24), Color.argb(65, 255, 255, 255))
            setPadding(dp(14), dp(7), dp(9), dp(7))
            elevation = dp(6).toFloat()
        }

        statusText.apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        topBar.addView(statusText)

        modeBadge.apply {
            setTextColor(Color.rgb(138, 180, 248))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.2f)
            typeface = Typeface.DEFAULT_BOLD
            background = pillDrawable(Color.argb(42, 138, 180, 248), dp(14))
            setPadding(dp(9), dp(4), dp(9), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
        }
        topBar.addView(modeBadge)

        closeBtn.apply {
            text = "✕"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            background = pillDrawable(Color.argb(48, 255, 255, 255), dp(15))
            layoutParams = LinearLayout.LayoutParams(dp(27), dp(27)).apply { marginStart = dp(6) }
        }
        topBar.addView(closeBtn)

        addView(
            topBar,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.TOP
                marginStart = dp(12)
                marginEnd = dp(12)
                topMargin = dp(36)
            }
        )

        // 3. 底部未选中时的轻提示条
        guidePill.apply {
            text = "直接点击文字、拖水滴游标或划选即可复制"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            background = pillDrawable(Color.argb(216, 22, 28, 42), dp(24), Color.argb(75, 138, 180, 248))
            setPadding(dp(18), dp(10), dp(18), dp(10))
            elevation = dp(6).toFloat()
        }
        addView(
            guidePill,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(32)
            }
        )

        // 4. Google Circle to Search 核心悬浮操作气泡（紧贴选中文字正上方弹出！）
        floatingToolbar.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            elevation = dp(14).toFloat()
            background = pillDrawable(Color.rgb(28, 33, 45), dp(22), Color.argb(95, 138, 180, 248))
            setPadding(dp(6), dp(5), dp(6), dp(5))
        }

        copyPrimaryBtn.apply {
            text = "复制"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            background = pillDrawable(Color.rgb(66, 133, 244), dp(17))
            setPadding(dp(15), dp(7), dp(15), dp(7))
        }
        floatingToolbar.addView(copyPrimaryBtn)

        expandLineBtn.apply {
            text = "整行"
            setTextColor(Color.rgb(226, 232, 240))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(12), dp(7), dp(12), dp(7))
        }
        floatingToolbar.addView(expandLineBtn)

        splitWordsBtn.apply {
            text = "分词"
            setTextColor(Color.rgb(226, 232, 240))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(11), dp(7), dp(11), dp(7))
        }
        floatingToolbar.addView(splitWordsBtn)

        copyStayBtn.apply {
            text = "连续复制"
            setTextColor(Color.rgb(168, 202, 255))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(dp(11), dp(7), dp(12), dp(7))
        }
        floatingToolbar.addView(copyStayBtn)

        addView(
            floatingToolbar,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.TOP or Gravity.START
            }
        )

        // 5. 可选的分词快抠浮卡（只有用户主动点气泡上的「分词」时才展开，点词直接复制！）
        tokenPopupCard.apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            elevation = dp(15).toFloat()
            background = pillDrawable(Color.argb(244, 23, 28, 40), dp(20), Color.argb(70, 255, 255, 255))
            setPadding(dp(14), dp(12), dp(14), dp(14))
            isClickable = true
        }
        val tokenHeader = TextView(context).apply {
            text = "点击任意词片直接复制："
            setTextColor(Color.rgb(168, 202, 255))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        tokenPopupCard.addView(tokenHeader)

        val tokenScroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            addView(
                tokenWrapGroup,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        tokenPopupCard.addView(tokenScroll)

        addView(
            tokenPopupCard,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.BOTTOM
                marginStart = dp(14)
                marginEnd = dp(14)
                bottomMargin = dp(32)
            }
        )
    }

    private fun bindInteractions() {
        closeBtn.setOnClickListener { onDismissRequest() }

        modeBadge.setOnClickListener {
            filterMode = when (filterMode) {
                FilterMode.SMART_MERGED -> FilterMode.OCR_ONLY
                FilterMode.OCR_ONLY -> FilterMode.TREE_ONLY
                FilterMode.TREE_ONLY -> FilterMode.SMART_MERGED
            }
            refreshMergedBlocks()
        }

        canvasView.onEmptyAreaTapped = {
            onDismissRequest()
        }

        // 拖动水滴手柄或手指划选过程中暂时隐藏悬浮气泡以免挡住手指视线，松手立刻弹出定位！
        canvasView.onGestureActiveChanged = { dragging ->
            isGestureDragging = dragging
            if (dragging) {
                floatingToolbar.visibility = View.GONE
                tokenPopupCard.visibility = View.GONE
            } else {
                positionFloatingToolbar(currentSnapshot)
            }
        }

        canvasView.onSelectionChanged = { snapshot ->
            currentSnapshot = snapshot
            tokenPopupCard.visibility = View.GONE
            if (snapshot == null) {
                floatingToolbar.visibility = View.GONE
                guidePill.visibility = View.VISIBLE
            } else {
                guidePill.visibility = View.GONE
                expandLineBtn.visibility = if (snapshot.isWholeLine) View.GONE else View.VISIBLE
                if (!isGestureDragging) {
                    positionFloatingToolbar(snapshot)
                }
            }
        }

        // 点一下「复制」：立即复制选中的词并退出回原应用（原汁原味 Circle to Search 体验！）
        copyPrimaryBtn.setOnClickListener {
            val text = currentSnapshot?.text.orEmpty()
            copyTextToClipboard(text, closeAfter = true)
        }

        // 点一下「连续复制」：复制当前词并留在当前画面继续点选下一个词
        copyStayBtn.setOnClickListener {
            val text = currentSnapshot?.text.orEmpty()
            copyTextToClipboard(text, closeAfter = false)
            canvasView.clearSelection()
        }

        // 点一下「整行」：将当前词扩选为整行
        expandLineBtn.setOnClickListener {
            canvasView.expandSelectionToWholeLine()
        }

        // 点一下「分词」：将选中句子拆成词片，点任意词片直接复制
        splitWordsBtn.setOnClickListener {
            val text = currentSnapshot?.text.orEmpty()
            showQuickSplitCard(text)
        }
    }

    /**
     * 将悬浮 `[ 复制 | 整行 | 分词 ]` 气泡精准定位到选中文字的正上方（若靠近屏幕顶栏则自动翻到选中文字正下方避开水滴手柄）
     */
    private fun positionFloatingToolbar(snapshot: SelectionSnapshot?) {
        if (snapshot == null) {
            floatingToolbar.visibility = View.GONE
            return
        }

        floatingToolbar.visibility = View.VISIBLE
        floatingToolbar.measure(
            MeasureSpec.makeMeasureSpec(width.takeIf { it > 0 } ?: 1080, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(height.takeIf { it > 0 } ?: 2400, MeasureSpec.AT_MOST)
        )
        val tbW = floatingToolbar.measuredWidth
        val tbH = floatingToolbar.measuredHeight
        val parentW = (width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels).toFloat()
        val parentH = (height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels).toFloat()

        val box: RectF = snapshot.boundingBox
        val minTopAllowed = (topSafeInset + dp(56)).toFloat()
        val aboveY = box.top - tbH - dp(12)
        // 下方需避开高度约 24dp 的蓝色水滴手柄
        val belowY = box.bottom + dp(30)

        val targetY = when {
            aboveY >= minTopAllowed -> aboveY
            belowY + tbH <= parentH - bottomSafeInset - dp(12) -> belowY
            else -> (parentH * 0.5f - tbH * 0.5f).coerceIn(minTopAllowed, parentH - tbH - dp(20))
        }

        val targetX = (box.centerX() - tbW * 0.5f)
            .coerceIn(dp(10).toFloat(), maxOf(dp(10).toFloat(), parentW - tbW - dp(10)))

        floatingToolbar.translationX = targetX
        floatingToolbar.translationY = targetY
    }

    private fun showQuickSplitCard(sourceText: String) {
        tokenWrapGroup.removeAllViews()
        val tokens = TextMergerAndTokenizer.tokenizeSmart(sourceText)
        if (tokens.isEmpty()) {
            copyTextToClipboard(sourceText, closeAfter = true)
            return
        }
        for (token in tokens) {
            val chip = TextView(context).apply {
                text = token
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                background = pillDrawable(Color.rgb(46, 56, 76), dp(12), Color.argb(70, 138, 180, 248))
                setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener {
                    copyTextToClipboard(token, closeAfter = true)
                }
            }
            tokenWrapGroup.addView(chip)
        }
        tokenPopupCard.visibility = View.VISIBLE
    }

    private fun copyTextToClipboard(rawText: String, closeAfter: Boolean) {
        val text = rawText.trim()
        if (text.isEmpty()) return

        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("即圈即复", text))
        performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        val preview = if (text.length > 20) text.take(20) + "…" else text
        Toast.makeText(context, "已复制：$preview", Toast.LENGTH_SHORT).show()

        if (closeAfter) {
            onDismissRequest()
        }
    }

    private fun pillDrawable(fillColor: Int, radiusPx: Int, strokeColor: Int = Color.TRANSPARENT): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx.toFloat()
            setColor(fillColor)
            if (strokeColor != Color.TRANSPARENT) {
                setStroke(dp(1), strokeColor)
            }
        }
    }
}

class FlowChipGroup(
    context: Context,
    private val horizontalGap: Int,
    private val verticalGap: Int
) : ViewGroup(context) {

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxWidth = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        var lineWidth = 0
        var lineHeight = 0
        var totalHeight = paddingTop + paddingBottom

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            measureChild(child, widthMeasureSpec, heightMeasureSpec)
            val cw = child.measuredWidth
            val ch = child.measuredHeight

            if (lineWidth + cw > maxWidth && lineWidth > 0) {
                totalHeight += lineHeight + verticalGap
                lineWidth = cw + horizontalGap
                lineHeight = ch
            } else {
                lineWidth += cw + horizontalGap
                lineHeight = maxOf(lineHeight, ch)
            }
        }
        totalHeight += lineHeight
        setMeasuredDimension(
            MeasureSpec.getSize(widthMeasureSpec),
            resolveSize(totalHeight, heightMeasureSpec)
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxWidth = (r - l) - paddingRight
        var x = paddingLeft
        var y = paddingTop
        var lineHeight = 0

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            val cw = child.measuredWidth
            val ch = child.measuredHeight
            if (x + cw > maxWidth && x > paddingLeft) {
                x = paddingLeft
                y += lineHeight + verticalGap
                lineHeight = 0
            }
            child.layout(x, y, x + cw, y + ch)
            x += cw + horizontalGap
            lineHeight = maxOf(lineHeight, ch)
        }
    }
}
