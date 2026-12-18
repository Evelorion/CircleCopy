package com.circlecopy.assistant

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.core.view.WindowCompat
import com.circlecopy.assistant.model.CapturePayloadHolder
import com.circlecopy.assistant.ui.CircleOverlayLayout

/**
 * 承载沙盒即时体验 & 小白条接管静默截屏模式的全屏透明选字覆盖页：
 * - 同时处理 onCreate 与 singleInstance 复用时的 onNewIntent；
 * - 使用递增 sessionId 校验销毁，彻底解决旧页面延迟 onDestroy 误清空新截屏导致识别不到文字的 Bug。
 */
class OverlayCaptureActivity : Activity() {

    private var overlayLayout: CircleOverlayLayout? = null
    private var boundSessionId: Long = -1L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overridePendingTransition(0, 0)
        configureFullscreenWindow()

        val overlay = CircleOverlayLayout(
            context = this,
            onDismissRequest = { closeNow() }
        )
        overlayLayout = overlay
        setContentView(overlay)
        bindLatestPayload(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        bindLatestPayload(intent)
    }

    private fun bindLatestPayload(intent: Intent?) {
        boundSessionId = intent?.getLongExtra(EXTRA_SESSION_ID, CapturePayloadHolder.currentSessionId)
            ?: CapturePayloadHolder.currentSessionId
        val screenshot = CapturePayloadHolder.screenshot
        val treeBlocks = CapturePayloadHolder.treeBlocks
        overlayLayout?.bindCaptureData(screenshot, treeBlocks)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        closeNow()
    }

    override fun onDestroy() {
        CapturePayloadHolder.clearIfMatches(boundSessionId)
        super.onDestroy()
    }

    private fun closeNow() {
        finish()
        overridePendingTransition(0, 0)
    }

    private fun configureFullscreenWindow() {
        window?.let { win ->
            win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            WindowCompat.setDecorFitsSystemWindows(win, false)
            win.statusBarColor = Color.TRANSPARENT
            win.navigationBarColor = Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                win.isNavigationBarContrastEnforced = false
                win.isStatusBarContrastEnforced = false
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                win.attributes = win.attributes.apply {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }
    }

    companion object {
        const val EXTRA_SESSION_ID = "extra_capture_session_id"
    }
}
