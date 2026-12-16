package com.example.blindassistcompanion.domain.speech

import kotlinx.coroutines.flow.StateFlow

enum class PcmRecorderState {
    IDLE,
    RECORDING,
    SAVED,
    ERROR
}

data class PcmRecordingResult(
    val filePath: String,
    val sampleRateHz: Int,
    val channelCount: Int,
    val bitsPerSample: Int,
    val durationMs: Long,
    val sampleCount: Int,
    val peakAmplitude: Int
)

enum class SpeechEngineStatus {
    NOT_INTEGRATED,
    INITIALIZING,
    READY,
    ERROR
}

/**
 * Integration boundary for future offline Whisper speech-to-text inference.
 * Receives 16 kHz mono 16-bit PCM samples captured locally without Google Speech Services.
 */
interface OfflineSpeechToTextEngine {
    val engineName: String
    val status: StateFlow<SpeechEngineStatus>
    val statusDescription: String
    suspend fun transcribePcm16(samples: ShortArray, sampleRateHz: Int): Result<String>
}

enum class RecognitionPhase(val label: String) {
    READY("Ready"),
    CHECKING_SUPPORT("Checking support"),
    LISTENING("Listening"),
    PROCESSING("Processing"),
    TRANSCRIPT_RECEIVED("Transcript received"),
    LANGUAGE_UNAVAILABLE("Language unavailable"),
    RECOGNITION_FAILED("Recognition failed")
}

data class LocaleSpeechCheck(
    val localeTag: String,
    val displayName: String,
    val isChecking: Boolean = false,
    val isOnDeviceSupported: Boolean? = null,
    val timedOut: Boolean = false,
    val installedLanguages: List<String> = emptyList(),
    val supportedLanguages: List<String> = emptyList(),
    val errorCode: Int? = null,
    val errorMessage: String? = null
)

data class TtsVoiceInfo(
    val name: String,
    val localeTag: String,
    val requiresNetwork: Boolean,
    val isInstalled: Boolean,
    val quality: Int,
    val latency: Int
)

data class TtsLocaleTestResult(
    val localeTag: String,
    val displayName: String,
    val languageAvailabilityCode: Int? = null,
    val languageAvailabilityLabel: String = "Not checked",
    val offlineVoiceAvailable: Boolean = false,
    val selectedVoiceName: String? = null,
    val lastSynthesisStatus: String = "Not tested",
    val lastErrorCode: Int? = null
)

data class BluetoothAudioInspection(
    val bluetoothPermissionGranted: Boolean = false,
    val connectedAudioOutputs: List<String> = emptyList(),
    val connectedAudioInputs: List<String> = emptyList(),
    val routingNote: String = "Bluetooth SCO mic routing preserved but unverified until tested with physical glasses."
)
