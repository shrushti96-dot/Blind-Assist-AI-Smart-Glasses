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
import com.example.blindassistcompanion.domain.repository.EmergencySettingsRepository
import com.example.blindassistcompanion.domain.repository.GenerativeAiRepository
import com.example.blindassistcompanion.domain.repository.NoSpeechTimeoutException
import com.example.blindassistcompanion.domain.repository.SosPlatformGateway
import com.example.blindassistcompanion.domain.repository.TtsPreferencesRepository
import com.example.blindassistcompanion.domain.repository.WhisperModelManager
import com.example.blindassistcompanion.domain.speech.AccessibleReadingController
import com.example.blindassistcompanion.domain.speech.HybridSpeechResult
import com.example.blindassistcompanion.domain.speech.OfflineSetupRequiredException
import com.example.blindassistcompanion.domain.speech.SpeechRecognitionManager
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.UncertainRecognitionException
import com.example.blindassistcompanion.domain.speech.UnifiedLanguageManager
import com.example.blindassistcompanion.domain.speech.VoiceCommandIntent
import com.example.blindassistcompanion.domain.speech.VoiceCommandRouter
import com.example.blindassistcompanion.domain.speech.WarningTemplateKey
import com.example.blindassistcompanion.domain.speech.WarningTemplates
import com.example.blindassistcompanion.domain.speech.WhisperModelVariant
import com.example.blindassistcompanion.domain.vision.ObstacleAlertMonitor
import com.example.blindassistcompanion.domain.vision.VisualPipelineCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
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
        SupportedTtsLocale.EN_IN -> "I'm listening."
        SupportedTtsLocale.HI_IN -> "मैं सुन रहा हूँ।"
        SupportedTtsLocale.MR_IN -> "मी ऐकत आहे."
    }

    fun welcomeOnce(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "Welcome to NeuroEdge, your intelligent companion. Tap once and ask me anything you need."
        SupportedTtsLocale.HI_IN -> "न्यूरोएज में आपका स्वागत है। मैं आपका स्मार्ट साथी हूँ। एक बार टैप करें और अपना सवाल पूछें।"
        SupportedTtsLocale.MR_IN -> "न्यूरोएजमध्ये आपले स्वागत आहे. मी तुमचा स्मार्ट सहाय्यक आहे. एकदा टॅप करा आणि तुमचा प्रश्न विचारा."
    }

    fun assistantReady(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "Ready."
        SupportedTtsLocale.HI_IN -> "तैयार हूँ।"
        SupportedTtsLocale.MR_IN -> "तयार आहे."
    }

    fun listening(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "I'm listening."
        SupportedTtsLocale.HI_IN -> "मैं सुन रहा हूँ।"
        SupportedTtsLocale.MR_IN -> "मी ऐकत आहे."
    }

    fun processingDelayed(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "Let me check."
        SupportedTtsLocale.HI_IN -> "एक मिनट, देखता हूँ।"
        SupportedTtsLocale.MR_IN -> "थांबा, पाहतो."
    }

    fun stopped(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "Okay, stopping now."
        SupportedTtsLocale.HI_IN -> "ठीक है, रुक रहा हूँ।"
        SupportedTtsLocale.MR_IN -> "ठीक आहे, थांबत आहे."
    }

    fun speechNotUnderstood(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "I couldn't hear that clearly. Please try again."
        SupportedTtsLocale.HI_IN -> "मुझे स्पष्ट सुनाई नहीं दिया। कृपया फिर से बोलें।"
        SupportedTtsLocale.MR_IN -> "मला नीट ऐकू आले नाही. कृपया पुन्हा बोला."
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

    fun sessionTimedOut(locale: SupportedTtsLocale): String = when (locale) {
        SupportedTtsLocale.EN_IN -> "Listening ended due to inactivity."
        SupportedTtsLocale.HI_IN -> "निष्क्रियता के कारण असिस्टेंट सुनना बंद हो गया है।"
        SupportedTtsLocale.MR_IN -> "निष्क्रियतेमुळे असिस्टंट ऐकणे थांबले आहे."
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
    defaultConversationMode: Boolean = false,
    private val accessibleReadingController: AccessibleReadingController? = null,
    private val obstacleAlertMonitor: ObstacleAlertMonitor? = null,
    private val emergencySettingsRepository: EmergencySettingsRepository? = null,
    private val unifiedLanguageManager: UnifiedLanguageManager = UnifiedLanguageManager(ttsPreferencesRepository)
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
        visualPipelineCoordinator: VisualPipelineCoordinator,
        accessibleReadingController: AccessibleReadingController,
        obstacleAlertMonitor: ObstacleAlertMonitor,
        emergencySettingsRepository: EmergencySettingsRepository,
        unifiedLanguageManager: UnifiedLanguageManager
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
        defaultConversationMode = true,
        accessibleReadingController = accessibleReadingController,
        obstacleAlertMonitor = obstacleAlertMonitor,
        emergencySettingsRepository = emergencySettingsRepository,
        unifiedLanguageManager = unifiedLanguageManager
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

    private val hasAnnouncedSessionWelcome = java.util.concurrent.atomic.AtomicBoolean(false)

    fun announceWelcomeIfNeeded() {
        if (!hasAnnouncedSessionWelcome.compareAndSet(false, true)) return
        val locale = unifiedLanguageManager.resolveInteractionLocale()
        val msg = LocalizedAssistiveMessages.welcomeOnce(locale)
        _statusText.value = msg
        audioArbitrator.announce(AudioPriority.GENERAL_FEEDBACK, msg, locale, HapticCue.NONE)
    }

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
        audioArbitrator.interruptAndClear()
        bluetoothControlHandler?.startAssistiveMediaSession()
        activeJob = scope.launch {
            runAssistiveLoop(
                onRequestOpenDeviceStatus = onRequestOpenDeviceStatus,
                onRequestOpenSettings = onRequestOpenSettings,
                onRequestConfirmSos = onRequestConfirmSos,
                skipInitialGreeting = false
            )
        }
    }

    /**
     * Allows immediate tactile/button interruption while the assistant is speaking,
     * preserving urgent EMERGENCY safety announcements.
     */
    fun interruptAndListen(
        onRequestOpenDeviceStatus: () -> Unit = {},
        onRequestOpenSettings: () -> Unit = {},
        onRequestConfirmSos: () -> Unit = {}
    ) {
        if (audioArbitrator.activePriority.value == AudioPriority.EMERGENCY) {
            return
        }
        activeJob?.cancel()
        activeJob = null
        visualPipelineCoordinator?.cancelActiveVisualGeneration()
        accessibleReadingController?.stop()
        speechRecognitionManager.stopActiveRecognition()
        audioArbitrator.interruptAndClear()
        if (!isAnySpeechProviderReady()) {
            refreshReadiness()
            return
        }
        bluetoothControlHandler?.startAssistiveMediaSession()
        activeJob = scope.launch {
            runAssistiveLoop(
                onRequestOpenDeviceStatus = onRequestOpenDeviceStatus,
                onRequestOpenSettings = onRequestOpenSettings,
                onRequestConfirmSos = onRequestConfirmSos,
                skipInitialGreeting = true
            )
        }
    }

    fun stopSession() {
        activeJob?.cancel()
        activeJob = null
        visualPipelineCoordinator?.cancelActiveVisualGeneration()
        accessibleReadingController?.stop()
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

    fun announceObstacleAlertsAvailability(
        locale: SupportedTtsLocale = unifiedLanguageManager.resolveInteractionLocale()
    ) {
        val monitor = obstacleAlertMonitor
        if (monitor == null) {
            val msg = LocalizedAssistiveMessages.obstacleDetectorNotOperational(locale)
            _lastResponseText.value = msg
            _statusText.value = msg
            audioArbitrator.announce(AudioPriority.ASSISTANT_RESPONSE, msg, locale, HapticCue.ATTENTION)
            return
        }
        val activeNow = monitor.toggleMonitoring()
        _statusText.value = if (activeNow) "Obstacle alerts active" else "Obstacle alerts stopped"
    }

    fun announceReadTextAvailability(
        locale: SupportedTtsLocale = unifiedLanguageManager.resolveInteractionLocale()
    ) {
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
            val ocr = result.ocrResult
            val reader = accessibleReadingController
            val bargeUtterance = speakAndMonitorBargeIn(
                activeLocale = locale,
                autoDetect = ttsPreferencesRepository.preferences.value.autoDetectLanguage,
                onCancelSpeak = { reader?.stop() }
            ) {
                if (ocr != null && reader != null) {
                    reader.readDocument(ocr, result.preferredSpeechLocale)
                } else {
                    audioArbitrator.announceAndAwait(AudioPriority.ASSISTANT_RESPONSE, result.spokenText, result.preferredSpeechLocale)
                }
            }
            if (bargeUtterance != null) {
                val bargedIntent = VoiceCommandRouter.route(
                    transcript = bargeUtterance.transcript,
                    selectedLocale = SupportedTtsLocale.fromTag(bargeUtterance.localeTag),
                    pendingEmergencyConfirmation = _pendingEmergencyConfirmation.value
                )
                if (bargedIntent is VoiceCommandIntent.StopSpeaking || bargedIntent is VoiceCommandIntent.StopListening) {
                    _state.value = AssistantSessionState.STOPPED
                } else {
                    _state.value = AssistantSessionState.READY
                }
            } else {
                _state.value = AssistantSessionState.READY
            }
        }
    }

    fun executeNavigateHomeAction(speakFeedback: Boolean = true): String {
        val locale = unifiedLanguageManager.resolveInteractionLocale()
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
        onRequestConfirmSos: () -> Unit,
        skipInitialGreeting: Boolean = false
    ) {
        try {
            var keepGoing = _conversationMode.value
            var isFollowUp = skipInitialGreeting
            var consecutiveUncertain = 0
            var listeningInactivityMs = 0L
            var awaitingNavigationDestination = false
            var pendingRecognizedUtterance: HybridSpeechResult? = null
            var lastTurnWasVisual = false
            // In Automatic Multilingual Mode, do not lock initial session greeting to a stale manual locale like Hindi.
            var sessionLocale = unifiedLanguageManager.beginSessionLocale()
            _lastDetectedLocale.value = sessionLocale

            // Automatically connect ESP32-S3 glasses camera when available; announce fallback if lost
            val sourceType = cameraRepository.beginAssistiveCameraSession().getOrNull()
            if (sourceType == com.example.blindassistcompanion.domain.model.CameraSourceType.ESP32_WIFI) {
                val camConnectedMsg = when (sessionLocale) {
                    SupportedTtsLocale.EN_IN -> "Glasses camera connected."
                    SupportedTtsLocale.HI_IN -> "चश्मे का कैमरा जुड़ गया है।"
                    SupportedTtsLocale.MR_IN -> "चष्म्याचा कॅमेरा जोडला गेला आहे."
                }
                audioArbitrator.announce(AudioPriority.GENERAL_FEEDBACK, camConnectedMsg, sessionLocale, HapticCue.NONE)
            } else if (cameraRepository.consumeSourceFallbackEvent() != null) {
                val fallbackMsg = when (sessionLocale) {
                    SupportedTtsLocale.EN_IN -> "Glasses camera disconnected. Using phone camera fallback."
                    SupportedTtsLocale.HI_IN -> "चश्मे का कैमरा डिस्कनेक्ट है। फोन कैमरा उपयोग हो रहा है।"
                    SupportedTtsLocale.MR_IN -> "चष्म्याचा कॅमेरा डिस्कनेक्ट आहे. फोन कॅमेरा वापरला जात आहे."
                }
                audioArbitrator.announce(AudioPriority.DEVICE_FAILURE, fallbackMsg, sessionLocale, HapticCue.ATTENTION)
            }

            do {
                val prefs = ttsPreferencesRepository.preferences.value
                val autoDetect = prefs.autoDetectLanguage
                val inactivityLimitMs = prefs.sessionInactivityTimeoutSec * 1_000L
                if (!autoDetect) {
                    sessionLocale = prefs.preferredLocale
                    unifiedLanguageManager.updateFromUtterance(sessionLocale)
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

                val wavFile = File(cacheDirProvider(), "assistive_turn_pcm16.wav")
                val listenTurnStartMs = System.currentTimeMillis()
                var delayCueJob: Job? = null

                val sttRes: Result<HybridSpeechResult> = if (pendingRecognizedUtterance != null) {
                    val next = pendingRecognizedUtterance!!
                    pendingRecognizedUtterance = null
                    Result.success(next)
                } else {
                    // Speak activation prompt once on manual tap; use subtle accessible chime on auto follow-up.
                    if (!isFollowUp) {
                        _state.value = AssistantSessionState.SPEAKING
                        val greeting = LocalizedAssistiveMessages.activationGreeting(sessionLocale)
                        _statusText.value = greeting
                        if (keepGoing) {
                            pendingRecognizedUtterance = speakAndMonitorBargeIn(
                                activeLocale = sessionLocale,
                                autoDetect = autoDetect
                            ) {
                                audioArbitrator.announceAndAwait(
                                    AudioPriority.GENERAL_FEEDBACK,
                                    greeting,
                                    sessionLocale,
                                    HapticCue.LISTENING_START
                                )
                            }
                        } else {
                            audioArbitrator.announceAndAwait(
                                AudioPriority.GENERAL_FEEDBACK,
                                greeting,
                                sessionLocale,
                                HapticCue.LISTENING_START
                            )
                        }
                        if (pendingRecognizedUtterance == null) {
                            delay(90L)
                        }
                    } else {
                        audioArbitrator.playFeedbackCue(HapticCue.LISTENING_START)
                        delay(70L)
                    }

                    if (pendingRecognizedUtterance != null) {
                        val barged = pendingRecognizedUtterance!!
                        pendingRecognizedUtterance = null
                        Result.success(barged)
                    } else {
                        runCatching {
                            Log.d("NeuroEdgeBargeTrace", "LISTENING_RESUMED t=${System.nanoTime() / 1_000_000L} locale=${sessionLocale.tag}")
                        }
                        speechRecognitionManager.recognizeSingleUtterance(
                            locale = sessionLocale,
                            outputWavFile = wavFile,
                            onCaptureStarted = {
                                runCatching { Log.d(TAG, "Microphone capture confirmed started (fallback=${sessionLocale.tag})") }
                                _state.value = AssistantSessionState.LISTENING
                                _statusText.value = LocalizedAssistiveMessages.listening(sessionLocale)
                            },
                            onProcessingStarted = {
                                runCatching { Log.d(TAG, "End-of-speech captured; processing speech (fallback=${sessionLocale.tag})") }
                                _state.value = AssistantSessionState.PROCESSING
                                _statusText.value = LocalizedAssistiveMessages.processingDelayed(sessionLocale)
                            },
                            autoDetectLanguage = autoDetect
                        )
                    }
                }

                if (sttRes.isFailure) {
                    delayCueJob?.cancel()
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
                    if (err is NoSpeechTimeoutException) {
                        val turnElapsed = (System.currentTimeMillis() - listenTurnStartMs).coerceAtLeast(1_000L)
                        listeningInactivityMs += turnElapsed
                        runCatching {
                            Log.d(TAG, "Silent listen turn (${turnElapsed}ms); cumulative inactivity=${listeningInactivityMs}/${inactivityLimitMs}ms")
                        }
                        if (!_conversationMode.value || listeningInactivityMs >= inactivityLimitMs) {
                            val timeoutMsg = LocalizedAssistiveMessages.sessionTimedOut(sessionLocale)
                            _state.value = AssistantSessionState.SPEAKING
                            _statusText.value = timeoutMsg
                            audioArbitrator.announceAndAwait(AudioPriority.ASSISTANT_RESPONSE, timeoutMsg, sessionLocale, HapticCue.STOPPED)
                            _state.value = AssistantSessionState.STOPPED
                            return
                        }
                        isFollowUp = true
                        continue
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

                listeningInactivityMs = 0L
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
                unifiedLanguageManager.updateFromUtterance(activeLocale)

                runCatching {
                    Log.d(
                        TAG,
                        "Recognized [${recognized.providerLabel}] detected=${recognized.detectedLanguageCode} effective=${activeLocale.tag} conf=${recognized.detectionConfidence} latency=${recognized.recognitionLatencyMs}ms len=${recognized.transcript.length}"
                    )
                }
                _lastTranscript.value = recognized.transcript
                _state.value = AssistantSessionState.PROCESSING
                _statusText.value = LocalizedAssistiveMessages.processingDelayed(activeLocale)

                val fromOfflineWhisper = recognized.engineType.name.contains("WHISPER")
                val rawIntent = VoiceCommandRouter.route(
                    transcript = recognized.transcript,
                    selectedLocale = activeLocale,
                    fromOfflineWhisper = fromOfflineWhisper,
                    enforceStrictDevanagari = fromOfflineWhisper && !autoDetect,
                    pendingEmergencyConfirmation = _pendingEmergencyConfirmation.value
                )
                val intent = if (awaitingNavigationDestination && rawIntent is VoiceCommandIntent.FreeformAssistantQuestion) {
                    awaitingNavigationDestination = false
                    VoiceCommandIntent.NavigateToDestination(recognized.transcript.trim())
                } else {
                    if (rawIntent !is VoiceCommandIntent.AskNavigationDestination) {
                        awaitingNavigationDestination = false
                    }
                    rawIntent
                }

                var continueSession = _conversationMode.value
                var responseSpeechLocale = activeLocale
                var isRepeatableContent = true
                val reply: String? = when (intent) {
                    is VoiceCommandIntent.StopListening -> {
                        delayCueJob?.cancel()
                        accessibleReadingController?.stop()
                        isRepeatableContent = false
                        val bye = LocalizedAssistiveMessages.stopped(activeLocale)
                        _state.value = AssistantSessionState.SPEAKING
                        _statusText.value = bye
                        audioArbitrator.announceAndAwait(AudioPriority.ASSISTANT_RESPONSE, bye, activeLocale, HapticCue.STOPPED)
                        _state.value = AssistantSessionState.STOPPED
                        return
                    }
                    is VoiceCommandIntent.StopSpeaking -> {
                        delayCueJob?.cancel()
                        accessibleReadingController?.stop()
                        audioArbitrator.interruptAndClear()
                        _state.value = AssistantSessionState.STOPPED
                        _statusText.value = LocalizedAssistiveMessages.stopped(activeLocale)
                        return
                    }
                    is VoiceCommandIntent.PauseReading -> {
                        delayCueJob?.cancel()
                        accessibleReadingController?.pause()
                        isRepeatableContent = false
                        when (activeLocale) {
                            SupportedTtsLocale.EN_IN -> "Reading paused. Say continue reading to resume."
                            SupportedTtsLocale.HI_IN -> "पढ़ना रोका गया। जारी रखने के लिए आगे पढ़ो कहें।"
                            SupportedTtsLocale.MR_IN -> "वाचन थांबवले आहे. पुढे सुरू ठेवण्यासाठी पुढे वाचा म्हणा."
                        }
                    }
                    is VoiceCommandIntent.ContinueReading -> {
                        delayCueJob?.cancel()
                        isRepeatableContent = false
                        _state.value = AssistantSessionState.SPEAKING
                        accessibleReadingController?.continueReading(activeLocale)
                        null
                    }
                    is VoiceCommandIntent.RepeatReading -> {
                        delayCueJob?.cancel()
                        isRepeatableContent = false
                        _state.value = AssistantSessionState.SPEAKING
                        accessibleReadingController?.repeatDocument(activeLocale)
                        null
                    }
                    is VoiceCommandIntent.RepeatLastResponse -> {
                        delayCueJob?.cancel()
                        isRepeatableContent = false
                        _state.value = AssistantSessionState.SPEAKING
                        audioArbitrator.repeatLastResponseAndAwait(activeLocale)
                        null
                    }
                    is VoiceCommandIntent.EmergencyHelp -> {
                        delayCueJob?.cancel()
                        isRepeatableContent = false
                        val prefsSnapshot = emergencySettingsRepository?.preferences?.value
                        val hasConsent = prefsSnapshot?.autoEmergencyConsentGranted == true ||
                            prefsSnapshot?.dryRunMode == true
                        runCatching {
                            Log.d("NeuroEdgeBargeTrace", "INTENT_DETECTED t=${System.nanoTime() / 1_000_000L} intent=EMERGENCY_HELP consent=$hasConsent")
                        }
                        if (hasConsent) {
                            continueSession = false
                            runCatching {
                                Log.d("NeuroEdgeBargeTrace", "EMERGENCY_PRIORITY_ACCEPTED t=${System.nanoTime() / 1_000_000L}")
                            }
                            val autoMsg = when (activeLocale) {
                                SupportedTtsLocale.EN_IN -> "Emergency priority activated. Starting SOS alert."
                                SupportedTtsLocale.HI_IN -> "आपातकालीन एसओएस तुरंत शुरू हो रहा है।"
                                SupportedTtsLocale.MR_IN -> "आपत्कालीन एसओएस तातडीने सुरू होत आहे."
                            }
                            _state.value = AssistantSessionState.SPEAKING
                            _statusText.value = autoMsg
                            audioArbitrator.announceAndAwait(AudioPriority.EMERGENCY, autoMsg, activeLocale, HapticCue.URGENT_WARNING)
                            runCatching {
                                Log.d("NeuroEdgeBargeTrace", "SOS_DISPATCH_STARTED t=${System.nanoTime() / 1_000_000L}")
                            }
                            onRequestConfirmSos()
                            null
                        } else {
                            _pendingEmergencyConfirmation.value = true
                            val prompt = LocalizedAssistiveMessages.emergencyConfirmationPrompt(activeLocale)
                            _state.value = AssistantSessionState.SPEAKING
                            _statusText.value = prompt
                            _lastResponseText.value = prompt
                            audioArbitrator.announceAndAwait(AudioPriority.EMERGENCY, prompt, activeLocale, HapticCue.URGENT_WARNING)
                            null
                        }
                    }
                    is VoiceCommandIntent.ConfirmEmergency -> {
                        delayCueJob?.cancel()
                        isRepeatableContent = false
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
                        delayCueJob?.cancel()
                        isRepeatableContent = false
                        _pendingEmergencyConfirmation.value = false
                        LocalizedAssistiveMessages.emergencyCancelled(activeLocale)
                    }
                    is VoiceCommandIntent.ChangePreferredLanguage -> {
                        ttsPreferencesRepository.setPreferredLocale(intent.targetLocale)
                        sessionLocale = intent.targetLocale
                        _lastDetectedLocale.value = intent.targetLocale
                        unifiedLanguageManager.updateFromUtterance(intent.targetLocale)
                        LocalizedAssistiveMessages.assistantReady(intent.targetLocale)
                    }
                    is VoiceCommandIntent.DescribeSurroundings -> {
                        lastTurnWasVisual = true
                        pendingRecognizedUtterance = handleStreamingVisualQuestion(
                            question = recognized.transcript,
                            locale = activeLocale,
                            isOnline = isOnline,
                            continueSession = continueSession,
                            autoDetect = autoDetect
                        )
                        isRepeatableContent = false
                        null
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
                        val monitor = obstacleAlertMonitor
                        if (monitor != null) {
                            isRepeatableContent = false
                            monitor.startMonitoring()
                            null
                        } else {
                            LocalizedAssistiveMessages.obstacleDetectorNotOperational(activeLocale)
                        }
                    }
                    is VoiceCommandIntent.DisableObstacleAlerts -> {
                        obstacleAlertMonitor?.stopMonitoring(announce = false)
                        when (activeLocale) {
                            SupportedTtsLocale.EN_IN -> "Obstacle alerts stopped."
                            SupportedTtsLocale.HI_IN -> "बाधा चेतावनी बंद कर दी गई है।"
                            SupportedTtsLocale.MR_IN -> "अडथळा सूचना थांबवली आहे."
                        }
                    }
                    is VoiceCommandIntent.ReadText -> {
                        val coordinator = visualPipelineCoordinator
                        if (coordinator != null) {
                            val ocrRes = coordinator.readTextFromFreshFrame(activeLocale)
                            responseSpeechLocale = ocrRes.preferredSpeechLocale
                            val ocrDoc = ocrRes.ocrResult
                            val reader = accessibleReadingController
                            if (ocrDoc != null && reader != null) {
                                delayCueJob?.cancel()
                                _lastResponseText.value = ocrRes.spokenText
                                _statusText.value = ocrRes.spokenText
                                _state.value = AssistantSessionState.SPEAKING
                                if (continueSession && _conversationMode.value) {
                                    pendingRecognizedUtterance = speakAndMonitorBargeIn(
                                        activeLocale = activeLocale,
                                        autoDetect = autoDetect,
                                        onCancelSpeak = { reader.stop() }
                                    ) {
                                        reader.readDocument(ocrDoc, ocrRes.preferredSpeechLocale)
                                    }
                                } else {
                                    reader.readDocument(ocrDoc, ocrRes.preferredSpeechLocale)
                                }
                                null
                            } else {
                                ocrRes.spokenText
                            }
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
                    is VoiceCommandIntent.AskNavigationDestination -> {
                        awaitingNavigationDestination = true
                        when (activeLocale) {
                            SupportedTtsLocale.EN_IN -> "Where would you like walking directions to?"
                            SupportedTtsLocale.HI_IN -> "आप कहाँ जाना चाहते हैं?"
                            SupportedTtsLocale.MR_IN -> "तुम्हाला कोठे जायचे आहे?"
                        }
                    }
                    is VoiceCommandIntent.NavigateHome -> {
                        isRepeatableContent = false
                        delayCueJob?.cancel()
                        val outcome = if (!isOnline) {
                            NavigationLaunchOutcome.OfflineRequired
                        } else {
                            val preAnnounce = when (activeLocale) {
                                SupportedTtsLocale.EN_IN -> "Starting walking directions to Home in Google Maps."
                                SupportedTtsLocale.HI_IN -> "घर के लिए गूगल मैप्स पैदल नेविगेशन शुरू हो रहा है।"
                                SupportedTtsLocale.MR_IN -> "घराकडे गूगल मॅप्स पायी नेव्हिगेशन सुरू होत आहे."
                            }
                            _state.value = AssistantSessionState.SPEAKING
                            _statusText.value = preAnnounce
                            audioArbitrator.announceAndAwait(AudioPriority.ASSISTANT_RESPONSE, preAnnounce, activeLocale)
                            navigationCoordinator?.launchWalkingNavigationToHome(isOnline)
                                ?: NavigationLaunchOutcome.MapsUnavailable
                        }
                        if (outcome is NavigationLaunchOutcome.Launched) {
                            continueSession = false
                            null
                        } else {
                            formatNavigationOutcome(outcome, "Home", activeLocale)
                        }
                    }
                    is VoiceCommandIntent.NavigateToDestination -> {
                        isRepeatableContent = false
                        delayCueJob?.cancel()
                        val outcome = if (!isOnline) {
                            NavigationLaunchOutcome.OfflineRequired
                        } else {
                            val preAnnounce = when (activeLocale) {
                                SupportedTtsLocale.EN_IN -> "Starting walking directions to ${intent.destinationQuery} in Google Maps."
                                SupportedTtsLocale.HI_IN -> "${intent.destinationQuery} के लिए गूगल मैप्स पैदल नेविगेशन शुरू हो रहा है।"
                                SupportedTtsLocale.MR_IN -> "${intent.destinationQuery} साठी गूगल मॅप्स पायी नेव्हिगेशन सुरू होत आहे."
                            }
                            _state.value = AssistantSessionState.SPEAKING
                            _statusText.value = preAnnounce
                            audioArbitrator.announceAndAwait(AudioPriority.ASSISTANT_RESPONSE, preAnnounce, activeLocale)
                            navigationCoordinator?.launchWalkingNavigation(intent.destinationQuery, isOnline)
                                ?: NavigationLaunchOutcome.MapsUnavailable
                        }
                        if (outcome is NavigationLaunchOutcome.Launched) {
                            continueSession = false
                            null
                        } else {
                            formatNavigationOutcome(outcome, intent.destinationQuery, activeLocale)
                        }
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
                    is VoiceCommandIntent.LiveKnowledgeQuestion -> {
                        if (!isOnline) {
                            when (activeLocale) {
                                SupportedTtsLocale.EN_IN -> "Live weather, news, or current facts require an internet connection."
                                SupportedTtsLocale.HI_IN -> "ताजा मौसम, समाचार या वर्तमान जानकारी के लिए इंटरनेट आवश्यक है।"
                                SupportedTtsLocale.MR_IN -> "सध्याचे हवामान, बातम्या किंवा ताजी माहिती यासाठी इंटरनेट आवश्यक आहे."
                            }
                        } else if (generativeAiRepository.isConfigured) {
                            val langName = when (activeLocale) {
                                SupportedTtsLocale.HI_IN -> "Hindi"
                                SupportedTtsLocale.MR_IN -> "Marathi"
                                SupportedTtsLocale.EN_IN -> "English"
                            }
                            val res = generativeAiRepository.askAssistant(
                                ByteArray(0),
                                "Answer this current factual question concisely in 1 or 2 sentences in $langName. Do not invent facts if unsure. Question: \"${intent.question}\""
                            )
                            res.getOrElse {
                                when (activeLocale) {
                                    SupportedTtsLocale.EN_IN -> "Live information lookup could not complete right now."
                                    SupportedTtsLocale.HI_IN -> "अभी ऑनलाइन जानकारी प्राप्त नहीं हो सकी।"
                                    SupportedTtsLocale.MR_IN -> "सध्या ऑनलाइन माहिती मिळू शकली नाही."
                                }
                            }
                        } else {
                            when (activeLocale) {
                                SupportedTtsLocale.EN_IN -> "Online assistant key is not configured for live internet facts."
                                SupportedTtsLocale.HI_IN -> "ताजा ऑनलाइन जानकारी के लिए ऑनलाइन एआई कुंजी सेट नहीं है।"
                                SupportedTtsLocale.MR_IN -> "ताज्या ऑनलाइन माहितीसाठी ऑनलाइन एआय की सेट केलेली नाही."
                            }
                        }
                    }
                    is VoiceCommandIntent.FreeformAssistantQuestion -> {
                        val localQuick = handleGeneralNonVisualQuestion(intent.question, activeLocale)
                        if (localQuick != null) {
                            lastTurnWasVisual = false
                            localQuick
                        } else if (isVisualCameraQuestion(intent.question, lastTurnWasVisual)) {
                            lastTurnWasVisual = true
                            pendingRecognizedUtterance = handleStreamingVisualQuestion(
                                question = intent.question,
                                locale = activeLocale,
                                isOnline = isOnline,
                                continueSession = continueSession,
                                autoDetect = autoDetect
                            )
                            isRepeatableContent = false
                            null
                        } else {
                            lastTurnWasVisual = false
                            val coordinator = visualPipelineCoordinator
                            if (coordinator != null) {
                                val gkRes = coordinator.answerGeneralQuestion(intent.question, activeLocale, isOnline)
                                responseSpeechLocale = gkRes.preferredSpeechLocale
                                gkRes.spokenText
                            } else {
                                handleVisualQuestionWithLocale(intent.question, activeLocale, isOnline).let {
                                    responseSpeechLocale = it.second
                                    it.first
                                }
                            }
                        }
                    }
                }

                delayCueJob?.cancel()

                if (!reply.isNullOrBlank() && intent !is VoiceCommandIntent.EmergencyHelp) {
                    _lastResponseText.value = reply
                    _statusText.value = reply
                    if (isRepeatableContent) {
                        audioArbitrator.setRepeatableResponse(reply, responseSpeechLocale)
                    }
                    _state.value = AssistantSessionState.SPEAKING
                    if (continueSession && _conversationMode.value) {
                        pendingRecognizedUtterance = speakAndMonitorBargeIn(
                            activeLocale = activeLocale,
                            autoDetect = autoDetect
                        ) {
                            audioArbitrator.announceAndAwait(AudioPriority.ASSISTANT_RESPONSE, reply, responseSpeechLocale)
                        }
                        if (pendingRecognizedUtterance == null) delay(120L)
                    } else {
                        audioArbitrator.announceAndAwait(AudioPriority.ASSISTANT_RESPONSE, reply, responseSpeechLocale)
                        delay(150L)
                    }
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
            speechRecognitionManager.stopActiveRecognition()
            bluetoothControlHandler?.stopAssistiveMediaSession()
            if (obstacleAlertMonitor?.isMonitoring?.value != true) {
                runCatching {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                        cameraRepository.endAssistiveCameraSession()
                    }
                }
            }
        }
    }

    private suspend fun speakAndMonitorBargeIn(
        activeLocale: SupportedTtsLocale,
        autoDetect: Boolean,
        onCancelSpeak: () -> Unit = {},
        speakBlock: suspend () -> Unit
    ): HybridSpeechResult? {
        val ttsJob = scope.launch { speakBlock() }
        val bargeRes = try {
            speechRecognitionManager.captureAndRecognizeDuringPlayback(
                locale = activeLocale,
                outputWavFile = File(cacheDirProvider(), "assistive_bargein_pcm16.wav"),
                isTtsStillSpeaking = { ttsJob.isActive },
                isBluetoothAudioConnected = audioArbitrator.isBluetoothAudioConnected.value,
                onBargeInDetected = {
                    onCancelSpeak()
                    audioArbitrator.interruptAndClear()
                    ttsJob.cancel()
                    _state.value = AssistantSessionState.LISTENING
                    _statusText.value = LocalizedAssistiveMessages.listening(activeLocale)
                },
                onProcessingStarted = {
                    _state.value = AssistantSessionState.PROCESSING
                    _statusText.value = LocalizedAssistiveMessages.processingDelayed(activeLocale)
                },
                autoDetectLanguage = autoDetect
            )
        } catch (t: Throwable) {
            ttsJob.cancel()
            throw t
        }
        ttsJob.join()
        return bargeRes.getOrNull()
    }

    private fun isVisualCameraQuestion(question: String, hadRecentVisualTurn: Boolean): Boolean {
        val q = question.lowercase()
        val hasVisualWords = listOf(
            "see", "front", "look", "around", "describe", "surrounding", "surroundings", "ahead",
            "camera", "object", "color", "colour",
            "read", "text", "board", "sign", "label", "person", "who is", "wearing", "photo",
            "shirt", "kurta", "dress", "cloth", "pattern", "stripe", "button", "cupboard", "room",
            "handwriting", "writing", "holding", "this", "there", "table", "chair", "bottle", "door",
            "सामने", "क्या है", "देखो", "रंग", "पढ़", "कपड़", "शर्ट", "कुर्ता", "अलमारी", "कमरा", "लिखा", "हाथ",
            "समोर", "काय आहे", "बघ", "वाच", "कापड", "कपडे", "रंग", "लिहिले"
        ).any { q.contains(it) }
        if (hasVisualWords) return true
        if (hadRecentVisualTurn && listOf("it", "that", "more", "detail", "again", "else", "वह", "उसका", "इसमें", "त्याचा", "अजून").any { q.contains(it) }) {
            return true
        }
        return false
    }

    private fun handleGeneralNonVisualQuestion(question: String, locale: SupportedTtsLocale): String? {
        val q = question.lowercase()
        val hasVisualIntent = listOf(
            "see", "front", "look", "around", "describe", "surrounding", "surroundings", "ahead",
            "camera", "object", "color", "colour",
            "read", "text", "board", "sign", "label", "person", "who is", "wearing", "photo",
            "shirt", "kurta", "dress", "cloth", "pattern", "stripe", "button", "cupboard", "room", "handwriting", "writing",
            "सामने", "क्या है", "देखो", "रंग", "पढ़", "कपड़", "शर्ट", "कुर्ता", "अलमारी", "कमरा",
            "समोर", "काय आहे", "बघ", "वाच", "कापड", "कपडे"
        ).any { q.contains(it) }
        if (hasVisualIntent) return null

        return when {
            q.contains("time") || q.contains("कितने बजे") || q.contains("किती वाजले") -> {
                val timeStr = java.text.SimpleDateFormat("h:mm a", Locale.getDefault()).format(java.util.Date())
                when (locale) {
                    SupportedTtsLocale.EN_IN -> "The current time is $timeStr."
                    SupportedTtsLocale.HI_IN -> "अभी समय $timeStr है।"
                    SupportedTtsLocale.MR_IN -> "सध्याची वेळ $timeStr आहे."
                }
            }
            q.contains("date") || q.contains("today") || q.contains("तारीख") -> {
                val dateStr = java.text.SimpleDateFormat("EEEE, d MMMM yyyy", Locale.getDefault()).format(java.util.Date())
                when (locale) {
                    SupportedTtsLocale.EN_IN -> "Today is $dateStr."
                    SupportedTtsLocale.HI_IN -> "आज $dateStr है।"
                    SupportedTtsLocale.MR_IN -> "आज $dateStr आहे."
                }
            }
            q.contains("who are you") || q.contains("your name") || q.contains("तुम कौन हो") || q.contains("तू कोण") -> {
                when (locale) {
                    SupportedTtsLocale.EN_IN -> "I am NeuroEdge, your offline-first assistive companion. I can detect objects, read text, navigate, and send emergency alerts."
                    SupportedTtsLocale.HI_IN -> "मैं न्यूरोएज हूँ, आपका सहायक साथी। मैं वस्तुएं पहचान सकता हूँ, टेक्स्ट पढ़ सकता हूँ, नेविगेट कर सकता हूँ और आपातकालीन मदद भेज सकता हूँ।"
                    SupportedTtsLocale.MR_IN -> "मी न्यूरोएज आहे, तुमचा मदतनीस साथी. मी वस्तू ओळखू शकतो, मजकूर वाचू शकतो, नेव्हिगेट करू शकतो आणि आपत्कालीन मदत पाठवू शकतो."
                }
            }
            else -> null
        }
    }

    private fun formatNavigationOutcome(
        outcome: NavigationLaunchOutcome,
        destinationFallback: String,
        locale: SupportedTtsLocale
    ): String {
        return when (outcome) {
            is NavigationLaunchOutcome.Launched -> when (locale) {
                SupportedTtsLocale.EN_IN -> "I've opened directions to ${outcome.destinationLabel} in Google Maps for you."
                SupportedTtsLocale.HI_IN -> "मैंने ${outcome.destinationLabel} के लिए गूगल मैप्स में रास्ता खोल दिया है।"
                SupportedTtsLocale.MR_IN -> "मी ${outcome.destinationLabel} साठी गूगल मॅप्समध्ये मार्ग सुरू केला आहे."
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

    private suspend fun handleStreamingVisualQuestion(
        question: String,
        locale: SupportedTtsLocale,
        isOnline: Boolean,
        continueSession: Boolean,
        autoDetect: Boolean
    ): HybridSpeechResult? {
        val coordinator = visualPipelineCoordinator
        if (coordinator == null) {
            val fallback = handleVisualQuestion(question, locale)
            _lastResponseText.value = fallback
            _statusText.value = fallback
            audioArbitrator.setRepeatableResponse(fallback, locale)
            _state.value = AssistantSessionState.SPEAKING
            return if (continueSession && _conversationMode.value) {
                speakAndMonitorBargeIn(locale, autoDetect) {
                    audioArbitrator.announceAndAwait(AudioPriority.ASSISTANT_RESPONSE, fallback, locale)
                }
            } else {
                audioArbitrator.announceAndAwait(AudioPriority.ASSISTANT_RESPONSE, fallback, locale)
                null
            }
        }

        val chunkQueue = kotlinx.coroutines.channels.Channel<Pair<String, SupportedTtsLocale>?>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        var abortedByUser = false
        val speakJob = scope.launch {
            var isFirst = true
            for (item in chunkQueue) {
                if (item == null || abortedByUser) break
                val (sentence, chunkLocale) = item
                _state.value = AssistantSessionState.SPEAKING
                _statusText.value = sentence
                audioArbitrator.announceQueuedChunkAndAwait(
                    priority = AudioPriority.ASSISTANT_RESPONSE,
                    text = sentence,
                    locale = chunkLocale,
                    flushQueue = isFirst
                )
                isFirst = false
            }
        }

        val bargeMonitorJob = if (continueSession && _conversationMode.value) {
            scope.async {
                speechRecognitionManager.captureAndRecognizeDuringPlayback(
                    locale = locale,
                    outputWavFile = File(cacheDirProvider(), "assistive_bargein_pcm16.wav"),
                    isTtsStillSpeaking = { speakJob.isActive },
                    isBluetoothAudioConnected = audioArbitrator.isBluetoothAudioConnected.value,
                    onBargeInDetected = {
                        abortedByUser = true
                        coordinator.cancelActiveVisualGeneration()
                        audioArbitrator.interruptAndClear()
                        chunkQueue.close()
                        speakJob.cancel()
                        _state.value = AssistantSessionState.LISTENING
                        _statusText.value = LocalizedAssistiveMessages.listening(locale)
                    },
                    onProcessingStarted = {
                        _state.value = AssistantSessionState.PROCESSING
                        _statusText.value = LocalizedAssistiveMessages.processingDelayed(locale)
                    },
                    autoDetectLanguage = autoDetect
                ).getOrNull()
            }
        } else null

        val fullRes = coordinator.answerVisualQuestionStreaming(
            userQuestion = question,
            locale = locale,
            isOnline = isOnline
        ) { sentence, chunkLocale ->
            if (!abortedByUser) {
                chunkQueue.trySend(sentence to chunkLocale)
            }
        }
        chunkQueue.trySend(null)
        chunkQueue.close()
        speakJob.join()

        if (!abortedByUser) {
            _lastResponseText.value = fullRes.spokenText
            _statusText.value = fullRes.spokenText
            audioArbitrator.setRepeatableResponse(fullRes.spokenText, fullRes.preferredSpeechLocale)
        }
        return bargeMonitorJob?.await()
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
