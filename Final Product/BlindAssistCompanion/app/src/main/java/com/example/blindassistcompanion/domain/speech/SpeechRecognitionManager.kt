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
    val isOnline: Boolean,
    val detectedLanguageCode: String = localeTag,
    val detectionConfidence: Float? = null,
    val recognitionLatencyMs: Long = 0L,
    val isUncertain: Boolean = false,
    val uncertaintyReason: String? = null
)

object LanguageDetectionResolver {
    private val nonSpeechRegex = Regex("^\\[.*\\]$|^\\(.*\\)$")
    private val whitespaceRegex = Regex("\\s+")

    private val marathiDistinctMarkers = listOf(
        "माझ्या", "माझ", "आहे", "आहेत", "सांगा", "थांबा", "सुरू", "मदत",
        "वाचा", "कॅमेरा", "कॅमेऱ्याची", "चष्मा", "चष्म्याची", "घरी", "पुन्हा",
        "आणीबाणी", "स्थिती", "रंग", "कोण", "काय आहे"
    )
    private val hindiDistinctMarkers = listOf(
        "मेरे", "मेरा", "मेरी", "है", "हैं", "बताओ", "रुकें", "बंद", "शुरू",
        "मदद", "पढ़ो", "कैमरा", "कैमरे", "चश्मा", "चश्मे", "घर", "दोहराएं",
        "आपातकालीन", "स्थिति", "कहाँ", "क्या है", "करो"
    )

    private val romanizedMarathiCues = listOf(
        "mazya", "majhya", "samor", "kay aahe", "kay lihile", "vach", "vacha",
        "ghari", "madat", "aanibani", "aajubajula", "kon aahe", "kuthay", "sang", "sanga"
    )
    private val romanizedHindiCues = listOf(
        "mere samne", "samne kya", "kya hai", "padho", "batao", "madad", "ghar chalo",
        "aaspas", "kaun hai", "likha hai", "rang kya", "dikh raha"
    )

    fun resolveUtteranceLocale(
        transcript: String,
        providerDetectedLanguage: String?,
        previousLocale: SupportedTtsLocale,
        providerConfidence: Float? = null
    ): Pair<SupportedTtsLocale, String> {
        val cleaned = transcript.trim()
        val rawCode = providerDetectedLanguage?.trim()?.lowercase().orEmpty()
        val lower = cleaned.lowercase()
        val hasDevanagari = cleaned.any { it in '\u0900'..'\u097F' }
        val hasLatinLetters = cleaned.any { it in 'a'..'z' || it in 'A'..'Z' }
        val wordCount = cleaned.split(whitespaceRegex).count { it.isNotBlank() }

        // Very short or empty noise should stay in the previous conversational language
        if (cleaned.isBlank() || nonSpeechRegex.matches(cleaned)) {
            return previousLocale to (rawCode.ifBlank { previousLocale.tag })
        }

        if (hasDevanagari) {
            // Never distinguish Hindi vs Marathi solely by Devanagari characters: combine explicit cues & provider ID
            val isMarathiScriptCue = marathiDistinctMarkers.any { cleaned.contains(it) }
            val isHindiScriptCue = hindiDistinctMarkers.any { cleaned.contains(it) }
            val resolved = when {
                rawCode.startsWith("mr") && !isHindiScriptCue -> SupportedTtsLocale.MR_IN
                isMarathiScriptCue && !isHindiScriptCue -> SupportedTtsLocale.MR_IN
                isHindiScriptCue && !isMarathiScriptCue -> SupportedTtsLocale.HI_IN
                rawCode.startsWith("mr") -> SupportedTtsLocale.MR_IN
                rawCode.startsWith("hi") -> SupportedTtsLocale.HI_IN
                previousLocale == SupportedTtsLocale.MR_IN || previousLocale == SupportedTtsLocale.HI_IN -> previousLocale
                else -> SupportedTtsLocale.HI_IN
            }
            val code = rawCode.ifBlank {
                if (resolved == SupportedTtsLocale.MR_IN) "mr" else "hi"
            }
            return resolved to code
        }

        // Preserve Romanized Marathi/Hindi or explicit high-confidence non-English provider detections
        if (hasLatinLetters) {
            val hasRomanMarathi = romanizedMarathiCues.any { lower.contains(it) }
            val hasRomanHindi = romanizedHindiCues.any { lower.contains(it) }
            if (hasRomanMarathi && !hasRomanHindi) {
                return SupportedTtsLocale.MR_IN to "mr-IN"
            }
            if (hasRomanHindi && !hasRomanMarathi) {
                return SupportedTtsLocale.HI_IN to "hi-IN"
            }
            if (wordCount <= 1 && rawCode.isBlank() && (cleaned.equals("ok", true) || cleaned.equals("yes", true) || cleaned.equals("no", true))) {
                return previousLocale to previousLocale.tag
            }
            if ((providerConfidence ?: 0f) >= 0.65f) {
                if (rawCode.startsWith("hi")) return SupportedTtsLocale.HI_IN to rawCode
                if (rawCode.startsWith("mr")) return SupportedTtsLocale.MR_IN to rawCode
            }
            val code = if (rawCode.startsWith("en") || rawCode.isBlank()) (rawCode.ifBlank { "en" }) else "en"
            return SupportedTtsLocale.EN_IN to code
        }

        return ExtensibleLanguageRegistry.resolveBcp47ToTtsLocale(rawCode, previousLocale) to
            (rawCode.ifBlank { previousLocale.tag })
    }
}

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

    fun validateAutomaticTranscript(transcript: String): Result<String> {
        val cleaned = transcript.trim()
        if (cleaned.isEmpty() || nonSpeechRegex.matches(cleaned)) {
            return Result.failure(
                UncertainRecognitionException(
                    rawTranscript = cleaned,
                    message = "Speech was empty or non-verbal."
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
    fun isSpeechProviderReady(locale: SupportedTtsLocale, autoDetectLanguage: Boolean = true): Boolean = true
    suspend fun recognizeSingleUtterance(
        locale: SupportedTtsLocale,
        outputWavFile: File,
        onCaptureStarted: () -> Unit = {},
        onProcessingStarted: () -> Unit = {},
        autoDetectLanguage: Boolean = false
    ): Result<HybridSpeechResult>

    /**
     * Lightweight full-duplex barge-in monitor while TTS is speaking.
     * Returns null if TTS completes normally without user speech interruption, or returns
     * the newly captured + recognized utterance if user interrupted cleanly.
     */
    suspend fun captureAndRecognizeDuringPlayback(
        locale: SupportedTtsLocale,
        outputWavFile: File,
        isTtsStillSpeaking: () -> Boolean,
        isBluetoothAudioConnected: Boolean,
        onBargeInDetected: () -> Unit,
        onProcessingStarted: () -> Unit = {},
        autoDetectLanguage: Boolean = true
    ): Result<HybridSpeechResult?> = Result.success(null)

    fun stopActiveRecognition()

    fun acquireMicForNativeStt(): Result<Unit>
    fun releaseNativeStt()
    fun acquireMicForPcmRecorder(): Result<Unit>
    fun releasePcmRecorder()
    fun notifyTtsSpeaking(speaking: Boolean)
    fun canStartTts(): Boolean
}
