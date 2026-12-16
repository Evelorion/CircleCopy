package com.circlecopy.assistant.service

import android.content.Intent
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/**
 * Android 系统源码 VoiceInteractionServiceInfo 强制要求每个 VoiceInteractionService
 * 必须在同一包内关联一个有效的 RecognitionService，否则系统不会激活数字助理会话。
 */
class StubRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        listener?.error(SpeechRecognizer.ERROR_CLIENT)
    }

    override fun onCancel(listener: Callback?) = Unit

    override fun onStopListening(listener: Callback?) {
        listener?.error(SpeechRecognizer.ERROR_CLIENT)
    }
}
