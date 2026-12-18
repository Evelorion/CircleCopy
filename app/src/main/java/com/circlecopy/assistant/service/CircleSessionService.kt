package com.circlecopy.assistant.service

import android.app.assist.AssistContent
import android.app.assist.AssistStructure
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import androidx.core.view.WindowCompat
import com.circlecopy.assistant.engine.AssistTreeExtractor
import com.circlecopy.assistant.model.DetectedTextBlock
import com.circlecopy.assistant.ui.CircleOverlayLayout

class CircleSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession {
        return CircleVoiceSession(this)
    }
}

/**
 * 原生数字助理会话窗口：
 * 使用 onPrepareShow（系统保证在 onHandleAssist / onHandleScreenshot 之前最先触发）重置状态，
 * 避免 onShow 晚于数据回调时误清空刚收到的控件树或屏幕截图。
 */
class CircleVoiceSession(context: Context) : VoiceInteractionSession(context) {

    private var overlayLayout: CircleOverlayLayout? = null
    private val accumulatedTreeBlocks = mutableListOf<DetectedTextBlock>()

    override fun onCreate() {
        super.onCreate()
        configureImmersiveSessionWindow()
    }

    override fun onCreateContentView(): View {
        configureImmersiveSessionWindow()
        val view = CircleOverlayLayout(
            context = context,
            onDismissRequest = { hide() }
        )
        overlayLayout = view
        return view
    }

    override fun onPrepareShow(args: Bundle?, showFlags: Int) {
        super.onPrepareShow(args, showFlags)
        accumulatedTreeBlocks.clear()
        overlayLayout?.resetForNewSession()
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        configureImmersiveSessionWindow()
        overlayLayout?.apply {
            playIntroEffect()
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }

    @Suppress("DEPRECATION")
    override fun onHandleAssist(
        data: Bundle?,
        structure: AssistStructure?,
        content: AssistContent?
    ) {
        super.onHandleAssist(data, structure, content)
        handleIncomingStructure(structure)
    }

    override fun onHandleAssist(state: AssistState) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            handleIncomingStructure(state.assistStructure)
        } else {
            super.onHandleAssist(state)
        }
    }

    private fun handleIncomingStructure(structure: AssistStructure?) {
        if (structure == null) return
        val dm = context.resources.displayMetrics
        val w = overlayLayout?.width?.takeIf { it > 0 } ?: dm.widthPixels
        val h = overlayLayout?.height?.takeIf { it > 0 } ?: dm.heightPixels
        val extracted = AssistTreeExtractor.extractFromAssistStructure(structure, w, h)
        if (extracted.isNotEmpty()) {
            accumulatedTreeBlocks.addAll(extracted)
            overlayLayout?.updateAssistTreeBlocks(accumulatedTreeBlocks.toList())
        }
    }

    override fun onHandleScreenshot(screenshot: Bitmap?) {
        super.onHandleScreenshot(screenshot)
        overlayLayout?.updateScreenshotAndRunOcr(screenshot)
    }

    override fun onHide() {
        accumulatedTreeBlocks.clear()
        overlayLayout?.resetForNewSession()
        super.onHide()
    }

    private fun configureImmersiveSessionWindow() {
        val win = window?.window ?: return
        win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        WindowCompat.setDecorFitsSystemWindows(win, false)
        win.statusBarColor = Color.TRANSPARENT
        win.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            win.isNavigationBarContrastEnforced = false
            win.isStatusBarContrastEnforced = false
        }
        val lp = win.attributes
        lp.width = WindowManager.LayoutParams.MATCH_PARENT
        lp.height = WindowManager.LayoutParams.MATCH_PARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        win.attributes = lp
    }
}
