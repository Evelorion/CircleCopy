package com.circlecopy.assistant

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.core.view.WindowCompat
import com.circlecopy.assistant.model.CapturePayloadHolder
import com.circlecopy.assistant.ui.CircleOverlayLayout

/**
 * 承载沙盒即时体验 & 无障碍兼容模式的全屏透明圈选页，
 * 底层复用与原生 [com.circlecopy.assistant.service.CircleVoiceSession] 完全相同的 [CircleOverlayLayout]。
 */
class OverlayCaptureActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overridePendingTransition(0, 0)
        configureFullscreenWindow()

        val overlay = CircleOverlayLayout(
            context = this,
            onDismissRequest = { closeNow() }
        )
        setContentView(overlay)

        val screenshot = CapturePayloadHolder.screenshot
        val treeBlocks = CapturePayloadHolder.treeBlocks
        overlay.bindCaptureData(screenshot, treeBlocks)
    }

    override fun onBackPressed() {
        closeNow()
    }

    override fun onDestroy() {
        CapturePayloadHolder.clear()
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
}
