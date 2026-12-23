package com.example.blindassistcompanion.presentation.dashboard

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.blindassistcompanion.BuildConfig
import com.example.blindassistcompanion.service.NeuroEdgeAssistiveService
import com.example.blindassistcompanion.data.performance.Stage3RuntimeMetrics
import com.example.blindassistcompanion.data.performance.SystemResourceGovernor
import com.example.blindassistcompanion.domain.assistant.AssistantSessionState
import com.example.blindassistcompanion.domain.assistant.AssistantSessionStateMachine
import com.example.blindassistcompanion.domain.audio.AudioArbitrator
import com.example.blindassistcompanion.domain.audio.AudioPriority
import com.example.blindassistcompanion.domain.audio.HapticCue
import com.example.blindassistcompanion.domain.cloud.CloudGovernancePolicy
import com.example.blindassistcompanion.domain.cloud.CloudQuotaLimits
import com.example.blindassistcompanion.domain.cloud.CloudUsageLedger
import com.example.blindassistcompanion.domain.cloud.CloudUsageRepository
import com.example.blindassistcompanion.domain.hardware.BluetoothControlHandler
import com.example.blindassistcompanion.domain.hardware.GlassesButtonEvent
import com.example.blindassistcompanion.domain.hardware.GlassesConnectionState
import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.model.CameraSourceType
import com.example.blindassistcompanion.domain.repository.CameraRepository
import com.example.blindassistcompanion.domain.repository.GenerativeAiRepository
import com.example.blindassistcompanion.domain.repository.TtsPreferencesRepository
import com.example.blindassistcompanion.domain.repository.WhisperModelManager
import com.example.blindassistcompanion.domain.scene.AiAssistantUseCase
import com.example.blindassistcompanion.domain.scene.DescribeSurroundingsUseCase
import com.example.blindassistcompanion.domain.scene.SceneDescriptionState
import com.example.blindassistcompanion.domain.speech.NormalAssistantStatus
import com.example.blindassistcompanion.domain.speech.SpeechRecognitionManager
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.UnifiedLanguageManager
import com.example.blindassistcompanion.domain.speech.WhisperModelLifecycleState
import com.example.blindassistcompanion.domain.speech.WhisperModelState
import com.example.blindassistcompanion.domain.speech.WhisperModelVariant
import com.example.blindassistcompanion.domain.vision.GemmaModelInfo
import com.example.blindassistcompanion.domain.vision.ObstacleAlertMonitor
import com.example.blindassistcompanion.domain.vision.OfflineVisualAiEngine
import com.example.blindassistcompanion.domain.vision.VisualPipelineCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

