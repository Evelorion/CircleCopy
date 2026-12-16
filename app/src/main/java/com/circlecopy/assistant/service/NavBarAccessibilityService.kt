package com.circlecopy.assistant.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.circlecopy.assistant.OverlayCaptureActivity
import com.circlecopy.assistant.engine.AssistTreeExtractor
import com.circlecopy.assistant.engine.OfflineOcrEngine
import com.circlecopy.assistant.model.CapturePayloadHolder
import com.circlecopy.assistant.model.DetectedTextBlock
import kotlin.math.hypot

/**
 * 可选的国产 ROM 兼容增强服务：
 * 1. 当系统只派发 ACTION_ASSIST 而不拉起 VoiceInteractionSession 时，提供静默截屏与控件树兜底；
 * 2. 若用户的定制系统彻底阉割了长按小白条唤起默认助理，可在主页开启「底部小白条长按监听热区」直接接管。
 */
class NavBarAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var barHotspotView: View? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeInstance = this
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        OfflineOcrEngine.prewarmAsync(this)
        syncHotspotOverlay()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        removeHotspotOverlay()
        if (activeInstance === this) {
            activeInstance = null
        }
        super.onDestroy()
    }

    fun syncHotspotOverlay() {
        val enabled = isHotspotPrefEnabled(this)
        if (enabled) {
            attachHotspotOverlay()
        } else {
            removeHotspotOverlay()
        }
    }

    private fun attachHotspotOverlay() {
        if (barHotspotView != null) return
        val wm = windowManager ?: return
        val dm = resources.displayMetrics
        val density = dm.density

        val view = object : View(this) {
            private var downX = 0f
            private var downY = 0f
            private var triggered = false
            private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
            private val longPressRunnable = Runnable {
                triggered = true
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                // 若原生数字助理已就绪则优先走原生会话，否则走无障碍静默截屏会话
                if (!CircleVoiceInteractionService.triggerAssistSession()) {
                    captureScreenAndOpenOverlay()
                }
            }

            override fun onTouchEvent(event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX
                        downY = event.rawY
                        triggered = false
                        mainHandler.postDelayed(
                            longPressRunnable,
                            ViewConfiguration.getLongPressTimeout().toLong()
                        )
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!triggered && hypot(event.rawX - downX, event.rawY - downY) > touchSlop) {
                            mainHandler.removeCallbacks(longPressRunnable)
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        mainHandler.removeCallbacks(longPressRunnable)
                        return true
                    }
                }
                return super.onTouchEvent(event)
            }
        }.apply {
            // 极淡微透明胶囊指示（几乎隐形，精确贴合底部小白条区域）
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 8f * density
                setColor(Color.argb(8, 138, 180, 248))
            }
        }

        val lp = WindowManager.LayoutParams(
            (dm.widthPixels * 0.42f).toInt(),
            (16f * density).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = 0
        }

        try {
            wm.addView(view, lp)
            barHotspotView = view
        } catch (_: Throwable) {
        }
    }

    private fun removeHotspotOverlay() {
        val view = barHotspotView ?: return
        barHotspotView = null
        try {
            windowManager?.removeView(view)
        } catch (_: Throwable) {
        }
    }

    fun captureScreenAndOpenOverlay() {
        val dm = resources.displayMetrics
        val allTreeBlocks = mutableListOf<DetectedTextBlock>()

        try {
            val winList = windows
            if (!winList.isNullOrEmpty()) {
                for (w in winList) {
                    val root = w.root ?: continue
                    allTreeBlocks.addAll(
                        AssistTreeExtractor.extractFromAccessibilityRoot(
                            root = root,
                            ignorePackage = packageName,
                            screenWidth = dm.widthPixels,
                            screenHeight = dm.heightPixels
                        )
                    )
                }
            } else {
                allTreeBlocks.addAll(
                    AssistTreeExtractor.extractFromAccessibilityRoot(
                        root = rootInActiveWindow,
                        ignorePackage = packageName,
                        screenWidth = dm.widthPixels,
                        screenHeight = dm.heightPixels
                    )
                )
            }
        } catch (_: Throwable) {
        }

        // 截屏瞬间隐藏热区条
        barHotspotView?.visibility = View.INVISIBLE

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        barHotspotView?.visibility = View.VISIBLE
                        val hwBitmap = Bitmap.wrapHardwareBuffer(
                            screenshot.hardwareBuffer,
                            screenshot.colorSpace
                        )
                        val softCopy = hwBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                        screenshot.hardwareBuffer.close()
                        hwBitmap?.recycle()
                        launchOverlayActivity(softCopy, allTreeBlocks)
                    }

                    override fun onFailure(errorCode: Int) {
                        barHotspotView?.visibility = View.VISIBLE
                        launchOverlayActivity(null, allTreeBlocks)
                    }
                }
            )
        } else {
            barHotspotView?.visibility = View.VISIBLE
            launchOverlayActivity(null, allTreeBlocks)
        }
    }

    private fun launchOverlayActivity(
        screenshot: Bitmap?,
        treeBlocks: List<DetectedTextBlock>
    ) {
        CapturePayloadHolder.screenshot = screenshot
        CapturePayloadHolder.treeBlocks = treeBlocks
        CapturePayloadHolder.isSandboxDemo = false

        val intent = Intent(this, OverlayCaptureActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        startActivity(intent)
    }

    companion object {
        private const val PREFS_NAME = "circle_copy_prefs"
        private const val KEY_HOTSPOT_ENABLED = "rom_bar_hotspot_enabled"

        @Volatile
        private var activeInstance: NavBarAccessibilityService? = null

        val isRunning: Boolean
            get() = activeInstance != null

        fun triggerFallbackCapture(): Boolean {
            val inst = activeInstance ?: return false
            inst.captureScreenAndOpenOverlay()
            return true
        }

        fun isHotspotPrefEnabled(context: Context): Boolean {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_HOTSPOT_ENABLED, false)
        }

        fun setHotspotPrefEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_HOTSPOT_ENABLED, enabled)
                .apply()
            activeInstance?.syncHotspotOverlay()
        }
    }
}
