package com.example.blindassistcompanion

import android.app.Application
import android.content.ComponentCallbacks2
import com.example.blindassistcompanion.domain.performance.StandaloneDiagnosticLog
import com.example.blindassistcompanion.domain.speech.WhisperSpeechRecognitionEngine
import com.example.blindassistcompanion.domain.vision.LocalObjectDetector
import com.example.blindassistcompanion.domain.vision.OfflineVisualAiEngine
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class BlindAssistApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        StandaloneDiagnosticLog.init(this)
        StandaloneDiagnosticLog.log("APP", "NeuroEdge Application started")
    }

    @Inject
    lateinit var whisperSpeechRecognitionEngine: WhisperSpeechRecognitionEngine

    @Inject
    lateinit var localObjectDetector: LocalObjectDetector

    @Inject
    lateinit var offlineVisualAiEngine: OfflineVisualAiEngine

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!::whisperSpeechRecognitionEngine.isInitialized) return
        val moderatePressure = level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level == ComponentCallbacks2.TRIM_MEMORY_COMPLETE

        if (moderatePressure) {
            if (::offlineVisualAiEngine.isInitialized) {
                offlineVisualAiEngine.unload()
            }
            if (::localObjectDetector.isInitialized) {
                localObjectDetector.unload()
            }
        }
        val criticalPressure = level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level == ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        if (criticalPressure && !whisperSpeechRecognitionEngine.isTranscribing.value) {
            whisperSpeechRecognitionEngine.unloadModel()
        }
    }
}