data class DashboardUiState(
    val cameraConnectionState: CameraConnectionState = CameraConnectionState.Disconnected,
    val cameraSourceType: CameraSourceType = CameraSourceType.ESP32_WIFI,
    val isSampleTestMode: Boolean = false,
    val cameraStatusLabel: String = "Disconnected",
    val cameraFpsLabel: String = "Unavailable",
    val cameraLatencyLabel: String = "Unavailable",
    val batteryLabel: String = "Unavailable",
    val aiEngineLabel: String = "Not configured",
    val selectedLocale: SupportedTtsLocale = SupportedTtsLocale.EN_IN,
    val autoDetectLanguage: Boolean = true,
    val detectedLocale: SupportedTtsLocale = SupportedTtsLocale.EN_IN,
    val assistantStatus: NormalAssistantStatus = NormalAssistantStatus.ASSISTANT_READY,
    val modeStatus: NormalAssistantStatus = NormalAssistantStatus.OFFLINE_MODE,
    val needsOneTimeOfflineSetup: Boolean = false,
    val isDownloadingOfflineModel: Boolean = false,
    val offlineDownloadProgress: Float = 0f,
    val offlineSetupError: String? = null,
    val isSarvamSttConfigured: Boolean = false,
    val glassesStatusLabel: String = "Disconnected",
    val isGlassesConnected: Boolean = false,
    val sessionState: AssistantSessionState = AssistantSessionState.READY,
    val sessionStatusText: String = "Assistant ready",
    val lastTranscript: String? = null,
    val lastResponseText: String? = null,
    val conversationMode: Boolean = false,
    val pendingEmergencyConfirmation: Boolean = false,
    val isObstacleMonitoring: Boolean = false
) {
    companion object {
        fun from(
            connectionState: CameraConnectionState,
            sourceType: CameraSourceType,
            isSampleMode: Boolean,
            fps: Float?,
            latencyMs: Long?,
            isCloudAiConfigured: Boolean,
            selectedLocale: SupportedTtsLocale = SupportedTtsLocale.EN_IN,
            autoDetectLanguage: Boolean = true,
            detectedLocale: SupportedTtsLocale = selectedLocale,
            sceneState: SceneDescriptionState = SceneDescriptionState.Idle,
            isOnline: Boolean = false,
            isOfflineModelVerified: Boolean = false,
            isDownloadingModel: Boolean = false,
            downloadProgress: Float = 0f,
            offlineSetupError: String? = null,
            isSarvamConfigured: Boolean = false,
            glassesState: GlassesConnectionState = GlassesConnectionState.DISCONNECTED,
            glassesDeviceName: String? = null,
            sessionState: AssistantSessionState = AssistantSessionState.READY,
            sessionStatusText: String = "Assistant ready",
            lastTranscript: String? = null,
            lastResponseText: String? = null,
            conversationMode: Boolean = false,
            pendingEmergencyConfirmation: Boolean = false
        ): DashboardUiState {
            val cameraLabel = when (connectionState) {
                is CameraConnectionState.Disconnected -> {
                    if (sourceType == CameraSourceType.PHONE_CAMERAX) "Phone Camera (Standby)" else "Disconnected"
                }
                is CameraConnectionState.Connecting -> "Connecting"
                is CameraConnectionState.Connected -> {
                    when (sourceType) {
                        CameraSourceType.SAMPLE_IMAGE -> "Connected (Test Sample)"
                        CameraSourceType.PHONE_CAMERAX -> "Connected (Phone Camera)"
                        CameraSourceType.ESP32_WIFI -> "Connected"
                    }
                }
                is CameraConnectionState.Error -> "Error: ${connectionState.message}"
            }
            val fpsLabel = fps?.let { String.format("%.1f FPS", it) } ?: "Unavailable"
            val latencyLabel = latencyMs?.let { "$it ms" } ?: "Unavailable"
            val aiLabel = when {
                isCloudAiConfigured && isOfflineModelVerified -> "Offline Speech Ready | Cloud Vision Optional"
                isOfflineModelVerified -> "Offline Speech Ready | Visual AI: Pending"
                isCloudAiConfigured -> "Gemini Cloud: Configured (optional)"
                else -> "Not configured"
            }

            val needsSetup = !isOfflineModelVerified
            val assistantStatus = when (sessionState) {
                AssistantSessionState.LISTENING -> NormalAssistantStatus.LISTENING
                AssistantSessionState.PROCESSING,
                AssistantSessionState.SPEAKING -> NormalAssistantStatus.PROCESSING
                else -> when (sceneState) {
                    is SceneDescriptionState.Listening -> NormalAssistantStatus.LISTENING
                    is SceneDescriptionState.AnalyzingScene,
                    is SceneDescriptionState.FetchingImage,
                    is SceneDescriptionState.ConnectingToCamera,
                    is SceneDescriptionState.Speaking -> NormalAssistantStatus.PROCESSING
                    else -> {
                        if (isOfflineModelVerified || (isOnline && isSarvamConfigured)) {
                            NormalAssistantStatus.ASSISTANT_READY
                        } else {
                            NormalAssistantStatus.ONE_TIME_SETUP_REQUIRED
                        }
                    }
                }
            }
            val modeStatus = if (isOnline) {
                NormalAssistantStatus.ONLINE_MODE
            } else {
                NormalAssistantStatus.OFFLINE_MODE
            }
            val glassesLabel = if (glassesState == GlassesConnectionState.CONNECTED) {
                "Connected${glassesDeviceName?.let { " ($it)" } ?: ""}"
            } else {
                "Disconnected"
            }

            return DashboardUiState(
                cameraConnectionState = connectionState,
                cameraSourceType = sourceType,
                isSampleTestMode = isSampleMode,
                cameraStatusLabel = cameraLabel,
                cameraFpsLabel = fpsLabel,
                cameraLatencyLabel = latencyLabel,
                batteryLabel = "Unavailable",
                aiEngineLabel = aiLabel,
                selectedLocale = selectedLocale,
                autoDetectLanguage = autoDetectLanguage,
                detectedLocale = detectedLocale,
                assistantStatus = assistantStatus,
                modeStatus = modeStatus,
                needsOneTimeOfflineSetup = needsSetup,
                isDownloadingOfflineModel = isDownloadingModel,
                offlineDownloadProgress = downloadProgress,
                offlineSetupError = offlineSetupError,
                isSarvamSttConfigured = isSarvamConfigured,
                glassesStatusLabel = glassesLabel,
                isGlassesConnected = glassesState == GlassesConnectionState.CONNECTED,
                sessionState = sessionState,
                sessionStatusText = sessionStatusText,
                lastTranscript = lastTranscript,
                lastResponseText = lastResponseText,
                conversationMode = conversationMode,
                pendingEmergencyConfirmation = pendingEmergencyConfirmation
            )
        }
    }
}

