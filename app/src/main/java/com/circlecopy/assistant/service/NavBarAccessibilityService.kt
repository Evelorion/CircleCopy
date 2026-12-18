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
 * 底部小白条长按直接接管服务：
 * 针对自带 Google Circle to Search 的手机（Android 14 QPR2+ 系统将小白条硬编码绑定给 Google contextual search，
 * 而将默认数字助理分配给“底角斜上滑”）以及锁死默认助理的国产 ROM，直接在底部小白条位置挂载透明长按热区：
 * - 开启无障碍服务后默认自动启用热区（无需二次勾选）；
 * - 快速上滑/左右滑超过 touchSlop 立即放行，丝毫不影响系统手势回桌面或切应用；
 * - 原地按住 320ms 即刻震动并定格全屏取词（优先复用方案 A 原生会话，若未绑定则自动走 Android 11+ 无障碍静默截屏）。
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
        removeHotspotOverlay()
        if (isHotspotPrefEnabled(this)) {
            attachHotspotOverlay()
        }
    }

    private fun attachHotspotOverlay() {
        if (barHotspotView != null) return
        val wm = windowManager ?: return
        val dm = resources.displayMetrics
        val density = dm.density
        val showVisualHint = isVisualHintEnabled(this)
        val triggerDelayMs = getTriggerDelayMs(this)

        val view = object : View(this) {
            private var downX = 0f
            private var downY = 0f
            private var triggered = false
            private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
            private val longPressRunnable = Runnable {
                triggered = true
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                // 直接使用无障碍静默截屏 + OverlayCaptureActivity（与沙盒测试完全相同的 100% 可靠截屏通路），
                // 避免转调 VoiceInteractionService.showSession() 时系统不传截图导致外部无法识别的问题！
                captureScreenAndOpenOverlay()
            }

            override fun onTouchEvent(event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX
                        downY = event.rawY
                        triggered = false
                        mainHandler.postDelayed(longPressRunnable, triggerDelayMs)
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!triggered && hypot(event.rawX - downX, event.rawY - downY) > touchSlop) {
                            // 用户正在上滑回桌面或左右切应用，立即取消长按计时，不干扰导航手势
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
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * density
                if (showVisualHint) {
                    setColor(Color.argb(95, 66, 133, 244))
                    setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.argb(190, 138, 180, 248))
                } else {
                    setColor(Color.argb(3, 138, 180, 248))
                }
            }
        }

        // 覆盖底部正中央小白条手柄区域（宽 48%，高 24dp，贴底）
        val lp = WindowManager.LayoutParams(
            (dm.widthPixels * 0.48f).toInt(),
            (24f * density).toInt(),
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

        barHotspotView?.visibility = View.INVISIBLE
        takeScreenshotWithRetry(allTreeBlocks, retryLeft = 1)
    }

    private fun takeScreenshotWithRetry(
        allTreeBlocks: List<DetectedTextBlock>,
        retryLeft: Int
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        barHotspotView?.visibility = View.VISIBLE
                        val softCopy = try {
                            val hb = screenshot.hardwareBuffer
                            val wrapped = try {
                                Bitmap.wrapHardwareBuffer(hb, screenshot.colorSpace)
                            } catch (_: Throwable) {
                                null
                            } ?: try {
                                Bitmap.wrapHardwareBuffer(hb, null)
                            } catch (_: Throwable) {
                                null
                            }
                            val copied = wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                            wrapped?.recycle()
                            copied
                        } catch (_: Throwable) {
                            null
                        } finally {
                            try {
                                screenshot.hardwareBuffer.close()
                            } catch (_: Throwable) {
                            }
                        }
                        launchOverlayActivity(softCopy, allTreeBlocks)
                    }

                    override fun onFailure(errorCode: Int) {
                        // ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT = 3：系统短间隔限流时自动延迟 380ms 重试一次
                        if (errorCode == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT && retryLeft > 0) {
                            mainHandler.postDelayed({
                                takeScreenshotWithRetry(allTreeBlocks, retryLeft - 1)
                            }, 380L)
                        } else {
                            barHotspotView?.visibility = View.VISIBLE
                            launchOverlayActivity(null, allTreeBlocks)
                        }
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
        val sessionId = CapturePayloadHolder.publish(
            screenshot = screenshot,
            treeBlocks = treeBlocks,
            isSandboxDemo = false
        )

        val intent = Intent(this, OverlayCaptureActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            putExtra(OverlayCaptureActivity.EXTRA_SESSION_ID, sessionId)
        }
        startActivity(intent)
    }

    companion object {
        private const val PREFS_NAME = "circle_copy_prefs"
        private const val KEY_HOTSPOT_ENABLED = "rom_bar_hotspot_enabled_v2"
        private const val KEY_VISUAL_HINT = "rom_bar_visual_hint"
        private const val KEY_TRIGGER_MS = "rom_bar_trigger_ms"

        @Volatile
        private var activeInstance: NavBarAccessibilityService? = null

        val isRunning: Boolean
            get() = activeInstance != null

        fun triggerFallbackCapture(): Boolean {
            val inst = activeInstance ?: return false
            inst.captureScreenAndOpenOverlay()
            return true
        }

        /**
         * 默认值为 true：用户只要去系统设置开启了本应用的无障碍服务，立即自动挂载小白条长按热区！
         */
        fun isHotspotPrefEnabled(context: Context): Boolean {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_HOTSPOT_ENABLED, true)
        }

        fun setHotspotPrefEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_HOTSPOT_ENABLED, enabled)
                .apply()
            activeInstance?.syncHotspotOverlay()
        }

        fun isVisualHintEnabled(context: Context): Boolean {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_VISUAL_HINT, false)
        }

        fun setVisualHintEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_VISUAL_HINT, enabled)
                .apply()
            activeInstance?.syncHotspotOverlay()
        }

        fun getTriggerDelayMs(context: Context): Long {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getLong(KEY_TRIGGER_MS, 320L)
                .coerceIn(220L, 600L)
        }
    }
}
