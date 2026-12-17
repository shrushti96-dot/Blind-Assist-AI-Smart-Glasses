package com.example.blindassistcompanion.domain.assistant

import android.util.Log
import com.example.blindassistcompanion.domain.audio.AudioArbitrator
import com.example.blindassistcompanion.domain.audio.AudioPriority
import com.example.blindassistcompanion.domain.audio.HapticCue
import com.example.blindassistcompanion.domain.hardware.BluetoothControlHandler
import com.example.blindassistcompanion.domain.hardware.GlassesConnectionState
import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.repository.CameraRepository
import com.example.blindassistcompanion.domain.repository.GenerativeAiRepository
import com.example.blindassistcompanion.domain.repository.TtsPreferencesRepository
import com.example.blindassistcompanion.domain.repository.WhisperModelManager
import com.example.blindassistcompanion.domain.speech.OfflineSetupRequiredException
import com.example.blindassistcompanion.domain.speech.SpeechRecognitionManager
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.UncertainRecognitionException
import com.example.blindassistcompanion.domain.speech.VoiceCommandIntent
import com.example.blindassistcompanion.domain.speech.VoiceCommandRouter
import com.example.blindassistcompanion.domain.speech.WarningTemplateKey
import com.example.blindassistcompanion.domain.speech.WarningTemplates
import com.example.blindassistcompanion.domain.speech.WhisperModelVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

enum class AssistantSessionState(val label: String) {
    IDLE("Idle"),
    READY("Assistant ready"),
    LISTENING("Listening"),
    PROCESSING("Processing"),
    SPEAKING("Speaking"),
    ERROR("Error"),
    STOPPED("Stopped")
}

object LocalizedAssistiveMessages {
    fun assistantReady(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "Assistant ready."
        SupportedTtsLocale.HI_IN -> "असिस्टेंट तैयार है।"
        SupportedTtsLocale.MR_IN -> "असिस्टंट तयार आहे."
    }

    fun listening(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "Listening."
        SupportedTtsLocale.HI_IN -> "सुन रहा हूँ।"
        SupportedTtsLocale.MR_IN -> "ऐकत आहे."
    }

    fun processingDelayed(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "Processing your request."
        SupportedTtsLocale.HI_IN -> "आपके अनुरोध पर काम हो रहा है।"
        SupportedTtsLocale.MR_IN -> "तुमच्या विनंतीवर प्रक्रिया सुरू आहे."
    }

    fun stopped(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "Stopped listening."
        SupportedTtsLocale.HI_IN -> "सुनना बंद किया गया।"
        SupportedTtsLocale.MR_IN -> "ऐकणे थांबवले आहे."
    }

    fun speechNotUnderstood(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "Speech not understood. Please speak clearly and try again."
        SupportedTtsLocale.HI_IN -> "आवाज स्पष्ट समझ नहीं आई। कृपया फिर से बोलें या ऑनलाइन मोड आजमाएं।"
        SupportedTtsLocale.MR_IN -> "आवाज स्पष्ट समजला नाही. कृपया पुन्हा प्रयत्न करा किंवा ऑनलाइन मोड वापरा."
    }