@HiltViewModel
class DashboardViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val cameraRepository: CameraRepository,
    private val generativeAiRepository: GenerativeAiRepository,
    private val describeSurroundingsUseCase: DescribeSurroundingsUseCase,
    private val aiAssistantUseCase: AiAssistantUseCase,
    private val ttsPreferencesRepository: TtsPreferencesRepository,
    private val whisperModelManager: WhisperModelManager,
    private val speechRecognitionManager: SpeechRecognitionManager,
    private val assistantSessionStateMachine: AssistantSessionStateMachine,
    private val bluetoothControlHandler: BluetoothControlHandler,
    private val audioArbitrator: AudioArbitrator,
    private val offlineVisualAiEngine: OfflineVisualAiEngine,
    private val resourceGovernor: SystemResourceGovernor,
    private val cloudUsageRepository: CloudUsageRepository,
    private val obstacleAlertMonitor: ObstacleAlertMonitor,
    private val unifiedLanguageManager: UnifiedLanguageManager,
    private val visualPipelineCoordinator: VisualPipelineCoordinator
) : ViewModel() {

    val runtimeMetrics: StateFlow<Stage3RuntimeMetrics> = resourceGovernor.metrics
    val gemmaModelInfo: StateFlow<GemmaModelInfo> = offlineVisualAiEngine.modelInfo
    val cloudLimits: StateFlow<CloudQuotaLimits> = cloudUsageRepository.limits
    val cloudLedger: StateFlow<CloudUsageLedger> = cloudUsageRepository.ledger
    val isObstacleMonitoring: StateFlow<Boolean> = obstacleAlertMonitor.isMonitoring

    private val _gemmaBenchmarkOutput = MutableStateFlow("Not run yet.")
    val gemmaBenchmarkOutput = _gemmaBenchmarkOutput.asStateFlow()
    private val _isGemmaBenchmarkRunning = MutableStateFlow(false)
    val isGemmaBenchmarkRunning = _isGemmaBenchmarkRunning.asStateFlow()

    private val _esp32DiagOutput = MutableStateFlow("Not run yet.")
    val esp32DiagOutput = _esp32DiagOutput.asStateFlow()
    private val _isEsp32DiagRunning = MutableStateFlow(false)
    val isEsp32DiagRunning = _isEsp32DiagRunning.asStateFlow()

    private val _sceneState = MutableStateFlow<SceneDescriptionState>(SceneDescriptionState.Idle)
    val sceneState = _sceneState.asStateFlow()

    init {
        viewModelScope.launch {
            cameraRepository.autoDiscoverAndConnectIfNearby()
        }
        viewModelScope.launch {
            cameraRepository.consentPromptNotice.collect { notice ->
                if (!notice.isNullOrBlank()) {
                    cameraRepository.consumeConsentPromptNotice()
                    audioArbitrator.announce(
                        AudioPriority.GENERAL_FEEDBACK,
                        notice,
                        unifiedLanguageManager.resolveInteractionLocale(),
                        HapticCue.ATTENTION
                    )
                }
            }
        }
        viewModelScope.launch {
            var prevConnected = false
            cameraRepository.connectionState.collect { st ->
                val isEspConnected = st is CameraConnectionState.Connected &&
                    cameraRepository.activeSourceType.value == CameraSourceType.ESP32_WIFI
                if (isEspConnected && !prevConnected) {
                    withTimeoutOrNull(8_000L) {
                        audioArbitrator.isSpeaking.first { !it }
                    }
                    delay(200L)
                    if (assistantSessionStateMachine.state.value == AssistantSessionState.IDLE) {
                        val loc = unifiedLanguageManager.resolveInteractionLocale()
                        val msg = when (loc) {
                            SupportedTtsLocale.EN_IN -> "Glasses camera connected."
                            SupportedTtsLocale.HI_IN -> "चश्मे का कैमरा जुड़ गया है।"
                            SupportedTtsLocale.MR_IN -> "चष्म्याचा कॅमेरा जोडला गेला आहे."
                        }
                        audioArbitrator.announce(AudioPriority.GENERAL_FEEDBACK, msg, loc, HapticCue.NONE)
                    }
                }
                prevConnected = isEspConnected
            }
        }
        viewModelScope.launch {
            offlineVisualAiEngine.preInitializeInBackground()
        }
        viewModelScope.launch {
            bluetoothControlHandler.buttonEvents.collect { evt ->
                when (evt) {
                    GlassesButtonEvent.MediaPlayPauseToggle -> askAiAssistant()
                    GlassesButtonEvent.MediaStop -> stopOrCancelAssistant()
                }
            }
        }
        viewModelScope.launch {
            combine(
                assistantSessionStateMachine.state,
                obstacleAlertMonitor.isMonitoring
            ) { s, monitoring ->
                monitoring || s == AssistantSessionState.LISTENING ||
                    s == AssistantSessionState.PROCESSING ||
                    s == AssistantSessionState.SPEAKING
            }.collect { active ->
                if (active) {
                    NeuroEdgeAssistiveService.startSafely(appContext)
                } else {
                    NeuroEdgeAssistiveService.stopSafely(appContext)
                }
            }
        }
    }

    private val cameraSnapshotFlow = combine(
        cameraRepository.connectionState,
        cameraRepository.activeSourceType,
        cameraRepository.isSampleMode,
        cameraRepository.measuredFps,
        cameraRepository.measuredLatencyMs
    ) { connectionState, sourceType, isSampleMode, fps, latencyMs ->
        CameraSnapshot(connectionState, sourceType, isSampleMode, fps, latencyMs)
    }

    private val assistantConfigFlow = combine(
        _sceneState,
        ttsPreferencesRepository.preferences,
        whisperModelManager.modelState,
        speechRecognitionManager.isInternetConnected,
        assistantSessionStateMachine.lastDetectedLocale
    ) { scene, prefs, modelState, isOnline, detectedLocale ->
        AssistantConfigSnapshot(
            sceneState = scene,
            locale = prefs.preferredLocale,
            autoDetectLanguage = prefs.autoDetectLanguage,
            detectedLocale = detectedLocale,
            modelState = modelState,
            isOnline = isOnline
        )
    }

    private val sessionFlow = combine(
        combine(
            assistantSessionStateMachine.state,
            assistantSessionStateMachine.statusText,
            assistantSessionStateMachine.lastTranscript,
            assistantSessionStateMachine.lastResponseText
        ) { state, text, transcript, reply ->
            SessionCoreSnapshot(state, text, transcript, reply)
        },
        assistantSessionStateMachine.conversationMode,
        assistantSessionStateMachine.pendingEmergencyConfirmation,
        bluetoothControlHandler.glassesState,
        bluetoothControlHandler.glassesDeviceName
    ) { core, convMode, pendingEmergency, glassesState, glassesName ->
        SessionHardwareSnapshot(core, convMode, pendingEmergency, glassesState, glassesName)
    }

    val uiState: StateFlow<DashboardUiState> = combine(
        cameraSnapshotFlow,
        assistantConfigFlow,
        sessionFlow
    ) { cam, asst, sess ->
        val modelReady = (WhisperModelVariant.TINY_Q5_1 in asst.modelState.installedVariants) ||
            (WhisperModelVariant.BASE_Q5_1 in asst.modelState.installedVariants)
        val isDownloading = asst.modelState.lifecycleState == WhisperModelLifecycleState.DOWNLOADING
        val progress = if (asst.modelState.totalBytes > 0L) {
            (asst.modelState.downloadedBytes.toFloat() / asst.modelState.totalBytes.toFloat()).coerceIn(0f, 1f)
        } else 0f
        val setupErr = if (asst.modelState.lifecycleState == WhisperModelLifecycleState.DOWNLOAD_FAILED) {
            asst.modelState.errorMessage
        } else null

        DashboardUiState.from(
            connectionState = cam.connectionState,
            sourceType = cam.sourceType,
            isSampleMode = cam.isSampleMode,
            fps = cam.fps,
            latencyMs = cam.latencyMs,
            isCloudAiConfigured = generativeAiRepository.isConfigured,
            selectedLocale = asst.locale,
            autoDetectLanguage = asst.autoDetectLanguage,
            detectedLocale = asst.detectedLocale,
            sceneState = asst.sceneState,
            isOnline = asst.isOnline,
            isOfflineModelVerified = modelReady,
            isDownloadingModel = isDownloading,
            downloadProgress = progress,
            offlineSetupError = setupErr,
            isSarvamConfigured = BuildConfig.SARVAM_API_KEY.isNotBlank(),
            glassesState = sess.glassesState,
            glassesDeviceName = sess.glassesName,
            sessionState = sess.core.state,
            sessionStatusText = sess.core.statusText,
            lastTranscript = sess.core.lastTranscript,
            lastResponseText = sess.core.lastResponseText,
            conversationMode = sess.conversationMode,
            pendingEmergencyConfirmation = sess.pendingEmergencyConfirmation
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = DashboardUiState.from(
            connectionState = CameraConnectionState.Disconnected,
            sourceType = CameraSourceType.ESP32_WIFI,
            isSampleMode = false,
            fps = null,
            latencyMs = null,
            isCloudAiConfigured = generativeAiRepository.isConfigured,
            selectedLocale = ttsPreferencesRepository.preferences.value.preferredLocale,
            autoDetectLanguage = ttsPreferencesRepository.preferences.value.autoDetectLanguage,
            detectedLocale = assistantSessionStateMachine.lastDetectedLocale.value,
            isOnline = speechRecognitionManager.refreshConnectivity(),
            isOfflineModelVerified = whisperModelManager.hasVerifiedModel(WhisperModelVariant.BASE_Q5_1) ||
                whisperModelManager.hasVerifiedModel(WhisperModelVariant.TINY_Q5_1),
            isSarvamConfigured = BuildConfig.SARVAM_API_KEY.isNotBlank()
        )
    )

    fun refreshConnectivityAndModels() {
        speechRecognitionManager.refreshConnectivity()
        whisperModelManager.refreshInstalledModels()
        offlineVisualAiEngine.refreshModelStatus()
        resourceGovernor.sampleSystemSnapshot()
        bluetoothControlHandler.refreshConnectedAudioDevices()
        assistantSessionStateMachine.refreshReadiness()
    }

    fun announceOneTimeWelcomeIfNeeded() {
        assistantSessionStateMachine.announceWelcomeIfNeeded()
    }

    fun setPreferredLanguage(locale: SupportedTtsLocale) {
        ttsPreferencesRepository.setPreferredLocale(locale)
        assistantSessionStateMachine.refreshReadiness()
        val confirm = when (locale) {
            SupportedTtsLocale.EN_IN -> "Language set to English."
            SupportedTtsLocale.HI_IN -> "भाषा हिन्दी चुनी गई।"
            SupportedTtsLocale.MR_IN -> "भाषा मराठी निवडली आहे."
        }
        audioArbitrator.announce(AudioPriority.GENERAL_FEEDBACK, confirm, locale, HapticCue.NONE)
    }

    fun stopSpeakingOnly() {
        audioArbitrator.interruptAndClear()
    }

    fun setConversationMode(enabled: Boolean) {
        assistantSessionStateMachine.setConversationMode(enabled)
    }

    fun runOneTimeOfflineSetup() {
        whisperModelManager.selectVariant(WhisperModelVariant.TINY_Q5_1)
        if (whisperModelManager.hasVerifiedModel(WhisperModelVariant.TINY_Q5_1)) {
            whisperModelManager.refreshInstalledModels()
            return
        }
        viewModelScope.launch {
            whisperModelManager.downloadSelectedModel()
        }
    }

    fun announceObstacleAlertsStatus() {
        assistantSessionStateMachine.announceObstacleAlertsAvailability()
    }

    fun announceReadTextStatus() {
        assistantSessionStateMachine.announceReadTextAvailability()
    }

    fun repeatLastResponse() {
        audioArbitrator.repeatLastResponse(unifiedLanguageManager.resolveInteractionLocale())
    }

    fun dismissEmergencyConfirmation() {
        assistantSessionStateMachine.dismissEmergencyConfirmation()
    }

    fun confirmVoiceEmergency() {
        assistantSessionStateMachine.dismissEmergencyConfirmation()
    }

    fun selectCameraSource(sourceType: CameraSourceType) {
        viewModelScope.launch {
            cameraRepository.selectSource(sourceType)
            if (sourceType != CameraSourceType.ESP32_WIFI) {
                cameraRepository.connect()
            }
        }
    }

    fun setSampleTestMode(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) {
                cameraRepository.selectSource(CameraSourceType.SAMPLE_IMAGE)
                cameraRepository.connect()
            } else {
                cameraRepository.disconnect()
                cameraRepository.selectSource(CameraSourceType.PHONE_CAMERAX)
                cameraRepository.connect()
            }
        }
    }

    fun connectCamera() {
        viewModelScope.launch {
            cameraRepository.connect()
        }
    }

    fun retryEsp32ConnectionIfIdle() {
        val state = cameraRepository.connectionState.value
        if (state !is CameraConnectionState.Connected && state !is CameraConnectionState.Connecting) {
            viewModelScope.launch {
                cameraRepository.autoDiscoverAndConnectIfNearby()
            }
        }
    }

    fun disconnectCamera() {
        viewModelScope.launch {
            cameraRepository.disconnect()
        }
    }

    fun runEsp32FourProfileDiagnostic() {
        if (_isEsp32DiagRunning.value) return
        viewModelScope.launch {
            _isEsp32DiagRunning.value = true
            _esp32DiagOutput.value = "Running ESP32 4-profile & auth check..."
            _esp32DiagOutput.value = runCatching {
                cameraRepository.runEsp32FourProfileDiagnostic()
            }.getOrElse { "Diagnostic failed: ${it.localizedMessage}" }
            _isEsp32DiagRunning.value = false
        }
    }

    fun describeSurroundings() {
        if (_sceneState.value !is SceneDescriptionState.Idle &&
            _sceneState.value !is SceneDescriptionState.Success &&
            _sceneState.value !is SceneDescriptionState.Error
        ) {
            return
        }
        viewModelScope.launch {
            describeSurroundingsUseCase().collect { state ->
                _sceneState.value = state
            }
        }
    }

    fun askAiAssistant(
        onNavigateToDeviceStatus: () -> Unit = {},
        onNavigateToSettings: () -> Unit = {},
        onNavigateToConfirmSos: () -> Unit = {}
    ) {
        assistantSessionStateMachine.startOrToggleSession(
            onRequestOpenDeviceStatus = onNavigateToDeviceStatus,
            onRequestOpenSettings = onNavigateToSettings,
            onRequestConfirmSos = onNavigateToConfirmSos
        )
    }

    fun interruptAndListen(
        onNavigateToDeviceStatus: () -> Unit = {},
        onNavigateToSettings: () -> Unit = {},
        onNavigateToConfirmSos: () -> Unit = {}
    ) {
        assistantSessionStateMachine.interruptAndListen(
            onRequestOpenDeviceStatus = onNavigateToDeviceStatus,
            onRequestOpenSettings = onNavigateToSettings,
            onRequestConfirmSos = onNavigateToConfirmSos
        )
    }

    fun navigateHomeOrGuide() {
        assistantSessionStateMachine.executeNavigateHomeAction(speakFeedback = true)
    }

    fun stopOrCancelAssistant() {
        assistantSessionStateMachine.stopSession()
        aiAssistantUseCase.cancelActiveInteraction()
        _sceneState.value = SceneDescriptionState.Idle
    }

    fun resetSceneState() {
        _sceneState.value = SceneDescriptionState.Idle
    }

    fun runGemmaBenchmarkTest(
        question: String,
        isGeneralKnowledge: Boolean = false,
        locale: SupportedTtsLocale = unifiedLanguageManager.resolveInteractionLocale()
    ) {
        if (_isGemmaBenchmarkRunning.value) return
        viewModelScope.launch {
            _isGemmaBenchmarkRunning.value = true
            _gemmaBenchmarkOutput.value = "Running Gemma on fresh frame for: \"$question\"..."
            try {
                val res = if (isGeneralKnowledge) {
                    visualPipelineCoordinator.answerGeneralQuestion(
                        userQuestion = question,
                        locale = locale,
                        isOnline = speechRecognitionManager.refreshConnectivity()
                    )
                } else {
                    visualPipelineCoordinator.answerVisualQuestionFromFreshFrame(
                        userQuestion = question,
                        locale = locale,
                        isOnline = speechRecognitionManager.refreshConnectivity()
                    )
                }
                val snap = resourceGovernor.sampleSystemSnapshot(res.providerSummary)
                val summary = "[${res.providerSummary} | ${res.preferredSpeechLocale.tag} | PSS=${snap.processPssKb}kB | Free=${snap.availPhysicalRamMb}MB | Thermal=${snap.thermalStatusLabel}]\nQ: $question\nA: ${res.spokenText}"
                android.util.Log.d("NeuroEdgeGemmaBench", summary)
                _gemmaBenchmarkOutput.value = summary
            } catch (t: Throwable) {
                val err = "Benchmark failed: ${t.localizedMessage}"
                android.util.Log.e("NeuroEdgeGemmaBench", err, t)
                _gemmaBenchmarkOutput.value = err
            } finally {
                _isGemmaBenchmarkRunning.value = false
            }
        }
    }

    private data class CameraSnapshot(
        val connectionState: CameraConnectionState,
        val sourceType: CameraSourceType,
        val isSampleMode: Boolean,
        val fps: Float?,
        val latencyMs: Long?
    )

    private data class AssistantConfigSnapshot(
        val sceneState: SceneDescriptionState,
        val locale: SupportedTtsLocale,
        val autoDetectLanguage: Boolean,
        val detectedLocale: SupportedTtsLocale,
        val modelState: WhisperModelState,
        val isOnline: Boolean
    )

    private data class SessionCoreSnapshot(
        val state: AssistantSessionState,
        val statusText: String,
        val lastTranscript: String?,
        val lastResponseText: String?
    )

    private data class SessionHardwareSnapshot(
        val core: SessionCoreSnapshot,
        val conversationMode: Boolean,
        val pendingEmergencyConfirmation: Boolean,
        val glassesState: GlassesConnectionState,
        val glassesName: String?
    )
}
