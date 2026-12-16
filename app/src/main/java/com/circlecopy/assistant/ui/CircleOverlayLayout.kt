package com.circlecopy.assistant.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.EditText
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

/**
 * 完整的全屏即圈即复覆盖层容器：
 * 同时供 [VoiceInteractionSession]（原生数字助理窗口）和 [OverlayCaptureActivity]（沙盒体验 / 无障碍兼容窗口）复用。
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
    private var lastOcrElapsedMs: Long = 0L
    private var showChipMode = false
    private val selectedTokens = linkedSetOf<String>()

    val canvasView = CircleCanvasView(context)

    // 顶部悬浮操作胶囊栏
    private val topBar = LinearLayout(context)
    private val statusText = TextView(context)
    private val modeBadge = TextView(context)
    private val selectAllBtn = TextView(context)
    private val closeBtn = TextView(context)

    // 中部空状态轻提示（尚未画圈时的底部引导条）
    private val guidePill = TextView(context)

    // 底部结果抽屉面板
    private val bottomSheet = LinearLayout(context)
    private val countTitle = TextView(context)
    private val tabEditBtn = TextView(context)
    private val tabChipsBtn = TextView(context)
    private val resultEditText = EditText(context)
    private val chipScrollContainer = ScrollView(context)
    private val chipWrapLayout = FlowChipGroup(context, dp(6), dp(6))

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

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val topInset = insets.systemWindowInsetTop.coerceAtLeast(dp(28))
        val bottomInset = insets.systemWindowInsetBottom.coerceAtLeast(dp(16))

        (topBar.layoutParams as? LayoutParams)?.let { lp ->
            lp.topMargin = topInset + dp(8)
            topBar.layoutParams = lp
        }
        (guidePill.layoutParams as? LayoutParams)?.let { lp ->
            lp.bottomMargin = bottomInset + dp(20)
            guidePill.layoutParams = lp
        }
        bottomSheet.setPadding(dp(16), dp(14), dp(16), bottomInset + dp(14))
        return super.onApplyWindowInsets(insets)
    }

    /**
     * 注入初始控件树块与屏幕截图，自动异步触发离线中文 OCR 并在完成后无缝合并
     */
    fun bindCaptureData(
        screenshot: Bitmap?,
        initialTreeBlocks: List<DetectedTextBlock>
    ) {
        canvasView.setScreenshot(screenshot)
        canvasView.startIntroAnimation()
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)

        rawTreeBlocks = initialTreeBlocks
        rawOcrBlocks = emptyList()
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
            runOfflineOcrAsync(bitmap)
        } else {
            isOcrRunning = false
            updateStatusHeader()
        }
    }

    private fun runOfflineOcrAsync(bitmap: Bitmap) {
        if (scope == null) {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        }
        isOcrRunning = true
        updateStatusHeader()
        ocrJob?.cancel()
        ocrJob = scope?.launch {
            // 等待一帧确保 View 宽高测量完成，使 OCR 坐标严格与全屏画布 1:1 对齐
            val targetW = if (width > 0) width else resources.displayMetrics.widthPixels
            val targetH = if (height > 0) height else resources.displayMetrics.heightPixels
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
            isOcrRunning && total > 0 -> "⚡ 已秒取 $total 处 · PP-OCRv5 识别中…"
            isOcrRunning -> "⏳ 飞桨 PP-OCRv5 端侧识别中…"
            total == 0 -> "未检测到文字（请确认开启助理屏幕文本/截图开关）"
            else -> "✨ 已识别 $total 处$costTag"
        }
        modeBadge.text = when (filterMode) {
            FilterMode.SMART_MERGED -> "双引擎融合"
            FilterMode.TREE_ONLY -> "仅控件(${rawTreeBlocks.size})"
            FilterMode.OCR_ONLY -> "仅OCR(${rawOcrBlocks.size})"
        }
    }

    private fun buildUi() {
        // 1. 全屏手势与快照画布
        addView(
            canvasView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )

        // 2. 顶部悬浮状态与模式切换胶囊
        topBar.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillDrawable(Color.argb(228, 22, 27, 38), dp(24), Color.argb(70, 255, 255, 255))
            setPadding(dp(14), dp(8), dp(10), dp(8))
            elevation = dp(6).toFloat()
        }

        statusText.apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        topBar.addView(statusText)

        modeBadge.apply {
            setTextColor(Color.rgb(138, 180, 248))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            background = pillDrawable(Color.argb(45, 138, 180, 248), dp(14))
            setPadding(dp(10), dp(5), dp(10), dp(5))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
        }
        topBar.addView(modeBadge)

        selectAllBtn.apply {
            text = "全选"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            background = pillDrawable(Color.argb(40, 255, 255, 255), dp(14))
            setPadding(dp(10), dp(5), dp(10), dp(5))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
        }
        topBar.addView(selectAllBtn)

        closeBtn.apply {
            text = "✕"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            background = pillDrawable(Color.argb(50, 255, 255, 255), dp(15))
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginStart = dp(6) }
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

        // 3. 底部未选中时的轻提示胶囊
        guidePill.apply {
            text = "手指画圈、涂抹或点选文字即可复制"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            gravity = Gravity.CENTER
            background = pillDrawable(Color.argb(225, 24, 30, 44), dp(24), Color.argb(80, 138, 180, 248))
            setPadding(dp(20), dp(11), dp(20), dp(11))
            elevation = dp(6).toFloat()
        }
        addView(
            guidePill,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(36)
            }
        )

        // 4. 底部结果抽屉面板（选中后弹出）
        bottomSheet.apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            elevation = dp(12).toFloat()
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Color.rgb(23, 27, 36))
                cornerRadii = floatArrayOf(
                    dp(22).toFloat(), dp(22).toFloat(),
                    dp(22).toFloat(), dp(22).toFloat(),
                    0f, 0f, 0f, 0f
                )
                setStroke(dp(1), Color.argb(55, 255, 255, 255))
            }
            setPadding(dp(16), dp(14), dp(16), dp(24))
            isClickable = true
        }

        // 抽屉顶部栏：已选数量 +「整段编辑 / 分词点选」切换
        val sheetHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        countTitle.apply {
            setTextColor(Color.rgb(226, 232, 240))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        sheetHeader.addView(countTitle)

        tabEditBtn.apply {
            text = "自由编辑"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(12), dp(5), dp(12), dp(5))
        }
        tabChipsBtn.apply {
            text = "分词抠取"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(12), dp(5), dp(12), dp(5))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
        }
        sheetHeader.addView(tabEditBtn)
        sheetHeader.addView(tabChipsBtn)
        bottomSheet.addView(sheetHeader)

        // 自由编辑多行文本框（支持原生光标选词）
        resultEditText.apply {
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            background = pillDrawable(Color.rgb(33, 39, 52), dp(12), Color.argb(40, 255, 255, 255))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            minLines = 2
            maxLines = 5
            gravity = Gravity.TOP or Gravity.START
            isVerticalScrollBarEnabled = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        bottomSheet.addView(resultEditText)

        // 分词点选容器（大爆炸胶囊）
        chipScrollContainer.apply {
            visibility = View.GONE
            background = pillDrawable(Color.rgb(33, 39, 52), dp(12), Color.argb(40, 255, 255, 255))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(124)
            ).apply { topMargin = dp(10) }
            addView(
                chipWrapLayout,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        bottomSheet.addView(chipScrollContainer)

        // 底部动作按钮行
        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }

        val clearBtn = createActionButton(
            label = "重选",
            bgColor = Color.rgb(44, 51, 66),
            textColor = Color.rgb(210, 218, 230),
            weight = 0.8f
        ) {
            selectedTokens.clear()
            canvasView.clearSelection()
        }

        val copyStayBtn = createActionButton(
            label = "仅复制",
            bgColor = Color.rgb(48, 69, 108),
            textColor = Color.rgb(168, 202, 255),
            weight = 1f,
            marginStartDp = 8
        ) {
            copyCurrentText(closeAfter = false)
        }

        val copyExitBtn = createActionButton(
            label = "复制并退出",
            bgColor = Color.rgb(66, 133, 244),
            textColor = Color.WHITE,
            weight = 1.5f,
            marginStartDp = 8,
            bold = true
        ) {
            copyCurrentText(closeAfter = true)
        }

        actionRow.addView(clearBtn)
        actionRow.addView(copyStayBtn)
        actionRow.addView(copyExitBtn)
        bottomSheet.addView(actionRow)

        addView(
            bottomSheet,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.BOTTOM
            }
        )

        refreshTabStyles()
    }

    private fun bindInteractions() {
        closeBtn.setOnClickListener { onDismissRequest() }

        selectAllBtn.setOnClickListener {
            canvasView.selectAll()
        }

        modeBadge.setOnClickListener {
            filterMode = when (filterMode) {
                FilterMode.SMART_MERGED -> FilterMode.TREE_ONLY
                FilterMode.TREE_ONLY -> FilterMode.OCR_ONLY
                FilterMode.OCR_ONLY -> FilterMode.SMART_MERGED
            }
            refreshMergedBlocks()
        }

        tabEditBtn.setOnClickListener {
            showChipMode = false
            refreshTabStyles()
        }

        tabChipsBtn.setOnClickListener {
            showChipMode = true
            rebuildTokenChips(resultEditText.text?.toString().orEmpty())
            refreshTabStyles()
        }

        canvasView.onEmptyAreaTapped = {
            onDismissRequest()
        }

        canvasView.onSelectionChanged = { selectedBlocks ->
            if (selectedBlocks.isEmpty()) {
                selectedTokens.clear()
                bottomSheet.visibility = View.GONE
                guidePill.visibility = View.VISIBLE
            } else {
                guidePill.visibility = View.GONE
                bottomSheet.visibility = View.VISIBLE
                val ordered = TextMergerAndTokenizer.sortReadingOrder(selectedBlocks)
                val joined = ordered.joinToString("\n") { it.text }
                countTitle.text = "已选中 ${ordered.size} 处（${joined.length} 字）"
                resultEditText.setText(joined)
                resultEditText.setSelection(joined.length)
                if (showChipMode) {
                    rebuildTokenChips(joined)
                }
            }
        }
    }

    private fun rebuildTokenChips(sourceText: String) {
        chipWrapLayout.removeAllViews()
        val tokens = TextMergerAndTokenizer.tokenizeSmart(sourceText)
        selectedTokens.retainAll(tokens.toSet())

        if (tokens.isEmpty()) {
            val emptyTv = TextView(context).apply {
                text = "暂无可切分词组"
                setTextColor(Color.GRAY)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            }
            chipWrapLayout.addView(emptyTv)
            return
        }

        for (token in tokens) {
            val chip = TextView(context).apply {
                text = token
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(dp(10), dp(5), dp(10), dp(5))
                updateChipVisual(this, token in selectedTokens)
                setOnClickListener {
                    if (token in selectedTokens) {
                        selectedTokens.remove(token)
                    } else {
                        selectedTokens.add(token)
                    }
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    updateChipVisual(this, token in selectedTokens)
                }
            }
            chipWrapLayout.addView(chip)
        }
    }

    private fun updateChipVisual(chip: TextView, active: Boolean) {
        if (active) {
            chip.setTextColor(Color.WHITE)
            chip.background = pillDrawable(Color.rgb(66, 133, 244), dp(10), Color.rgb(168, 202, 255))
        } else {
            chip.setTextColor(Color.rgb(218, 226, 238))
            chip.background = pillDrawable(Color.rgb(48, 56, 74), dp(10), Color.argb(45, 255, 255, 255))
        }
    }

    private fun refreshTabStyles() {
        resultEditText.visibility = if (showChipMode) View.GONE else View.VISIBLE
        chipScrollContainer.visibility = if (showChipMode) View.VISIBLE else View.GONE

        tabEditBtn.setTextColor(if (!showChipMode) Color.WHITE else Color.rgb(160, 174, 192))
        tabEditBtn.background = pillDrawable(
            if (!showChipMode) Color.rgb(66, 133, 244) else Color.rgb(38, 45, 58),
            dp(12)
        )

        tabChipsBtn.setTextColor(if (showChipMode) Color.WHITE else Color.rgb(160, 174, 192))
        tabChipsBtn.background = pillDrawable(
            if (showChipMode) Color.rgb(66, 133, 244) else Color.rgb(38, 45, 58),
            dp(12)
        )
    }

    private fun copyCurrentText(closeAfter: Boolean) {
        // 如果用户在自由编辑框里手动用光标选中了子区间，优先复制光标选中的子区间；
        // 如果在分词模式下点选了特定词片，则复制拼接的词片；否则复制全部选中文本。
        val finalContent = when {
            showChipMode && selectedTokens.isNotEmpty() -> {
                val joiner = if (selectedTokens.all { it.any { c -> c in '\u4e00'..'\u9fa5' } }) "" else " "
                selectedTokens.joinToString(joiner)
            }
            !showChipMode && resultEditText.hasSelection() -> {
                val start = minOf(resultEditText.selectionStart, resultEditText.selectionEnd).coerceAtLeast(0)
                val end = maxOf(resultEditText.selectionStart, resultEditText.selectionEnd).coerceAtLeast(0)
                resultEditText.text?.subSequence(start, end)?.toString().orEmpty()
            }
            else -> resultEditText.text?.toString().orEmpty()
        }.trim()

        if (finalContent.isEmpty()) {
            Toast.makeText(context, "还没有选中要复制的文字", Toast.LENGTH_SHORT).show()
            return
        }

        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("即圈即复", finalContent))
        performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        val preview = if (finalContent.length > 18) finalContent.take(18) + "…" else finalContent
        Toast.makeText(context, "已复制：$preview", Toast.LENGTH_SHORT).show()

        if (closeAfter) {
            onDismissRequest()
        }
    }

    private fun createActionButton(
        label: String,
        bgColor: Int,
        textColor: Int,
        weight: Float,
        marginStartDp: Int = 0,
        bold: Boolean = false,
        onClick: () -> Unit
    ): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = pillDrawable(bgColor, dp(16))
            setPadding(dp(12), dp(11), dp(12), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight).apply {
                if (marginStartDp > 0) marginStart = dp(marginStartDp)
            }
            setOnClickListener { onClick() }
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

/**
 * 轻量自动换行分词流式布局
 */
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