    fun offlineFeatureUnavailable(locale: SupportedTtsLocale, featureName: String): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "$featureName is not available offline yet."
        SupportedTtsLocale.HI_IN -> "$featureName अभी ऑफलाइन उपलब्ध नहीं है।"
        SupportedTtsLocale.MR_IN -> "$featureName अद्याप ऑफलाइन उपलब्ध नाही."
    }

    fun obstacleDetectorNotOperational(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "Obstacle detection is not operational yet. Local camera detector is pending integration."
        SupportedTtsLocale.HI_IN -> "बाधा चेतावनी अभी चालू नहीं है। स्थानीय कैमरा डिटेक्टर अभी एकीकृत नहीं हुआ है।"
        SupportedTtsLocale.MR_IN -> "अडथळा सूचना अद्याप सुरू नाही. स्थानिक कॅमेरा डिटेक्टर जोडणे बाकी आहे."
    }

    fun readTextNotIntegrated(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "Offline text reading is not integrated yet."
        SupportedTtsLocale.HI_IN -> "ऑफलाइन टेक्स्ट रीडिंग अभी एकीकृत नहीं है।"
        SupportedTtsLocale.MR_IN -> "ऑफलाइन मजकूर वाचन अद्याप जोडलेले नाही."
    }

    fun emergencyConfirmationPrompt(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "Emergency help requested. Tap Confirm SOS or open Emergency SOS to alert contacts."
        SupportedTtsLocale.HI_IN -> "आपातकालीन मदद का अनुरोध मिला। संपर्क अलर्ट भेजने के लिए इमरजेंसी एसओएस की पुष्टि करें।"
        SupportedTtsLocale.MR_IN -> "आपत्कालीन मदतीची विनंती आली आहे. संदेश पाठवण्यासाठी कृपया एसओएसची पुष्टी करा."
    }

    fun emergencyCancelled(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "Emergency cancelled."
        SupportedTtsLocale.HI_IN -> "आपातकालीन अनुरोध रद्द किया गया।"
        SupportedTtsLocale.MR_IN -> "आपत्कालीन विनंती रद्द केली आहे."
    }

    fun helpCommands(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "You can say: describe surroundings, device status, battery status, read text, repeat, stop speaking, switch to Hindi, switch to Marathi, or emergency help."
        SupportedTtsLocale.HI_IN -> "आप कह सकते हैं: मेरे सामने क्या है, डिवाइस स्टेटस, बैटरी स्टेटस, टेक्स्ट पढ़ो, दोहराएं, बोलना बंद, अंग्रेजी या मराठी भाषा, या आपातकालीन मदद।"
        SupportedTtsLocale.MR_IN -> "तुम्ही म्हणू शकता: माझ्यासमोर काय आहे, उपकरण स्थिती, बॅटरी, मजकूर वाचा, पुन्हा सांगा, थांबा, हिंदी किंवा इंग्रजी भाषा, किंवा आपत्कालीन मदत."
    }
}

