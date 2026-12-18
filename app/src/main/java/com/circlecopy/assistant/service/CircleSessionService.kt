package com.circlecopy.assistant.service

import android.app.assist.AssistContent
import android.app.assist.AssistStructure
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
 * - 若系统正常注入了 onHandleScreenshot(nonNullBitmap)，直接在当前会话内运行 PP-OCRv5；
 * - 若手机系统未在数字助理设置中开启「使用屏幕截图」或 ROM 阉割了助理截图回调（返回 null 或超时未返回），
 *   且用户已开启无障碍服务，则自动无缝切至无障碍静默截屏补位，确保外部唤起 100% 拿到屏幕图像！
 */
class CircleVoiceSession(context: Context) : VoiceInteractionSession(context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var overlayLayout: CircleOverlayLayout? = null
    private val accumulatedTreeBlocks = mutableListOf<DetectedTextBlock>()
    private var receivedValidScreenshot = false
    private var fallbackTriggered = false

    private val screenshotWatchdog = Runnable {
        if (!receivedValidScreenshot && !fallbackTriggered) {
            tryFallbackToAccessibilityCapture()
        }
    }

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
        mainHandler.removeCallbacks(screenshotWatchdog)
        accumulatedTreeBlocks.clear()
        receivedValidScreenshot = false
        fallbackTriggered = false
        overlayLayout?.resetForNewSession()
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        configureImmersiveSessionWindow()
        overlayLayout?.apply {
            playIntroEffect()
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
        // 若 240ms 内系统仍未通过 onHandleScreenshot 注入截图，自动尝试无障碍静默截屏兜底
        mainHandler.postDelayed(screenshotWatchdog, 240L)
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
        mainHandler.removeCallbacks(screenshotWatchdog)
        if (screenshot != null) {
            receivedValidScreenshot = true
            overlayLayout?.updateScreenshotAndRunOcr(screenshot)
        } else {
            // 系统未传回截图（常见于未打开默认助理里的“使用屏幕截图”子开关或 ROM 限制）
            if (!tryFallbackToAccessibilityCapture()) {
                overlayLayout?.notifyMissingScreenshotPermission()
            }
        }
    }

    private fun tryFallbackToAccessibilityCapture(): Boolean {
        if (fallbackTriggered) return true
        if (!NavBarAccessibilityService.isRunning) {
            overlayLayout?.notifyMissingScreenshotPermission()
            return false
        }
        fallbackTriggered = true
        // 先立刻隐藏当前助理蒙层，延迟 80ms 待蒙层彻底消失后调用无障碍抓出纯净无遮挡原屏截图
        hide()
        mainHandler.postDelayed({
            NavBarAccessibilityService.triggerFallbackCapture()
        }, 80L)
        return true
    }

    override fun onHide() {
        mainHandler.removeCallbacks(screenshotWatchdog)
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
