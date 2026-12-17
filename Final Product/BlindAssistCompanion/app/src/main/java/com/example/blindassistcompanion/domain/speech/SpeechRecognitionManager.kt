package com.example.blindassistcompanion.domain.speech

import kotlinx.coroutines.flow.StateFlow
import java.io.File

enum class SpeechEngineSelection(val label: String) {
    AUTO_ROUTED("Auto (Verified EN + Whisper HI/MR)"),
    NATIVE_ANDROID_ONLY("Native Android Only"),
    WHISPER_OFFLINE_ONLY("Whisper Offline Only")
}

enum class SpeechEngineType(val label: String) {
    ANDROID_ON_DEVICE("Android On-Device"),
    WHISPER_OFFLINE("Whisper.cpp Offline"),
    SARVAM_ONLINE("Sarvam Cloud Online")
}

enum class ActiveMicOwner(val label: String) {
    NONE("Idle"),
    ANDROID_NATIVE_STT("Android SpeechRecognizer"),
    LOCAL_PCM_RECORDER("PCM AudioRecorder"),
    TTS_SPEAKING("TextToSpeech Output")
}

enum class NormalAssistantStatus(val label: String) {
    ASSISTANT_READY("Assistant ready"),
    LISTENING("Listening"),
    PROCESSING("Processing"),
    ONLINE_MODE("Online mode"),
    OFFLINE_MODE("Offline mode"),
    ONE_TIME_SETUP_REQUIRED("One-time setup required"),
    FEATURE_UNAVAILABLE("Feature unavailable")
}

class OfflineSetupRequiredException(message: String) : IllegalStateException(message)

class UncertainRecognitionException(
    val rawTranscript: String,
    message: String
) : IllegalStateException(message)

data class HybridSpeechResult(
    val transcript: String,
    val localeTag: String,
    val engineType: SpeechEngineType,
    val providerLabel: String,
    val isOnline: Boolean
)

object SpeechTranscriptValidator {
    private val nonSpeechRegex = Regex("^\\[.*\\]$|^\\(.*\\)$")

    fun containsDevanagari(text: String): Boolean {
        return text.any { ch -> ch in '\u0900'..'\u097F' }
    }

    fun validateForLocale(
        transcript: String,
        locale: SupportedTtsLocale,
        requireDevanagariScript: Boolean
    ): Result<String> {
        val cleaned = transcript.trim()
        if (cleaned.isEmpty() || nonSpeechRegex.matches(cleaned)) {
            return Result.failure(
                UncertainRecognitionException(
                    rawTranscript = cleaned,
                    message = "Speech was empty or non-verbal."
                )
            )
        }
        val expectsDevanagari = locale == SupportedTtsLocale.HI_IN || locale == SupportedTtsLocale.MR_IN
        if (expectsDevanagari && requireDevanagariScript && !containsDevanagari(cleaned)) {
            return Result.failure(
                UncertainRecognitionException(
                    rawTranscript = cleaned,
                    message = "Offline Whisper did not produce ${locale.displayName} Devanagari script (got \"$cleaned\")."
                )
            )
        }
        return Result.success(cleaned)
    }
}

data class SpeechRouteDecision(
    val localeTag: String,
    val whisperLanguage: WhisperSpeechLanguage,
    val engineType: SpeechEngineType,
    val allowed: Boolean,
    val reason: String
)

