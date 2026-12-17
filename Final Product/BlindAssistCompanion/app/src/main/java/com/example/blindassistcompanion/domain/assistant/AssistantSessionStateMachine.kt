package com.example.blindassistcompanion.domain.assistant

import android.util.Log
import com.example.blindassistcompanion.domain.audio.AudioArbitrator
import com.example.blindassistcompanion.domain.audio.AudioPriority
import com.example.blindassistcompanion.domain.audio.HapticCue
import com.example.blindassistcompanion.domain.hardware.BluetoothControlHandler
import com.example.blindassistcompanion.domain.hardware.GlassesConnectionState
import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.navigation.NavigationCoordinator
import com.example.blindassistcompanion.domain.navigation.NavigationLaunchOutcome
import com.example.blindassistcompanion.domain.repository.CameraRepository
import com.example.blindassistcompanion.domain.repository.GenerativeAiRepository
import com.example.blindassistcompanion.domain.repository.SosPlatformGateway
import com.example.blindassistcompanion.domain.repository.TtsPreferencesRepository
import com.example.blindassistcompanion.domain.repository.WhisperModelManager
import com.example.blindassistcompanion.domain.speech.HybridSpeechResult
import com.example.blindassistcompanion.domain.speech.OfflineSetupRequiredException
import com.example.blindassistcompanion.domain.speech.SpeechRecognitionManager
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.UncertainRecognitionException
import com.example.blindassistcompanion.domain.speech.VoiceCommandIntent
import com.example.blindassistcompanion.domain.speech.VoiceCommandRouter
import com.example.blindassistcompanion.domain.speech.WarningTemplateKey
import com.example.blindassistcompanion.domain.speech.WarningTemplates
import com.example.blindassistcompanion.domain.speech.WhisperModelVariant
import com.example.blindassistcompanion.domain.vision.VisualPipelineCoordinator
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
import java.util.Locale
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
    fun activationGreeting(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "NeuroEdge is active. How can I help you?"
        SupportedTtsLocale.HI_IN -> "न्यूरोएज सक्रिय है। मैं आपकी कैसे मदद कर सकता हूँ?"
        SupportedTtsLocale.MR_IN -> "न्यूरोएज सुरू आहे. मी तुम्हाला कशी मदत करू?"
    }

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
        SupportedTtsLocale.HI_IN -> "आवाज स्पष्ट समझ नहीं आई। कृपया फिर से बोलें।"
        SupportedTtsLocale.MR_IN -> "आवाज स्पष्ट समजला नाही. कृपया पुन्हा प्रयत्न करा."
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

    fun detectObjectsNotIntegrated(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "Object detection is pending local camera and model integration."
        SupportedTtsLocale.HI_IN -> "वस्तु पहचान अभी स्थानीय कैमरा और मॉडल के बिना उपलब्ध नहीं है।"
        SupportedTtsLocale.MR_IN -> "वस्तू ओळखणे अद्याप स्थानिक कॅमेरा आणि मॉडेलशिवाय उपलब्ध नाही."
    }

    fun identifyColorNotIntegrated(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "Color analysis is pending camera integration."
        SupportedTtsLocale.HI_IN -> "रंग पहचान अभी कैमरा एकीकरण के बाद उपलब्ध होगी।"
        SupportedTtsLocale.MR_IN -> "रंग ओळखणे कॅमेरा जोडल्यानंतर उपलब्ध होईल."
    }

    fun recognizePersonNotIntegrated(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "Face recognition is pending local model and camera integration."
        SupportedTtsLocale.HI_IN -> "व्यक्ति पहचान अभी मॉडल और कैमरा एकीकरण के बाद उपलब्ध होगी।"
        SupportedTtsLocale.MR_IN -> "व्यक्ती ओळखणे मॉडेल आणि कॅमेरा जोडल्यानंतर उपलब्ध होईल."
    }

    fun emergencyConfirmationPrompt(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "Emergency help requested. Say Confirm SOS or tap Confirm SOS to alert contacts."
        SupportedTtsLocale.HI_IN -> "आपातकालीन मदद का अनुरोध मिला। संपर्क अलर्ट के लिए एसओएस की पुष्टि करें।"
        SupportedTtsLocale.MR_IN -> "आपत्कालीन मदतीची विनंती आली आहे. संदेश पाठवण्यासाठी कृपया एसओएसची पुष्टी करा."
    }

    fun emergencyCancelled(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "Emergency cancelled."
        SupportedTtsLocale.HI_IN -> "आपातकालीन अनुरोध रद्द किया गया।"
        SupportedTtsLocale.MR_IN -> "आपत्कालीन विनंती रद्द केली आहे."
    }

    fun helpCommands(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "You can say: describe surroundings, device status, check glasses, navigate home, current location, read text, open settings, emergency help, or stop assistant."
        SupportedTtsLocale.HI_IN -> "आप कह सकते हैं: मेरे सामने क्या है, डिवाइस या चश्मे की स्थिति, घर चलो, मेरी लोकेशन, टेक्स्ट पढ़ो, सेटिंग्स खोलो, आपातकालीन मदद, या असिस्टेंट बंद करो।"
        SupportedTtsLocale.MR_IN -> "तुम्ही म्हणू शकता: माझ्यासमोर काय आहे, कॅमेरा किंवा चष्म्याची स्थिती, घरी चला, माझे ठिकाण, मजकूर वाचा, सेटिंग्ज उघडा, आपत्कालीन मदत, किंवा असिस्टंट थांबवा."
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
    private val bluetoothControlHandler: BluetoothControlHandler?,
    private val navigationCoordinator: NavigationCoordinator? = null,
    private val sosPlatformGateway: SosPlatformGateway? = null,
    private val visualPipelineCoordinator: VisualPipelineCoordinator? = null,
    defaultConversationMode: Boolean = false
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
        bluetoothControlHandler: BluetoothControlHandler,
        navigationCoordinator: NavigationCoordinator,
        sosPlatformGateway: SosPlatformGateway,
        visualPipelineCoordinator: VisualPipelineCoordinator
    ) : this(
        cacheDirProvider = { context.cacheDir },
        speechRecognitionManager = speechRecognitionManager,
        audioArbitrator = audioArbitrator,
        ttsPreferencesRepository = ttsPreferencesRepository,
        cameraRepository = cameraRepository,
        generativeAiRepository = generativeAiRepository,
        whisperModelManager = whisperModelManager,
        bluetoothControlHandler = bluetoothControlHandler,
        navigationCoordinator = navigationCoordinator,
        sosPlatformGateway = sosPlatformGateway,
        visualPipelineCoordinator = visualPipelineCoordinator,
        defaultConversationMode = true
    )

    companion object {
        private const val TAG = "NeuroEdgeAssistant"
        private const val MAX_CONSECUTIVE_UNCERTAIN_TURNS = 2
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sessionLock = Any()
    private var activeJob: Job? = null

    private val _state = MutableStateFlow(
        if (isAnySpeechProviderReady()) AssistantSessionState.READY else AssistantSessionState.IDLE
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

    private val _lastDetectedLocale = MutableStateFlow(ttsPreferencesRepository.preferences.value.preferredLocale)
    val lastDetectedLocale: StateFlow<SupportedTtsLocale> = _lastDetectedLocale.asStateFlow()

    private val _lastSpeechMetadata = MutableStateFlow<HybridSpeechResult?>(null)
    val lastSpeechMetadata: StateFlow<HybridSpeechResult?> = _lastSpeechMetadata.asStateFlow()

    private val _conversationMode = MutableStateFlow(defaultConversationMode)
    val conversationMode: StateFlow<Boolean> = _conversationMode.asStateFlow()

    private val _pendingEmergencyConfirmation = MutableStateFlow(false)
    val pendingEmergencyConfirmation: StateFlow<Boolean> = _pendingEmergencyConfirmation.asStateFlow()

    fun setConversationMode(enabled: Boolean) {
        _conversationMode.value = enabled
    }

    private fun isAnySpeechProviderReady(): Boolean {
        val prefs = ttsPreferencesRepository.preferences.value
        return speechRecognitionManager.isSpeechProviderReady(
            locale = prefs.preferredLocale,
            autoDetectLanguage = prefs.autoDetectLanguage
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
        val ready = isAnySpeechProviderReady()
        _state.value = if (ready) AssistantSessionState.READY else AssistantSessionState.IDLE
        _statusText.value = if (ready) "Ready to assist" else "Speech setup required"
    }

    fun dismissEmergencyConfirmation() {
        _pendingEmergencyConfirmation.value = false
        val locale = _lastDetectedLocale.value
        audioArbitrator.announce(
            AudioPriority.EMERGENCY,
            LocalizedAssistiveMessages.emergencyCancelled(locale),
            locale,
            HapticCue.STOPPED
        )
    }

    fun startOrToggleSession(onRequestOpenDeviceStatus: () -> Unit = {}) {
        startOrToggleSession(
            onRequestOpenDeviceStatus = onRequestOpenDeviceStatus,
            onRequestOpenSettings = {},
            onRequestConfirmSos = {}
        )
    }

    fun startOrToggleSession(
        onRequestOpenDeviceStatus: () -> Unit,
        onRequestOpenSettings: () -> Unit,
        onRequestConfirmSos: () -> Unit
    ) {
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

        val prefs = ttsPreferencesRepository.preferences.value
        val providerReady = isAnySpeechProviderReady()
        if (!providerReady) {
            val msg = LocalizedAssistiveMessages.offlineFeatureUnavailable(prefs.preferredLocale, "Speech recognition")
            runCatching { Log.w(TAG, "Blocked assistant start: no ready speech provider") }
            _state.value = AssistantSessionState.ERROR
            _statusText.value = msg
            audioArbitrator.announce(AudioPriority.ASSISTANT_RESPONSE, msg, prefs.preferredLocale, HapticCue.ATTENTION)
            return
        }

        runCatching {
            Log.d(
                TAG,
                "Starting assistant session autoDetect=${prefs.autoDetectLanguage} fallback=${prefs.preferredLocale.tag} continuous=${_conversationMode.value}"
            )
        }
        _state.value = AssistantSessionState.PROCESSING
        _statusText.value = LocalizedAssistiveMessages.activationGreeting(prefs.preferredLocale)
        bluetoothControlHandler?.startAssistiveMediaSession()
        activeJob = scope.launch {
            runAssistiveLoop(
                onRequestOpenDeviceStatus = onRequestOpenDeviceStatus,
                onRequestOpenSettings = onRequestOpenSettings,
                onRequestConfirmSos = onRequestConfirmSos
            )
        }
    }

    fun stopSession() {
        activeJob?.cancel()
        activeJob = null
        speechRecognitionManager.stopActiveRecognition()
        audioArbitrator.interruptAndClear()
        bluetoothControlHandler?.stopAssistiveMediaSession()
        _state.value = AssistantSessionState.STOPPED
        val locale = _lastDetectedLocale.value
        _statusText.value = LocalizedAssistiveMessages.stopped(locale)
    }

    fun announceDeviceStatus(
        speakAloud: Boolean = true,
        locale: SupportedTtsLocale = _lastDetectedLocale.value
    ): String {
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

    fun announceObstacleAlertsAvailability(locale: SupportedTtsLocale = _lastDetectedLocale.value) {
        val msg = LocalizedAssistiveMessages.obstacleDetectorNotOperational(locale)
        _lastResponseText.value = msg
        _statusText.value = msg
        audioArbitrator.announce(AudioPriority.ASSISTANT_RESPONSE, msg, locale, HapticCue.ATTENTION)
    }

    fun announceReadTextAvailability(locale: SupportedTtsLocale = _lastDetectedLocale.value) {
        val coordinator = visualPipelineCoordinator
        if (coordinator == null) {
            val msg = LocalizedAssistiveMessages.readTextNotIntegrated(locale)
            _lastResponseText.value = msg
            _statusText.value = msg
            audioArbitrator.announce(AudioPriority.ASSISTANT_RESPONSE, msg, locale, HapticCue.ATTENTION)
            return
        }
        scope.launch {
            _state.value = AssistantSessionState.PROCESSING
            _statusText.value = LocalizedAssistiveMessages.processingDelayed(locale)
            val result = coordinator.readTextFromFreshFrame(locale)
            _lastResponseText.value = result.spokenText
            _statusText.value = result.spokenText
            _state.value = AssistantSessionState.SPEAKING
            audioArbitrator.announceAndAwait(AudioPriority.ASSISTANT_RESPONSE, result.spokenText, result.preferredSpeechLocale)
            _state.value = AssistantSessionState.READY
        }
    }

    fun executeNavigateHomeAction(speakFeedback: Boolean = true): String {
        val locale = _lastDetectedLocale.value
        val isOnline = speechRecognitionManager.refreshConnectivity()
        val outcome = navigationCoordinator?.launchWalkingNavigationToHome(isOnline)
            ?: NavigationLaunchOutcome.MapsUnavailable
        val reply = formatNavigationOutcome(outcome, destinationFallback = "Home", locale = locale)
        _lastResponseText.value = reply
        _statusText.value = reply
        if (speakFeedback && outcome !is NavigationLaunchOutcome.Launched) {
            audioArbitrator.announce(AudioPriority.ASSISTANT_RESPONSE, reply, locale, HapticCue.ATTENTION)
        }
        return reply
    }

    private suspend fun runAssistiveLoop(
        onRequestOpenDeviceStatus: () -> Unit,
        onRequestOpenSettings: () -> Unit,
        onRequestConfirmSos: () -> Unit
    ) {
        try {
            var keepGoing = _conversationMode.value
            var isFollowUp = false
            var consecutiveUncertain = 0
            val initialPrefs = ttsPreferencesRepository.preferences.value
            // In Automatic Multilingual Mode, do not lock initial session greeting to a stale manual locale like Hindi.
            var sessionLocale = if (initialPrefs.autoDetectLanguage) {
                SupportedTtsLocale.EN_IN
            } else {
                initialPrefs.preferredLocale
            }

            do {
                val prefs = ttsPreferencesRepository.preferences.value
                val autoDetect = prefs.autoDetectLanguage
                if (!autoDetect) {
                    sessionLocale = prefs.preferredLocale
                }
                val isOnline = speechRecognitionManager.refreshConnectivity()
                val hasOfflineWhisper = whisperModelManager.hasVerifiedModel(WhisperModelVariant.TINY_Q5_1)

                if (!isOnline && !hasOfflineWhisper && sessionLocale != SupportedTtsLocale.EN_IN && !autoDetect) {
                    val msg = LocalizedAssistiveMessages.offlineFeatureUnavailable(sessionLocale, "Speech recognition")
                    _state.value = AssistantSessionState.ERROR
                    _statusText.value = msg
                    audioArbitrator.announceAndAwait(AudioPriority.GENERAL_FEEDBACK, msg, sessionLocale)
                    return
                }

                // Speak activation prompt strictly before opening mic so TTS is never recorded as user speech.
                if (!isFollowUp) {
                    _state.value = AssistantSessionState.SPEAKING
                    val greeting = LocalizedAssistiveMessages.activationGreeting(sessionLocale)
                    _statusText.value = greeting
                    audioArbitrator.announceAndAwait(
                        AudioPriority.GENERAL_FEEDBACK,
                        greeting,
                        sessionLocale,
                        HapticCue.LISTENING_START
                    )
                }

                // Keep state out of LISTENING until audio capture actually starts.
                val wavFile = File(cacheDirProvider(), "assistive_turn_pcm16.wav")
                val sttRes = speechRecognitionManager.recognizeSingleUtterance(
                    locale = sessionLocale,
                    outputWavFile = wavFile,
                    onCaptureStarted = {
                        runCatching { Log.d(TAG, "Microphone capture confirmed started (fallback=${sessionLocale.tag})") }
                        _state.value = AssistantSessionState.LISTENING
                        _statusText.value = LocalizedAssistiveMessages.listening(sessionLocale)
                    },
                    autoDetectLanguage = autoDetect
                )

                if (sttRes.isFailure) {
                    val err = sttRes.exceptionOrNull()
                    if (err is InterruptedException) {
                        _state.value = AssistantSessionState.STOPPED
                        _statusText.value = LocalizedAssistiveMessages.stopped(sessionLocale)
                        return
                    }
                    if (err is OfflineSetupRequiredException) {
                        val setupMsg = LocalizedAssistiveMessages.offlineFeatureUnavailable(sessionLocale, "Offline speech setup")
                        _state.value = AssistantSessionState.ERROR
                        _statusText.value = setupMsg
                        audioArbitrator.announceAndAwait(AudioPriority.ASSISTANT_RESPONSE, setupMsg, sessionLocale)
                        return
                    }
                    consecutiveUncertain++
                    val errText = LocalizedAssistiveMessages.speechNotUnderstood(sessionLocale)
                    _state.value = AssistantSessionState.ERROR
                    _statusText.value = errText
                    audioArbitrator.announceAndAwait(AudioPriority.ASSISTANT_RESPONSE, errText, sessionLocale)
                    if (!_conversationMode.value || consecutiveUncertain >= MAX_CONSECUTIVE_UNCERTAIN_TURNS) {
                        _state.value = AssistantSessionState.READY
                        return
                    }
                    isFollowUp = true
                    continue
                }

                consecutiveUncertain = 0
                val recognized = sttRes.getOrThrow()
                _lastSpeechMetadata.value = recognized
                val activeLocale = if (autoDetect) {
                    SupportedTtsLocale.fromTag(recognized.localeTag)
                } else {
                    prefs.preferredLocale
                }
                sessionLocale = activeLocale
                _lastDetectedLocale.value = activeLocale

                runCatching {
                    Log.d(
                        TAG,
                        "Recognized [${recognized.providerLabel}] detected=${recognized.detectedLanguageCode} effective=${activeLocale.tag} conf=${recognized.detectionConfidence} latency=${recognized.recognitionLatencyMs}ms: \"${recognized.transcript}\""
                    )
                }
                _lastTranscript.value = recognized.transcript
                _state.value = AssistantSessionState.PROCESSING
                _statusText.value = LocalizedAssistiveMessages.processingDelayed(activeLocale)

                val delayCueJob = scope.launch {
                    delay(1_800L)
                    if (_state.value == AssistantSessionState.PROCESSING) {
                        audioArbitrator.announce(
                            AudioPriority.GENERAL_FEEDBACK,
                            LocalizedAssistiveMessages.processingDelayed(activeLocale),
                            activeLocale
                        )
                    }
                }

                val fromOfflineWhisper = recognized.engineType.name.contains("WHISPER")
                val intent = VoiceCommandRouter.route(
                    transcript = recognized.transcript,
                    selectedLocale = activeLocale,
                    fromOfflineWhisper = fromOfflineWhisper,
                    enforceStrictDevanagari = fromOfflineWhisper && !autoDetect,
                    pendingEmergencyConfirmation = _pendingEmergencyConfirmation.value
                )

                var continueSession = _conversationMode.value
                var responseSpeechLocale = activeLocale
                val reply: String? = when (intent) {
                    is VoiceCommandIntent.StopListening -> {
                        delayCueJob.cancel()
                        val bye = LocalizedAssistiveMessages.stopped(activeLocale)
                        _state.value = AssistantSessionState.SPEAKING
                        _statusText.value = bye
                        _lastResponseText.value = bye
                        audioArbitrator.announceAndAwait(AudioPriority.ASSISTANT_RESPONSE, bye, activeLocale, HapticCue.STOPPED)
                        _state.value = AssistantSessionState.STOPPED
                        return
                    }
                    is VoiceCommandIntent.StopSpeaking -> {
                        delayCueJob.cancel()
                        audioArbitrator.interruptAndClear()
                        _state.value = AssistantSessionState.STOPPED
                        _statusText.value = LocalizedAssistiveMessages.stopped(activeLocale)
                        return
                    }
                    is VoiceCommandIntent.RepeatLastResponse -> {
                        delayCueJob.cancel()
                        _state.value = AssistantSessionState.SPEAKING
                        audioArbitrator.repeatLastResponse(activeLocale)
                        null
                    }
                    is VoiceCommandIntent.EmergencyHelp -> {
                        delayCueJob.cancel()
                        _pendingEmergencyConfirmation.value = true
                        val prompt = LocalizedAssistiveMessages.emergencyConfirmationPrompt(activeLocale)
                        _state.value = AssistantSessionState.SPEAKING
                        _statusText.value = prompt
                        _lastResponseText.value = prompt
                        audioArbitrator.announceAndAwait(AudioPriority.EMERGENCY, prompt, activeLocale, HapticCue.URGENT_WARNING)
                        prompt
                    }
                    is VoiceCommandIntent.ConfirmEmergency -> {
                        delayCueJob.cancel()
                        if (_pendingEmergencyConfirmation.value) {
                            _pendingEmergencyConfirmation.value = false
                            continueSession = false
                            onRequestConfirmSos()
                            WarningTemplates.get(WarningTemplateKey.SOS_ACTIVATED, activeLocale)
                        } else {
                            _pendingEmergencyConfirmation.value = true
                            LocalizedAssistiveMessages.emergencyConfirmationPrompt(activeLocale)
                        }
                    }
                    is VoiceCommandIntent.CancelEmergency -> {
                        delayCueJob.cancel()
                        _pendingEmergencyConfirmation.value = false
                        LocalizedAssistiveMessages.emergencyCancelled(activeLocale)
                    }
                    is VoiceCommandIntent.ChangePreferredLanguage -> {
                        ttsPreferencesRepository.setPreferredLocale(intent.targetLocale)
                        sessionLocale = intent.targetLocale
                        _lastDetectedLocale.value = intent.targetLocale
                        LocalizedAssistiveMessages.assistantReady(intent.targetLocale)
                    }
                    is VoiceCommandIntent.DescribeSurroundings -> {
                        val visualRes = handleVisualQuestionWithLocale(recognized.transcript, activeLocale, isOnline)
                        responseSpeechLocale = visualRes.second
                        visualRes.first
                    }
                    is VoiceCommandIntent.DetectObjects -> {
                        val coordinator = visualPipelineCoordinator
                        if (coordinator != null) {
                            val det = coordinator.detectObjectsFromFreshFrame(activeLocale)
                            responseSpeechLocale = det.preferredSpeechLocale
                            det.spokenText
                        } else {
                            LocalizedAssistiveMessages.detectObjectsNotIntegrated(activeLocale)
                        }
                    }
                    is VoiceCommandIntent.EnableObstacleAlerts -> {
                        LocalizedAssistiveMessages.obstacleDetectorNotOperational(activeLocale)
                    }
                    is VoiceCommandIntent.DisableObstacleAlerts -> {
                        when (activeLocale) {
                            SupportedTtsLocale.EN_IN -> "Obstacle alerts remain inactive because the local detector is not integrated yet."
                            SupportedTtsLocale.HI_IN -> "बाधा चेतावनी पहले से ही निष्क्रिय है।"
                            SupportedTtsLocale.MR_IN -> "अडथळा सूचना आधीपासूनच बंद आहे."
                        }
                    }
                    is VoiceCommandIntent.ReadText -> {
                        val coordinator = visualPipelineCoordinator
                        if (coordinator != null) {
                            val ocr = coordinator.readTextFromFreshFrame(activeLocale)
                            responseSpeechLocale = ocr.preferredSpeechLocale
                            ocr.spokenText
                        } else {
                            LocalizedAssistiveMessages.readTextNotIntegrated(activeLocale)
                        }
                    }
                    is VoiceCommandIntent.IdentifyColor -> {
                        val coordinator = visualPipelineCoordinator
                        if (coordinator != null) {
                            val color = coordinator.identifyColorFromFreshFrame(activeLocale)
                            responseSpeechLocale = color.preferredSpeechLocale
                            color.spokenText
                        } else {
                            LocalizedAssistiveMessages.identifyColorNotIntegrated(activeLocale)
                        }
                    }
                    is VoiceCommandIntent.RecognizePerson -> {
                        LocalizedAssistiveMessages.recognizePersonNotIntegrated(activeLocale)
                    }
                    is VoiceCommandIntent.NavigateHome -> {
                        val outcome = navigationCoordinator?.launchWalkingNavigationToHome(isOnline)
                            ?: NavigationLaunchOutcome.MapsUnavailable
                        if (outcome is NavigationLaunchOutcome.Launched) {
                            continueSession = false
                        }
                        formatNavigationOutcome(outcome, "Home", activeLocale)
                    }
                    is VoiceCommandIntent.NavigateToDestination -> {
                        val outcome = navigationCoordinator?.launchWalkingNavigation(intent.destinationQuery, isOnline)
                            ?: NavigationLaunchOutcome.MapsUnavailable
                        if (outcome is NavigationLaunchOutcome.Launched) {
                            continueSession = false
                        }
                        formatNavigationOutcome(outcome, intent.destinationQuery, activeLocale)
                    }
                    is VoiceCommandIntent.CurrentLocation -> {
                        val loc = sosPlatformGateway?.getLastKnownLocation()
                        if (loc != null) {
                            val latStr = String.format(Locale.US, "%.4f", loc.latitude)
                            val lonStr = String.format(Locale.US, "%.4f", loc.longitude)
                            when (activeLocale) {
                                SupportedTtsLocale.EN_IN -> "Last known location coordinates are $latStr latitude and $lonStr longitude."
                                SupportedTtsLocale.HI_IN -> "अंतिम ज्ञात लोकेशन अक्षांश $latStr और देशांतर $lonStr है।"
                                SupportedTtsLocale.MR_IN -> "शेवटचे ज्ञात ठिकाण अक्षांश $latStr आणि रेखांश $lonStr आहे."
                            }
                        } else {
                            when (activeLocale) {
                                SupportedTtsLocale.EN_IN -> "Current location is unavailable. Please enable location access and GPS."
                                SupportedTtsLocale.HI_IN -> "वर्तमान लोकेशन उपलब्ध नहीं है। कृपया लोकेशन अनुमति और जीपीएस चालू करें।"
                                SupportedTtsLocale.MR_IN -> "सध्याचे ठिकाण उपलब्ध नाही. कृपया लोकेशन परवानगी आणि जीपीएस सुरू करा."
                            }
                        }
                    }
                    is VoiceCommandIntent.OpenSettings -> {
                        continueSession = false
                        onRequestOpenSettings()
                        when (activeLocale) {
                            SupportedTtsLocale.EN_IN -> "Opening settings."
                            SupportedTtsLocale.HI_IN -> "सेटिंग्स खोल रहा हूँ।"
                            SupportedTtsLocale.MR_IN -> "सेटिंग्ज उघडत आहे."
                        }
                    }
                    is VoiceCommandIntent.CheckGlasses -> {
                        val glassesConnected = bluetoothControlHandler?.glassesState?.value == GlassesConnectionState.CONNECTED
                        when (activeLocale) {
                            SupportedTtsLocale.EN_IN -> if (glassesConnected) "Bluetooth glasses connected." else "Bluetooth glasses disconnected."
                            SupportedTtsLocale.HI_IN -> if (glassesConnected) "ब्लूटूथ चश्मा जुड़ा है।" else "ब्लूटूथ चश्मा डिस्कनेक्ट है।"
                            SupportedTtsLocale.MR_IN -> if (glassesConnected) "ब्लूटूथ चष्मा जोडलेला आहे." else "ब्लूटूथ चष्मा डिस्कनेक्ट आहे."
                        }
                    }
                    is VoiceCommandIntent.CheckCamera -> {
                        val camConnected = cameraRepository.connectionState.value is CameraConnectionState.Connected
                        when (activeLocale) {
                            SupportedTtsLocale.EN_IN -> if (camConnected) "Camera connected." else WarningTemplates.get(WarningTemplateKey.CAMERA_DISCONNECTED, activeLocale)
                            SupportedTtsLocale.HI_IN -> if (camConnected) "कैमरा जुड़ा है।" else WarningTemplates.get(WarningTemplateKey.CAMERA_DISCONNECTED, activeLocale)
                            SupportedTtsLocale.MR_IN -> if (camConnected) "कॅमेरा जोडलेला आहे." else WarningTemplates.get(WarningTemplateKey.CAMERA_DISCONNECTED, activeLocale)
                        }
                    }
                    is VoiceCommandIntent.CheckDeviceStatus -> {
                        onRequestOpenDeviceStatus()
                        announceDeviceStatus(speakAloud = false, locale = activeLocale)
                    }
                    is VoiceCommandIntent.BatteryStatus -> {
                        when (activeLocale) {
                            SupportedTtsLocale.EN_IN -> "External wearable battery telemetry is unavailable."
                            SupportedTtsLocale.HI_IN -> "चश्मे की बैटरी जानकारी अभी उपलब्ध नहीं है।"
                            SupportedTtsLocale.MR_IN -> "चष्म्याची बॅटरी माहिती अद्याप उपलब्ध नाही."
                        }
                    }
                    is VoiceCommandIntent.Help -> LocalizedAssistiveMessages.helpCommands(activeLocale)
                    is VoiceCommandIntent.ActivateAssistant -> LocalizedAssistiveMessages.assistantReady(activeLocale)
                    is VoiceCommandIntent.UncertainOrBlocked -> LocalizedAssistiveMessages.speechNotUnderstood(activeLocale)
                    is VoiceCommandIntent.FreeformAssistantQuestion -> {
                        val visualRes = handleVisualQuestionWithLocale(intent.question, activeLocale, isOnline)
                        responseSpeechLocale = visualRes.second
                        visualRes.first
                    }
                }

                delayCueJob.cancel()

                if (!reply.isNullOrBlank() && intent !is VoiceCommandIntent.EmergencyHelp) {
                    _lastResponseText.value = reply
                    _statusText.value = reply
                    _state.value = AssistantSessionState.SPEAKING
                    audioArbitrator.announceAndAwait(AudioPriority.ASSISTANT_RESPONSE, reply, responseSpeechLocale)
                }

                keepGoing = continueSession && _conversationMode.value
                isFollowUp = true
            } while (keepGoing)

            _state.value = AssistantSessionState.READY
        } catch (_: CancellationException) {
            _state.value = AssistantSessionState.STOPPED
        } catch (t: Throwable) {
            val locale = _lastDetectedLocale.value
            val msg = t.localizedMessage ?: LocalizedAssistiveMessages.speechNotUnderstood(locale)
            _state.value = AssistantSessionState.ERROR
            _statusText.value = msg
            audioArbitrator.announce(AudioPriority.ASSISTANT_RESPONSE, msg, locale)
        } finally {
            bluetoothControlHandler?.stopAssistiveMediaSession()
        }
    }

    private fun formatNavigationOutcome(
        outcome: NavigationLaunchOutcome,
        destinationFallback: String,
        locale: SupportedTtsLocale
    ): String {
        return when (outcome) {
            is NavigationLaunchOutcome.Launched -> when (locale) {
                SupportedTtsLocale.EN_IN -> "Launching walking directions to ${outcome.destinationLabel} in Google Maps."
                SupportedTtsLocale.HI_IN -> "${outcome.destinationLabel} के लिए गूगल मैप्स पैदल नेविगेशन शुरू हो रहा है।"
                SupportedTtsLocale.MR_IN -> "${outcome.destinationLabel} साठी गूगल मॅप्स पायी नेव्हिगेशन सुरू होत आहे."
            }
            NavigationLaunchOutcome.HomeNotConfigured -> when (locale) {
                SupportedTtsLocale.EN_IN -> "Home destination is not saved yet. Open Settings and add Home under Saved Places."
                SupportedTtsLocale.HI_IN -> "घर का पता अभी सहेजा नहीं गया है। सेटिंग्स में जाकर सेव्ड प्लेसेस में घर जोड़ें।"
                SupportedTtsLocale.MR_IN -> "घराचा पत्ता अद्याप जतन केलेला नाही. सेटिंग्जमधील सेव्ह्ड प्लेसेसमध्ये घर जोडा."
            }
            NavigationLaunchOutcome.OfflineRequired -> when (locale) {
                SupportedTtsLocale.EN_IN -> "Walking directions to $destinationFallback require an internet connection."
                SupportedTtsLocale.HI_IN -> "$destinationFallback के लिए पैदल नेविगेशन हेतु इंटरनेट आवश्यक है।"
                SupportedTtsLocale.MR_IN -> "$destinationFallback कडे पायी मार्गदर्शनासाठी इंटरनेट आवश्यक आहे."
            }
            NavigationLaunchOutcome.MapsUnavailable -> when (locale) {
                SupportedTtsLocale.EN_IN -> "Google Maps is not installed or unavailable on this phone."
                SupportedTtsLocale.HI_IN -> "इस फोन पर गूगल मैप्स उपलब्ध नहीं है।"
                SupportedTtsLocale.MR_IN -> "या फोनवर गूगल मॅप्स उपलब्ध नाही."
            }
            is NavigationLaunchOutcome.LaunchError -> outcome.message
        }
    }

    private suspend fun handleVisualQuestionWithLocale(
        question: String,
        locale: SupportedTtsLocale,
        isOnline: Boolean
    ): Pair<String, SupportedTtsLocale> {
        val coordinator = visualPipelineCoordinator
        if (coordinator != null) {
            val res = coordinator.answerVisualQuestionFromFreshFrame(question, locale, isOnline)
            return res.spokenText to res.preferredSpeechLocale
        }
        return handleVisualQuestion(question, locale) to locale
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
