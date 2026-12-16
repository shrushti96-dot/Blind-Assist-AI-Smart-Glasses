package com.example.blindassistcompanion

import android.app.Application
import android.content.ComponentCallbacks2
import com.example.blindassistcompanion.domain.speech.WhisperSpeechRecognitionEngine
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class BlindAssistApplication : Application() {

    @Inject
    lateinit var whisperSpeechRecognitionEngine: WhisperSpeechRecognitionEngine

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!::whisperSpeechRecognitionEngine.isInitialized) return
        val shouldUnload = level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level == ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        if (shouldUnload && !whisperSpeechRecognitionEngine.isTranscribing.value) {
            whisperSpeechRecognitionEngine.unloadModel()
        }
    }
}