@Singleton
class AssistantSessionStateMachine(
    private val cacheDirProvider: () -> File,
    private val speechRecognitionManager: SpeechRecognitionManager,
    private val audioArbitrator: AudioArbitrator,
    private val ttsPreferencesRepository: TtsPreferencesRepository,
    private val cameraRepository: CameraRepository,
    private val generativeAiRepository: GenerativeAiRepository,
    private val whisperModelManager: WhisperModelManager,
    private val bluetoothControlHandler: BluetoothControlHandler?
) {
    @Inject
    constructor(
        @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context,
        speechRecognitionManager: SpeechRecognitionManager,
        audioArbitrator: AudioArbitrator,
        ttsPreferencesRepository: TtsPreferencesRepository,
        cameraRepository: CameraRepository,
        generativeAiRepository: GenerativeAiRepository,
        whisperModelManager: WhisperModelManager,
        bluetoothControlHandler: BluetoothControlHandler
    ) : this(
        cacheDirProvider = { context.cacheDir },
        speechRecognitionManager = speechRecognitionManager,
        audioArbitrator = audioArbitrator,
        ttsPreferencesRepository = ttsPreferencesRepository,
        cameraRepository = cameraRepository,
        generativeAiRepository = generativeAiRepository,
        whisperModelManager = whisperModelManager,
        bluetoothControlHandler = bluetoothControlHandler
    )

    companion object {
        private const val TAG = "NeuroEdgeAssistant"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sessionLock = Any()
    private var activeJob: Job? = null

    private val _state = MutableStateFlow(
        if (speechRecognitionManager.isSpeechProviderReady(ttsPreferencesRepository.preferences.value.preferredLocale)) {
            AssistantSessionState.READY
        } else {
            AssistantSessionState.IDLE
        }
    )
    val state: StateFlow<AssistantSessionState> = _state.asStateFlow()

    private val _statusText = MutableStateFlow(
        if (_state.value == AssistantSessionState.READY) "Ready to assist" else "Speech setup required"
    )
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private val _lastTranscript = MutableStateFlow<String?>(null)
    val lastTranscript: StateFlow<String?> = _lastTranscript.asStateFlow()

    private val _lastResponseText = MutableStateFlow<String?>(null)
    val lastResponseText: StateFlow<String?> = _lastResponseText.asStateFlow()

    private val _conversationMode = MutableStateFlow(false)
    val conversationMode: StateFlow<Boolean> = _conversationMode.asStateFlow()

    private val _pendingEmergencyConfirmation = MutableStateFlow(false)
    val pendingEmergencyConfirmation: StateFlow<Boolean> = _pendingEmergencyConfirmation.asStateFlow()

    fun setConversationMode(enabled: Boolean) {
        _conversationMode.value = enabled
    }

    fun dismissEmergencyConfirmation() {
        _pendingEmergencyConfirmation.value = false
        val locale = ttsPreferencesRepository.preferences.value.preferredLocale
        audioArbitrator.announce(
            AudioPriority.EMERGENCY,
            LocalizedAssistiveMessages.emergencyCancelled(locale),
            locale,
            HapticCue.STOPPED
        )
    }

    fun refreshReadiness() {
        val cur = _state.value
        if (cur == AssistantSessionState.LISTENING ||
            cur == AssistantSessionState.PROCESSING ||
            cur == AssistantSessionState.SPEAKING
        ) {
            return
        }
        val locale = ttsPreferencesRepository.preferences.value.preferredLocale
        val ready = speechRecognitionManager.isSpeechProviderReady(locale)
        _state.value = if (ready) AssistantSessionState.READY else AssistantSessionState.IDLE
        _statusText.value = if (ready) "Ready to assist" else "Speech setup required"
    }

    fun startOrToggleSession(onRequestOpenDeviceStatus: () -> Unit = {}) {
        synchronized(sessionLock) {
            if (_state.value == AssistantSessionState.LISTENING ||
                _state.value == AssistantSessionState.PROCESSING ||
                _state.value == AssistantSessionState.SPEAKING
            ) {
                runCatching { Log.d(TAG, "Assistant session stopped by toggle from state=${_state.value}") }
                stopSession()
                return
            }
        }

        val locale = ttsPreferencesRepository.preferences.value.preferredLocale
        val providerReady = speechRecognitionManager.isSpeechProviderReady(locale)
        if (!providerReady) {
            val msg = LocalizedAssistiveMessages.offlineFeatureUnavailable(locale, "Speech recognition")
            runCatching { Log.w(TAG, "Blocked assistant start: no ready speech provider for ${locale.tag}") }
            _state.value = AssistantSessionState.ERROR
            _statusText.value = msg
            audioArbitrator.announce(AudioPriority.ASSISTANT_RESPONSE, msg, locale, HapticCue.ATTENTION)
            return
        }

        runCatching { Log.d(TAG, "Starting assistant session locale=${locale.tag}") }
        _state.value = AssistantSessionState.PROCESSING
        _statusText.value = LocalizedAssistiveMessages.listening(locale)
        bluetoothControlHandler?.startAssistiveMediaSession()
        activeJob = scope.launch {
            runAssistiveLoop(onRequestOpenDeviceStatus)
        }
    }

    fun stopSession() {
        activeJob?.cancel()
        activeJob = null
        speechRecognitionManager.stopActiveRecognition()
        audioArbitrator.interruptAndClear()
        bluetoothControlHandler?.stopAssistiveMediaSession()
        _state.value = AssistantSessionState.STOPPED
        val locale = ttsPreferencesRepository.preferences.value.preferredLocale
        _statusText.value = LocalizedAssistiveMessages.stopped(locale)
    }

    fun announceDeviceStatus(speakAloud: Boolean = true): String {
        val locale = ttsPreferencesRepository.preferences.value.preferredLocale
        val camConnected = cameraRepository.connectionState.value is CameraConnectionState.Connected
        val glassesConnected = bluetoothControlHandler?.glassesState?.value == GlassesConnectionState.CONNECTED

        val summary = when (locale) {
            SupportedTtsLocale.EN_IN -> buildString {
                append(if (camConnected) "Camera connected. " else "Camera disconnected. ")
                append(if (glassesConnected) "Bluetooth glasses connected." else "Bluetooth glasses disconnected.")
            }
            SupportedTtsLocale.HI_IN -> buildString {
                append(if (camConnected) "कैमरा जुड़ा है। " else "कैमरा डिस्कनेक्ट है। ")
                append(if (glassesConnected) "ब्लूटूथ चश्मा जुड़ा है।" else "ब्लूटूथ चश्मा डिस्कनेक्ट है।")
            }
            SupportedTtsLocale.MR_IN -> buildString {
                append(if (camConnected) "कॅमेरा जोडलेला आहे. " else "कॅमेरा डिस्कनेक्ट आहे. ")
                append(if (glassesConnected) "ब्लूटूथ चष्मा जोडलेला आहे." else "ब्लूटूथ चष्मा डिस्कनेक्ट आहे.")
            }
        }
        _lastResponseText.value = summary
        _statusText.value = summary
        if (speakAloud) {
            audioArbitrator.announce(AudioPriority.DEVICE_FAILURE, summary, locale, HapticCue.ATTENTION)
        }
        return summary
    }

    fun announceObstacleAlertsAvailability() {
        val locale = ttsPreferencesRepository.preferences.value.preferredLocale
        val msg = LocalizedAssistiveMessages.obstacleDetectorNotOperational(locale)
        _lastResponseText.value = msg
        _statusText.value = msg
        audioArbitrator.announce(AudioPriority.ASSISTANT_RESPONSE, msg, locale, HapticCue.ATTENTION)
    }

    fun announceReadTextAvailability() {
        val locale = ttsPreferencesRepository.preferences.value.preferredLocale
        val msg = LocalizedAssistiveMessages.readTextNotIntegrated(locale)
        _lastResponseText.value = msg
        _statusText.value = msg
        audioArbitrator.announce(AudioPriority.ASSISTANT_RESPONSE, msg, locale, HapticCue.ATTENTION)
    }

    private suspend fun runAssistiveLoop(onRequestOpenDeviceStatus: () -> Unit) {
        try {
            var keepGoing: Boolean
            var isFollowUp = false
            do {
                val locale = ttsPreferencesRepository.preferences.value.preferredLocale
                val isOnline = speechRecognitionManager.refreshConnectivity()
                val hasOfflineWhisper = whisperModelManager.hasVerifiedModel(WhisperModelVariant.TINY_Q5_1)

                if (!isOnline && !hasOfflineWhisper && locale != SupportedTtsLocale.EN_IN) {
                    val msg = LocalizedAssistiveMessages.offlineFeatureUnavailable(locale, "Speech recognition")
                    _state.value = AssistantSessionState.ERROR
                    _statusText.value = msg
                    audioArbitrator.announceAndAwait(AudioPriority.GENERAL_FEEDBACK, msg, locale)
                    return
                }

                // Speak listening cue BEFORE recording starts so mic never records TTS
                if (!isFollowUp) {
                    _state.value = AssistantSessionState.SPEAKING
                    _statusText.value = LocalizedAssistiveMessages.listening(locale)
                    audioArbitrator.announceAndAwait(
                        AudioPriority.GENERAL_FEEDBACK,
                        LocalizedAssistiveMessages.listening(locale),
                        locale,
                        HapticCue.LISTENING_START
                    )
                }

                // Do NOT mark LISTENING until audio capture has actually started (callback below).
                val wavFile = File(cacheDirProvider(), "assistive_turn_pcm16.wav")
                val sttRes = speechRecognitionManager.recognizeSingleUtterance(
                    locale = locale,
                    outputWavFile = wavFile,
                    onCaptureStarted = {
                        runCatching { Log.d(TAG, "Microphone capture confirmed started (${locale.tag})") }
                        _state.value = AssistantSessionState.LISTENING
                        _statusText.value = LocalizedAssistiveMessages.listening(locale)
                    }
                )
                if (sttRes.isFailure) {
                    val err = sttRes.exceptionOrNull()
                    if (err is InterruptedException) {
                        _state.value = AssistantSessionState.STOPPED
                        _statusText.value = LocalizedAssistiveMessages.stopped(locale)
                        return
                    }
                    val errText = when (err) {
                        is OfflineSetupRequiredException ->
                            LocalizedAssistiveMessages.offlineFeatureUnavailable(locale, "Offline speech setup")
                        is UncertainRecognitionException ->
                            LocalizedAssistiveMessages.speechNotUnderstood(locale)
                        else -> LocalizedAssistiveMessages.speechNotUnderstood(locale)
                    }
                    _state.value = AssistantSessionState.ERROR
                    _statusText.value = errText
                    audioArbitrator.announceAndAwait(AudioPriority.ASSISTANT_RESPONSE, errText, locale)
                    return
                }

                val recognized = sttRes.getOrThrow()
                runCatching {
                    Log.d(
                        TAG,
                        "Recognized [${recognized.providerLabel}] (${recognized.localeTag}): \"${recognized.transcript}\""
                    )
                }
                _lastTranscript.value = recognized.transcript
                _state.value = AssistantSessionState.PROCESSING
                _statusText.value = LocalizedAssistiveMessages.processingDelayed(locale)

                val delayCueJob = scope.launch {
                    delay(1_800L)
                    if (_state.value == AssistantSessionState.PROCESSING) {
                        audioArbitrator.announce(
                            AudioPriority.GENERAL_FEEDBACK,
                            LocalizedAssistiveMessages.processingDelayed(locale),
                            locale
                        )
                    }
                }

                val fromOfflineWhisper = recognized.engineType.name.contains("WHISPER")
                val intent = VoiceCommandRouter.route(
                    transcript = recognized.transcript,
                    selectedLocale = locale,
                    fromOfflineWhisper = fromOfflineWhisper
                )

                val reply: String? = when (intent) {
                    is VoiceCommandIntent.StopListening -> {
                        delayCueJob.cancel()
                        _state.value = AssistantSessionState.STOPPED
                        _statusText.value = LocalizedAssistiveMessages.stopped(locale)
                        return
                    }
                    is VoiceCommandIntent.StopSpeaking -> {
                        delayCueJob.cancel()
                        audioArbitrator.interruptAndClear()
                        _state.value = AssistantSessionState.STOPPED
                        _statusText.value = "Speech stopped."
                        return
                    }
                    is VoiceCommandIntent.RepeatLastResponse -> {
                        delayCueJob.cancel()
                        _state.value = AssistantSessionState.SPEAKING
                        audioArbitrator.repeatLastResponse(locale)
                        null
                    }
                    is VoiceCommandIntent.EmergencyHelp -> {
                        delayCueJob.cancel()
                        _pendingEmergencyConfirmation.value = true
                        val prompt = LocalizedAssistiveMessages.emergencyConfirmationPrompt(locale)
                        _state.value = AssistantSessionState.SPEAKING
                        _statusText.value = prompt
                        _lastResponseText.value = prompt
                        audioArbitrator.announceAndAwait(AudioPriority.EMERGENCY, prompt, locale, HapticCue.URGENT_WARNING)
                        _state.value = AssistantSessionState.READY
                        return
                    }
                    is VoiceCommandIntent.CancelEmergency -> {
                        delayCueJob.cancel()
                        _pendingEmergencyConfirmation.value = false
                        LocalizedAssistiveMessages.emergencyCancelled(locale)
                    }
                    is VoiceCommandIntent.ChangePreferredLanguage -> {
                        ttsPreferencesRepository.setPreferredLocale(intent.targetLocale)
                        LocalizedAssistiveMessages.assistantReady(intent.targetLocale)
                    }
                    is VoiceCommandIntent.DescribeSurroundings -> {
                        handleVisualQuestion(recognized.transcript, locale)
                    }
                    is VoiceCommandIntent.ReadText -> {
                        LocalizedAssistiveMessages.readTextNotIntegrated(locale)
                    }
                    is VoiceCommandIntent.CheckGlasses -> {
                        val glassesConnected = bluetoothControlHandler?.glassesState?.value == GlassesConnectionState.CONNECTED
                        when (locale) {
                            SupportedTtsLocale.EN_IN -> if (glassesConnected) "Bluetooth glasses connected." else "Bluetooth glasses disconnected."
                            SupportedTtsLocale.HI_IN -> if (glassesConnected) "ब्लूटूथ चश्मा जुड़ा है।" else "ब्लूटूथ चश्मा डिस्कनेक्ट है।"
                            SupportedTtsLocale.MR_IN -> if (glassesConnected) "ब्लूटूथ चष्मा जोडलेला आहे." else "ब्लूटूथ चष्मा डिस्कनेक्ट आहे."
                        }
                    }
                    is VoiceCommandIntent.CheckCamera -> {
                        val camConnected = cameraRepository.connectionState.value is CameraConnectionState.Connected
                        when (locale) {
                            SupportedTtsLocale.EN_IN -> if (camConnected) "Camera connected." else WarningTemplates.get(WarningTemplateKey.CAMERA_DISCONNECTED, locale)
                            SupportedTtsLocale.HI_IN -> if (camConnected) "कैमरा जुड़ा है।" else WarningTemplates.get(WarningTemplateKey.CAMERA_DISCONNECTED, locale)
                            SupportedTtsLocale.MR_IN -> if (camConnected) "कॅमेरा जोडलेला आहे." else WarningTemplates.get(WarningTemplateKey.CAMERA_DISCONNECTED, locale)
                        }
                    }
                    is VoiceCommandIntent.CheckDeviceStatus -> {
                        onRequestOpenDeviceStatus()
                        announceDeviceStatus(speakAloud = false)
                    }
                    is VoiceCommandIntent.BatteryStatus -> {
                        when (locale) {
                            SupportedTtsLocale.EN_IN -> "External wearable battery telemetry is unavailable."
                            SupportedTtsLocale.HI_IN -> "चश्मे की बैटरी जानकारी अभी उपलब्ध नहीं है।"
                            SupportedTtsLocale.MR_IN -> "चष्म्याची बॅटरी माहिती अद्याप उपलब्ध नाही."
                        }
                    }
                    is VoiceCommandIntent.Help -> LocalizedAssistiveMessages.helpCommands(locale)
                    is VoiceCommandIntent.ActivateAssistant -> LocalizedAssistiveMessages.assistantReady(locale)
                    is VoiceCommandIntent.UncertainOrBlocked -> LocalizedAssistiveMessages.speechNotUnderstood(locale)
                    is VoiceCommandIntent.FreeformAssistantQuestion -> {
                        handleVisualQuestion(intent.question, locale)
                    }
                }

                delayCueJob.cancel()

                if (!reply.isNullOrBlank()) {
                    _lastResponseText.value = reply
                    _statusText.value = reply
                    _state.value = AssistantSessionState.SPEAKING
                    val activeLocale = ttsPreferencesRepository.preferences.value.preferredLocale
                    audioArbitrator.announceAndAwait(AudioPriority.ASSISTANT_RESPONSE, reply, activeLocale)
                }

                keepGoing = _conversationMode.value
                isFollowUp = true
            } while (keepGoing)

            _state.value = AssistantSessionState.READY
        } catch (_: CancellationException) {
            _state.value = AssistantSessionState.STOPPED
        } catch (t: Throwable) {
            val locale = ttsPreferencesRepository.preferences.value.preferredLocale
            val msg = t.localizedMessage ?: LocalizedAssistiveMessages.speechNotUnderstood(locale)
            _state.value = AssistantSessionState.ERROR
            _statusText.value = msg
            audioArbitrator.announce(AudioPriority.ASSISTANT_RESPONSE, msg, locale)
        } finally {
            bluetoothControlHandler?.stopAssistiveMediaSession()
        }
    }

    private suspend fun handleVisualQuestion(question: String, locale: SupportedTtsLocale): String {
        val frameRes = cameraRepository.captureLatestFrame()
        val imageBytes = frameRes.getOrNull()?.imageBytes ?: ByteArray(0)
            val camConnected = cameraRepository.connectionState.value is CameraConnectionState.Connected && imageBytes.isNotEmpty()
        if (!camConnected) {
            return WarningTemplates.get(WarningTemplateKey.CAMERA_DISCONNECTED, locale)
        }
        val isOnline = speechRecognitionManager.refreshConnectivity()

        if (isOnline && generativeAiRepository.isConfigured) {
            val languageName = when (locale) {
                SupportedTtsLocale.HI_IN -> "Hindi"
                SupportedTtsLocale.MR_IN -> "Marathi"
                SupportedTtsLocale.EN_IN -> "English"
            }
            val prompt = """
                You are an assistive AI for a visually impaired person. Answer briefly in 1 or 2 sentences in $languageName.
                User asked: "$question"
                If no camera image is attached, state clearly that visual input is unavailable without inventing observations.
            """.trimIndent()
            val res = generativeAiRepository.askAssistant(imageBytes, prompt)
            if (res.isSuccess) return res.getOrThrow()
        }

        return when (locale) {
            SupportedTtsLocale.EN_IN -> "Heard: \"$question\". Offline visual scene AI is not integrated yet."
            SupportedTtsLocale.HI_IN -> "सुना गया: \"$question\"। ऑफलाइन विजुअल एआई अभी उपलब्ध नहीं है।"
            SupportedTtsLocale.MR_IN -> "ऐकले: \"$question\". ऑफलाइन व्हिज्युअल एआय अद्याप उपलब्ध नाही."
        }
    }
}
