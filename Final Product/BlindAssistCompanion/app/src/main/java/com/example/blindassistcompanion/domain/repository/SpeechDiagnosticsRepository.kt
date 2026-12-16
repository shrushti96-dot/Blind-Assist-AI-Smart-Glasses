package com.example.blindassistcompanion.domain.repository

import com.example.blindassistcompanion.domain.speech.BluetoothAudioInspection
import com.example.blindassistcompanion.domain.speech.LocaleSpeechCheck
import com.example.blindassistcompanion.domain.speech.RecognitionPhase
import com.example.blindassistcompanion.domain.speech.TtsLocaleTestResult
import com.example.blindassistcompanion.domain.speech.TtsVoiceInfo
import kotlinx.coroutines.flow.StateFlow

interface SpeechDiagnosticsRepository {
    val isRecognitionServiceAvailable: StateFlow<Boolean>
    val isOnDeviceRecognitionAvailable: StateFlow<Boolean>
    val microphonePermissionGranted: StateFlow<Boolean>
    val recognitionPhase: StateFlow<RecognitionPhase>
    val localeChecks: StateFlow<Map<String, LocaleSpeechCheck>>
    val isListeningOffline: StateFlow<Boolean>
    val activeListeningLocale: StateFlow<String?>
    val lastTranscript: StateFlow<String?>
    val lastRecognitionLatencyMs: StateFlow<Long?>
    val lastRecognitionErrorCode: StateFlow<Int?>
    val lastRecognitionErrorMessage: StateFlow<String?>
    val callbackSequence: StateFlow<List<String>>

    val isTtsReady: StateFlow<Boolean>
    val installedTtsVoices: StateFlow<List<TtsVoiceInfo>>
    val ttsLocaleResults: StateFlow<Map<String, TtsLocaleTestResult>>
    val bluetoothAudioInspection: StateFlow<BluetoothAudioInspection>

    fun refreshEnvironmentStatus()
    fun checkAllOnDeviceLocaleSupport()
    fun checkOnDeviceLocaleSupport(localeTag: String)
    fun startOfflineRecognitionTest(localeTag: String)
    fun stopOfflineRecognitionTest()

    fun refreshTtsVoices()
    fun testOfflineTtsSynthesis(localeTag: String, customText: String? = null)
    fun stopTts()
    fun release()
}
