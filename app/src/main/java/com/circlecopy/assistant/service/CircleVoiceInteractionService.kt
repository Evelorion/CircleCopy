package com.circlecopy.assistant.service

import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import com.circlecopy.assistant.engine.OfflineOcrEngine

/**
 * 方案 A 核心入口：系统级默认数字助理服务。
 * 当用户在系统「默认数字助理应用」中选择“即圈即复”后，
 * 长按手机底部小白条（或底角斜上滑 / 长按电源键0.5秒，视系统导航设置而定）即可原生拉起会话。
 */
class CircleVoiceInteractionService : VoiceInteractionService() {

    override fun onReady() {
        super.onReady()
        activeInstance = this
        OfflineOcrEngine.prewarmAsync(this)
    }

    override fun onShutdown() {
        if (activeInstance === this) {
            activeInstance = null
        }
        super.onShutdown()
    }

    companion object {
        @Volatile
        private var activeInstance: CircleVoiceInteractionService? = null

        val isServiceReady: Boolean
            get() = activeInstance != null

        fun triggerAssistSession(): Boolean {
            val service = activeInstance ?: return false
            return try {
                service.showSession(
                    Bundle(),
                    VoiceInteractionSession.SHOW_WITH_ASSIST or
                        VoiceInteractionSession.SHOW_WITH_SCREENSHOT
                )
                true
            } catch (_: Throwable) {
                false
            }
        }
    }
}
