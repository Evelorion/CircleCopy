package com.circlecopy.assistant

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.circlecopy.assistant.service.CircleVoiceInteractionService
import com.circlecopy.assistant.service.NavBarAccessibilityService

/**
 * 方案 A 双保险入口：
 * 当系统通过 Intent.ACTION_ASSIST 或 SEARCH_LONG_PRESS 唤起默认助手时：
 * 1. 若系统已绑定 VoiceInteractionService，立即拉起原生截图+控件树会话；
 * 2. 若系统未走 VoiceInteractionService 但开启了兼容无障碍，走静默截屏取词；
 * 3. 否则打开主页面提示完成默认数字助理配置。
 */
class AssistEntryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overridePendingTransition(0, 0)

        val handled = CircleVoiceInteractionService.triggerAssistSession() ||
            NavBarAccessibilityService.triggerFallbackCapture()

        if (!handled) {
            startActivity(
                Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra("from_unconfigured_assist", true)
                }
            )
        }
        finish()
        overridePendingTransition(0, 0)
    }
}
