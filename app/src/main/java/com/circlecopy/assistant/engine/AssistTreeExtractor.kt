package com.circlecopy.assistant.engine

import android.app.assist.AssistStructure
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import com.circlecopy.assistant.model.BlockSource
import com.circlecopy.assistant.model.DetectedTextBlock
import kotlin.math.max
import kotlin.math.min

/**
 * 0 延迟屏幕控件树文字提取器：
 * 同时支持方案 A 原生数字助理的 [AssistStructure] 以及无障碍兜底的 [AccessibilityNodeInfo]。
 */
object AssistTreeExtractor {

    fun extractFromAssistStructure(
        structure: AssistStructure?,
        screenWidth: Int,
        screenHeight: Int
    ): List<DetectedTextBlock> {
        if (structure == null || structure.windowNodeCount <= 0) return emptyList()
        val rawList = mutableListOf<DetectedTextBlock>()
        val screenClip = Rect(0, 0, max(1, screenWidth), max(1, screenHeight))
        var index = 0

        for (w in 0 until structure.windowNodeCount) {
            val windowNode = structure.getWindowNodeAt(w) ?: continue
            val rootView = windowNode.rootViewNode ?: continue
            val winLeft = windowNode.left
            val winTop = windowNode.top
            val winClip = Rect(
                winLeft,
                winTop,
                winLeft + max(1, windowNode.width),
                winTop + max(1, windowNode.height)
            )
            if (!winClip.intersect(screenClip)) continue

            fun traverse(
                node: AssistStructure.ViewNode,
                parentAbsLeft: Int,
                parentAbsTop: Int,
                parentScrollX: Int,
                parentScrollY: Int,
                parentClip: Rect
            ) {
                if (node.visibility != View.VISIBLE || node.alpha <= 0.03f) return
                val absLeft = parentAbsLeft + node.left - parentScrollX
                val absTop = parentAbsTop + node.top - parentScrollY
                val absRight = absLeft + node.width
                val absBottom = absTop + node.height

                val visibleRect = Rect(absLeft, absTop, absRight, absBottom)
                if (!visibleRect.intersect(parentClip)) return
                if (visibleRect.width() < 6 || visibleRect.height() < 6) return

                val directText = node.text?.toString()?.trim().orEmpty()
                val hintText = node.hint?.trim().orEmpty()
                val descText = if (node.childCount == 0) {
                    node.contentDescription?.toString()?.trim().orEmpty()
                } else {
                    ""
                }

                val chosenText = when {
                    directText.isNotEmpty() -> directText
                    descText.isNotEmpty() && descText.length <= 120 -> descText
                    hintText.isNotEmpty() -> hintText
                    else -> ""
                }

                if (chosenText.isNotEmpty()) {
                    index++
                    rawList.add(
                        DetectedTextBlock(
                            id = "tree_$index",
                            text = chosenText,
                            bounds = RectF(
                                visibleRect.left.toFloat(),
                                visibleRect.top.toFloat(),
                                visibleRect.right.toFloat(),
                                visibleRect.bottom.toFloat()
                            ),
                            source = BlockSource.ASSIST_TREE
                        )
                    )
                }

                val childCount = node.childCount
                for (i in 0 until childCount) {
                    val child = node.getChildAt(i) ?: continue
                    traverse(
                        node = child,
                        parentAbsLeft = absLeft,
                        parentAbsTop = absTop,
                        parentScrollX = node.scrollX,
                        parentScrollY = node.scrollY,
                        parentClip = visibleRect
                    )
                }
            }

            // RootViewNode 自身的 left/top 通常是 0，基准为 windowNode 的左上角
            traverse(
                node = rootView,
                parentAbsLeft = winLeft - rootView.left,
                parentAbsTop = winTop - rootView.top,
                parentScrollX = 0,
                parentScrollY = 0,
                parentClip = winClip
            )
        }

        return deduplicateContainerDuplicates(rawList)
    }

    fun extractFromAccessibilityRoot(
        root: AccessibilityNodeInfo?,
        ignorePackage: String,
        screenWidth: Int,
        screenHeight: Int
    ): List<DetectedTextBlock> {
        if (root == null) return emptyList()
        if (root.packageName?.toString() == ignorePackage) return emptyList()

        val rawList = mutableListOf<DetectedTextBlock>()
        val screenClip = Rect(0, 0, max(1, screenWidth), max(1, screenHeight))
        var index = 0

        fun traverse(node: AccessibilityNodeInfo) {
            if (!node.isVisibleToUser) return
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.intersect(screenClip) && rect.width() >= 6 && rect.height() >= 6) {
                val directText = node.text?.toString()?.trim().orEmpty()
                val descText = if (node.childCount == 0) {
                    node.contentDescription?.toString()?.trim().orEmpty()
                } else {
                    ""
                }
                val chosen = directText.ifEmpty { descText }
                if (chosen.isNotEmpty()) {
                    index++
                    rawList.add(
                        DetectedTextBlock(
                            id = "a11y_$index",
                            text = chosen,
                            bounds = RectF(rect),
                            source = BlockSource.ASSIST_TREE
                        )
                    )
                }
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                traverse(child)
            }
        }

        traverse(root)
        return deduplicateContainerDuplicates(rawList)
    }

    /**
     * 过滤掉父容器与子控件文字完全重复的外层冗余大框
     */
    private fun deduplicateContainerDuplicates(blocks: List<DetectedTextBlock>): List<DetectedTextBlock> {
        if (blocks.size <= 1) return blocks
        val result = mutableListOf<DetectedTextBlock>()
        for (i in blocks.indices) {
            val current = blocks[i]
            var hasTighterIdenticalChild = false
            for (j in blocks.indices) {
                if (i == j) continue
                val other = blocks[j]
                if (other.text == current.text && other.area < current.area * 0.92f) {
                    if (containsMostly(current.bounds, other.bounds)) {
                        hasTighterIdenticalChild = true
                        break
                    }
                }
            }
            if (!hasTighterIdenticalChild) {
                result.add(current)
            }
        }
        return result
    }

    private fun containsMostly(outer: RectF, inner: RectF): Boolean {
        val left = max(outer.left, inner.left)
        val top = max(outer.top, inner.top)
        val right = min(outer.right, inner.right)
        val bottom = min(outer.bottom, inner.bottom)
        if (right <= left || bottom <= top) return false
        val inter = (right - left) * (bottom - top)
        return inter / max(1f, inner.width() * inner.height()) > 0.8f
    }
}
