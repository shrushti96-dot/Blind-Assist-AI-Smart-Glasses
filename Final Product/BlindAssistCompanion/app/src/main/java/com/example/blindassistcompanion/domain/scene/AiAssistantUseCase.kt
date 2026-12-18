package com.example.blindassistcompanion.domain.scene

import android.content.Context
import com.example.blindassistcompanion.domain.cloud.CloudGateDecision
import com.example.blindassistcompanion.domain.cloud.CloudGovernancePolicy
import com.example.blindassistcompanion.domain.cloud.CloudUsageRepository
import com.example.blindassistcompanion.domain.repository.CameraRepository
import com.example.blindassistcompanion.domain.repository.GenerativeAiRepository
import com.example.blindassistcompanion.domain.repository.TtsPreferencesRepository
import com.example.blindassistcompanion.domain.repository.TtsRepository
import com.example.blindassistcompanion.domain.repository.WhisperModelManager
import com.example.blindassistcompanion.domain.speech.OfflineSetupRequiredException
import com.example.blindassistcompanion.domain.speech.SpeechRecognitionManager
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.UncertainRecognitionException
import com.example.blindassistcompanion.domain.speech.WhisperModelVariant
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.io.File
import javax.inject.Inject

class AiAssistantUseCase(
    private val cacheDirProvider: () -> File,
    private val cameraRepository: CameraRepository,
    private val generativeAiRepository: GenerativeAiRepository,
    private val ttsRepository: TtsRepository,
    private val ttsPreferencesRepository: TtsPreferencesRepository,
    private val speechRecognitionManager: SpeechRecognitionManager,
    private val whisperModelManager: WhisperModelManager,
    private val cloudUsageRepository: CloudUsageRepository? = null
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        cameraRepository: CameraRepository,
        generativeAiRepository: GenerativeAiRepository,
        ttsRepository: TtsRepository,
        ttsPreferencesRepository: TtsPreferencesRepository,
        speechRecognitionManager: SpeechRecognitionManager,
        whisperModelManager: WhisperModelManager,
        cloudUsageRepository: CloudUsageRepository
    ) : this(
        cacheDirProvider = { context.cacheDir },
        cameraRepository = cameraRepository,
        generativeAiRepository = generativeAiRepository,
        ttsRepository = ttsRepository,
        ttsPreferencesRepository = ttsPreferencesRepository,
        speechRecognitionManager = speechRecognitionManager,
        whisperModelManager = whisperModelManager,
        cloudUsageRepository = cloudUsageRepository
    )

    operator fun invoke(): Flow<SceneDescriptionState> = flow {
        val locale = ttsPreferencesRepository.preferences.value.preferredLocale

        try {
            val isOnlineNow = speechRecognitionManager.refreshConnectivity()
            val hasOfflineWhisper = whisperModelManager.hasVerifiedModel(WhisperModelVariant.TINY_Q5_1)

            // Early friendly prompt only if offline and Whisper isn't set up (and EN native isn't guaranteed)
            if (!isOnlineNow && !hasOfflineWhisper && locale != SupportedTtsLocale.EN_IN) {
                val setupMsg = localizedSetupMessage(locale)
                speakSafely(setupMsg, locale.tag)
                emit(SceneDescriptionState.Error(setupMsg))
                return@flow
            }

            // Speak "Listening" cue BEFORE starting mic capture so assistant does not transcribe itself.
            speakSafely(localizedListeningCue(locale), locale.tag)
            emit(SceneDescriptionState.Listening)

            val wavFile = File(cacheDirProvider(), "assistant_question_pcm16.wav")
            val speechResult = speechRecognitionManager.recognizeSingleUtterance(locale, wavFile)
            if (speechResult.isFailure) {
                val err = speechResult.exceptionOrNull()
                val msg = when (err) {
                    is OfflineSetupRequiredException -> localizedSetupMessage(locale)
                    is UncertainRecognitionException -> localizedUncertainRetryMessage(locale, err.rawTranscript)
                    is InterruptedException -> localizedCancelledMessage(locale)
                    else -> localizedSpeechErrorMessage(locale, err?.message)
                }
                speakSafely(msg, locale.tag)
                emit(SceneDescriptionState.Error(msg))
                return@flow
            }

            val recognized = speechResult.getOrThrow()
            val transcriptText = recognized.transcript
            emit(SceneDescriptionState.AnalyzingScene)

            val frameResult = cameraRepository.captureLatestFrame()
            val imageBytes = frameResult.getOrNull()?.imageBytes ?: ByteArray(0)
            val cameraConnected = imageBytes.isNotEmpty()

            val onlineForVisualAi = speechRecognitionManager.refreshConnectivity()
            val responseText: String = if (onlineForVisualAi && generativeAiRepository.isConfigured) {
                val fingerprint = CloudGovernancePolicy.fingerprintBytes(imageBytes, transcriptText)
                val gate = cloudUsageRepository?.tryBeginGeminiVision(fingerprint) ?: CloudGateDecision.Allowed
                if (gate is CloudGateDecision.Denied) {
                    localizedOfflineVisualLimitation(locale, transcriptText, cameraConnected)
                } else {
                    val languageName = when (locale) {
                        SupportedTtsLocale.HI_IN -> "Hindi"
                        SupportedTtsLocale.MR_IN -> "Marathi"
                        SupportedTtsLocale.EN_IN -> "English"
                    }
                    val promptForGemini = """
                        You are an assistive AI for a visually impaired person. Answer the user's question concisely using the attached camera image if provided.

                        The user asked: "$transcriptText"
                        The user's language is: $languageName

                        CRITICAL RULES:
                        1. You MUST formulate your entire response in $languageName. Do not use any other language.
                        2. Keep it EXTREMELY short (maximum 2 sentences).
                        3. Prioritize obstacles, people, vehicles, doors, stairs, crossings, and entrances.
                        4. If no camera image is available, answer honestly without inventing visual observations.
                    """.trimIndent()

                    val aiRes = generativeAiRepository.askAssistant(imageBytes, promptForGemini)
                    if (aiRes.isSuccess) {
                        cloudUsageRepository?.recordGeminiSuccess()
                        aiRes.getOrThrow()
                    } else {
                        val err = aiRes.exceptionOrNull()
                        cloudUsageRepository?.recordGeminiFailure(null, err?.message)
                        val errMsg = err?.localizedMessage ?: ""
                        if (errMsg.contains("quota", ignoreCase = true) || errMsg.contains("429")) {
                            "Cloud AI quota reached. Heard (${recognized.providerLabel}): \"$transcriptText\"."
                        } else {
                            localizedOfflineVisualLimitation(locale, transcriptText, cameraConnected)
                        }
                    }
                }
            } else {
                // Honest offline response: never fabricates camera scene descriptions.
                localizedOfflineVisualLimitation(locale, transcriptText, cameraConnected)
            }

            emit(SceneDescriptionState.Speaking)
            speakSafely(responseText, locale.tag)
            emit(SceneDescriptionState.Success(responseText))
        } catch (ce: CancellationException) {
            speechRecognitionManager.stopActiveRecognition()
            ttsRepository.stop()
            speechRecognitionManager.notifyTtsSpeaking(false)
            throw ce
        } catch (t: Throwable) {
            val msg = localizedSpeechErrorMessage(locale, t.localizedMessage)
            speakSafely(msg, locale.tag)
            emit(SceneDescriptionState.Error(msg))
        }
    }

    fun cancelActiveInteraction() {
        speechRecognitionManager.stopActiveRecognition()
        ttsRepository.stop()
        speechRecognitionManager.notifyTtsSpeaking(false)
    }

    private suspend fun speakSafely(text: String, localeTag: String) {
        speechRecognitionManager.notifyTtsSpeaking(true)
        try {
            ttsRepository.speakAndAwait(text, localeTag)
        } finally {
            speechRecognitionManager.notifyTtsSpeaking(false)
        }
    }

    private fun localizedListeningCue(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "Listening."
        SupportedTtsLocale.HI_IN -> "सुन रहा हूँ।"
        SupportedTtsLocale.MR_IN -> "ऐकत आहे."
    }

    private fun localizedCancelledMessage(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "Cancelled."
        SupportedTtsLocale.HI_IN -> "रद्द किया गया।"
        SupportedTtsLocale.MR_IN -> "रद्द केले."
    }

    private fun localizedSetupMessage(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "One-time offline speech setup required."
        SupportedTtsLocale.HI_IN -> "एक बार का ऑफलाइन स्पीच सेटअप आवश्यक है।"
        SupportedTtsLocale.MR_IN -> "एकदाच ऑफलाइन स्पीच सेटअप आवश्यक आहे."
    }

    private fun localizedUncertainRetryMessage(locale: SupportedTtsLocale, rawTranscript: String): String =
        when (locale) {
            SupportedTtsLocale.EN_IN -> "Could not recognize speech clearly. Please tap the mic and try again."
            SupportedTtsLocale.HI_IN ->
                "ऑफलाइन हिंदी स्पष्ट रूप से समझ में नहीं आई${if (rawTranscript.isNotBlank()) " (मिला: \"$rawTranscript\")" else ""}। कृपया दोबारा बोलें या ऑनलाइन मोड का उपयोग करें।"
            SupportedTtsLocale.MR_IN ->
                "ऑफलाइन मराठी स्पष्टपणे ओळखता आली नाही${if (rawTranscript.isNotBlank()) " (मिळाले: \"$rawTranscript\")" else ""}. कृपया पुन्हा प्रयत्न करा किंवा ऑनलाइन मोड वापरा."
        }

    private fun localizedSpeechErrorMessage(locale: SupportedTtsLocale, detail: String?): String {
        val base = when (locale) {
            SupportedTtsLocale.EN_IN -> "Could not recognize speech."
            SupportedTtsLocale.HI_IN -> "आवाज समझ में नहीं आई।"
            SupportedTtsLocale.MR_IN -> "आवाज ओळखता आला नाही."
        }
        return if (!detail.isNullOrBlank()) "$base $detail" else base
    }

    private fun localizedOfflineVisualLimitation(
        locale: SupportedTtsLocale,
        transcript: String,
        cameraConnected: Boolean
    ): String = when (locale) {
        SupportedTtsLocale.EN_IN -> {
            val camNote = if (cameraConnected) "" else " Camera is disconnected."
            "Heard: \"$transcript\".$camNote Offline visual AI is not integrated yet."
        }
        SupportedTtsLocale.HI_IN -> {
            val camNote = if (cameraConnected) "" else " कैमरा डिस्कनेक्ट है।"
            "सुना गया: \"$transcript\"।$camNote ऑफलाइन विजुअल एआई अभी एकीकृत नहीं है।"
        }
        SupportedTtsLocale.MR_IN -> {
            val camNote = if (cameraConnected) "" else " कॅमेरा डिस्कनेक्ट आहे."
            "ऐकले: \"$transcript\".$camNote ऑफलाइन व्हिज्युअल एआय अद्याप जोडलेले नाही."
        }
    }
}