object SpeechEngineRouter {
    fun resolveRoute(
        selection: SpeechEngineSelection,
        localeTag: String,
        isNativeOnDeviceVerifiedForLocale: Boolean,
        isWhisperModelReady: Boolean
    ): SpeechRouteDecision {
        val lang = WhisperSpeechLanguage.fromLocaleTag(localeTag)
        return when (selection) {
            SpeechEngineSelection.NATIVE_ANDROID_ONLY -> {
                SpeechRouteDecision(
                    localeTag = localeTag,
                    whisperLanguage = lang,
                    engineType = SpeechEngineType.ANDROID_ON_DEVICE,
                    allowed = isNativeOnDeviceVerifiedForLocale,
                    reason = if (isNativeOnDeviceVerifiedForLocale) {
                        "Diagnostic override: native on-device STT for $localeTag."
                    } else {
                        "Native on-device STT is not verified offline for $localeTag; no cloud fallback allowed."
                    }
                )
            }

            SpeechEngineSelection.WHISPER_OFFLINE_ONLY -> {
                SpeechRouteDecision(
                    localeTag = localeTag,
                    whisperLanguage = lang,
                    engineType = SpeechEngineType.WHISPER_OFFLINE,
                    allowed = isWhisperModelReady,
                    reason = if (isWhisperModelReady) {
                        "Diagnostic override: offline Whisper for ${lang.displayName}."
                    } else {
                        "Whisper model is not loaded/verified yet."
                    }
                )
            }

            SpeechEngineSelection.AUTO_ROUTED -> {
                if (lang == WhisperSpeechLanguage.EN && isNativeOnDeviceVerifiedForLocale) {
                    SpeechRouteDecision(
                        localeTag = localeTag,
                        whisperLanguage = lang,
                        engineType = SpeechEngineType.ANDROID_ON_DEVICE,
                        allowed = true,
                        reason = "English verified offline via Android on-device STT."
                    )
                } else {
                    val reason = if (lang == WhisperSpeechLanguage.EN) {
                        if (isWhisperModelReady) {
                            "Native EN offline unverified; routed to offline Whisper fallback."
                        } else {
                            "Native EN offline unverified and Whisper model not loaded yet."
                        }
                    } else {
                        if (isWhisperModelReady) {
                            "${lang.displayName} routed to offline Whisper (native offline unsupported/unreliable)."
                        } else {
                            "${lang.displayName} requires offline Whisper; load a verified model."
                        }
                    }
                    SpeechRouteDecision(
                        localeTag = localeTag,
                        whisperLanguage = lang,
                        engineType = SpeechEngineType.WHISPER_OFFLINE,
                        allowed = isWhisperModelReady,
                        reason = reason
                    )
                }
            }
        }
    }
}

interface WhisperSpeechRecognitionEngine : OfflineSpeechToTextEngine {
    val lifecycleState: StateFlow<WhisperModelLifecycleState>
    val loadedVariant: StateFlow<WhisperModelVariant?>
    val lastResult: StateFlow<WhisperTranscriptionResult?>
    val lastError: StateFlow<String?>
    val isTranscribing: StateFlow<Boolean>
    val nativeSystemInfo: StateFlow<String>

    suspend fun ensureLoaded(variant: WhisperModelVariant = WhisperModelVariant.TINY_Q5_1): Result<Long>
    suspend fun loadSelectedModel(): Result<Long>
    fun unloadModel()
    fun clearLastResult() {}
    suspend fun transcribeWavFile(wavFile: File, language: WhisperSpeechLanguage): Result<WhisperTranscriptionResult>
    suspend fun transcribePcm16(
        samples: ShortArray,
        sampleRateHz: Int,
        language: WhisperSpeechLanguage
    ): Result<WhisperTranscriptionResult>
    fun cancelTranscription()
}

interface SpeechRecognitionManager {
    val engineSelection: StateFlow<SpeechEngineSelection>
    val activeMicOwner: StateFlow<ActiveMicOwner>
    val lastRouteDecision: StateFlow<SpeechRouteDecision>
    val isWhisperOperational: StateFlow<Boolean>
    val isInternetConnected: StateFlow<Boolean>

    fun setEngineSelection(selection: SpeechEngineSelection)
    fun evaluateRoute(localeTag: String, isNativeVerifiedOffline: Boolean): SpeechRouteDecision
    fun refreshConnectivity(): Boolean
    fun isSpeechProviderReady(locale: SupportedTtsLocale): Boolean = true
    suspend fun recognizeSingleUtterance(
        locale: SupportedTtsLocale,
        outputWavFile: File,
        onCaptureStarted: () -> Unit = {}
    ): Result<HybridSpeechResult>
    fun stopActiveRecognition()

    fun acquireMicForNativeStt(): Result<Unit>
    fun releaseNativeStt()
    fun acquireMicForPcmRecorder(): Result<Unit>
    fun releasePcmRecorder()
    fun notifyTtsSpeaking(speaking: Boolean)
    fun canStartTts(): Boolean
}
