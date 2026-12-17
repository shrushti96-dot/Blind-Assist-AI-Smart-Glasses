package com.example.blindassistcompanion.presentation.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
import com.example.blindassistcompanion.domain.speech.WhisperModelLifecycleState
import com.example.blindassistcompanion.domain.speech.WhisperModelVariant
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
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
    val assistantStatus: NormalAssistantStatus = NormalAssistantStatus.ASSISTANT_READY,
    val modeStatus: NormalAssistantStatus = NormalAssistantStatus.OFFLINE_MODE,
    val needsOneTimeOfflineSetup: Boolean = false,
    val isDownloadingOfflineModel: Boolean = false,
    val offlineDownloadProgress: Float = 0f,
    val offlineSetupError: String? = null,
    val isSarvamSttConfigured: Boolean = false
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
            sceneState: SceneDescriptionState = SceneDescriptionState.Idle,
            isOnline: Boolean = false,
            isOfflineModelVerified: Boolean = false,
            isDownloadingModel: Boolean = false,
            downloadProgress: Float = 0f,
            offlineSetupError: String? = null,
            isSarvamConfigured: Boolean = false
        ): DashboardUiState {
            val cameraLabel = when (connectionState) {
                is CameraConnectionState.Disconnected -> "Disconnected"
                is CameraConnectionState.Connecting -> "Connecting"
                is CameraConnectionState.Connected -> {
                    if (isSampleMode) "Connected (Test Sample)" else "Connected"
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
            val assistantStatus = when (sceneState) {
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
            val modeStatus = if (isOnline) {
                NormalAssistantStatus.ONLINE_MODE
            } else {
                NormalAssistantStatus.OFFLINE_MODE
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
                assistantStatus = assistantStatus,
                modeStatus = modeStatus,
                needsOneTimeOfflineSetup = needsSetup,
                isDownloadingOfflineModel = isDownloadingModel,
                offlineDownloadProgress = downloadProgress,
                offlineSetupError = offlineSetupError,
                isSarvamSttConfigured = isSarvamConfigured
            )
        }
    }
}

@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val cameraRepository: CameraRepository,
    private val generativeAiRepository: GenerativeAiRepository,
    private val describeSurroundingsUseCase: DescribeSurroundingsUseCase,
    private val aiAssistantUseCase: AiAssistantUseCase,
    private val ttsPreferencesRepository: TtsPreferencesRepository,
    private val whisperModelManager: WhisperModelManager,
    private val speechRecognitionManager: SpeechRecognitionManager
) : ViewModel() {

    private val _sceneState = MutableStateFlow<SceneDescriptionState>(SceneDescriptionState.Idle)
    val sceneState = _sceneState.asStateFlow()

    private var activeAssistantJob: Job? = null

    private val cameraSnapshotFlow = combine(
        cameraRepository.connectionState,
        cameraRepository.activeSourceType,
        cameraRepository.isSampleMode,
        cameraRepository.measuredFps,
        cameraRepository.measuredLatencyMs
    ) { connectionState, sourceType, isSampleMode, fps, latencyMs ->
        CameraSnapshot(connectionState, sourceType, isSampleMode, fps, latencyMs)
    }

    private val assistantSnapshotFlow = combine(
        _sceneState,
        ttsPreferencesRepository.preferences,
        whisperModelManager.modelState,
        speechRecognitionManager.isInternetConnected
    ) { scene, prefs, modelState, isOnline ->
        AssistantSnapshot(scene, prefs.preferredLocale, modelState, isOnline)
    }

    val uiState: StateFlow<DashboardUiState> = combine(
        cameraSnapshotFlow,
        assistantSnapshotFlow
    ) { cam, asst ->
        val modelReady = WhisperModelVariant.TINY_Q5_1 in asst.modelState.installedVariants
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
            sceneState = asst.sceneState,
            isOnline = asst.isOnline,
            isOfflineModelVerified = modelReady,
            isDownloadingModel = isDownloading,
            downloadProgress = progress,
            offlineSetupError = setupErr,
            isSarvamConfigured = com.example.blindassistcompanion.BuildConfig.SARVAM_API_KEY.isNotBlank()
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
            isOnline = speechRecognitionManager.refreshConnectivity(),
            isOfflineModelVerified = whisperModelManager.hasVerifiedModel(WhisperModelVariant.TINY_Q5_1),
            isSarvamConfigured = com.example.blindassistcompanion.BuildConfig.SARVAM_API_KEY.isNotBlank()
        )
    )

    fun refreshConnectivityAndModels() {
        speechRecognitionManager.refreshConnectivity()
        whisperModelManager.refreshInstalledModels()
    }

    fun setPreferredLanguage(locale: SupportedTtsLocale) {
        ttsPreferencesRepository.setPreferredLocale(locale)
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

    fun setSampleTestMode(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) {
                cameraRepository.selectSource(CameraSourceType.SAMPLE_IMAGE)
                cameraRepository.connect()
            } else {
                cameraRepository.disconnect()
                cameraRepository.selectSource(CameraSourceType.ESP32_WIFI)
            }
        }
    }

    fun connectCamera() {
        viewModelScope.launch {
            cameraRepository.connect()
        }
    }

    fun disconnectCamera() {
        viewModelScope.launch {
            cameraRepository.disconnect()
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

    fun askAiAssistant() {
        if (_sceneState.value !is SceneDescriptionState.Idle &&
            _sceneState.value !is SceneDescriptionState.Success &&
            _sceneState.value !is SceneDescriptionState.Error
        ) {
            return
        }
        speechRecognitionManager.refreshConnectivity()
        activeAssistantJob = viewModelScope.launch {
            aiAssistantUseCase().collect { state ->
                _sceneState.value = state
            }
        }
    }

    fun stopOrCancelAssistant() {
        aiAssistantUseCase.cancelActiveInteraction()
        activeAssistantJob?.cancel()
        activeAssistantJob = null
        _sceneState.value = SceneDescriptionState.Idle
    }

    fun resetSceneState() {
        _sceneState.value = SceneDescriptionState.Idle
    }

    private data class CameraSnapshot(
        val connectionState: CameraConnectionState,
        val sourceType: CameraSourceType,
        val isSampleMode: Boolean,
        val fps: Float?,
        val latencyMs: Long?
    )

    private data class AssistantSnapshot(
        val sceneState: SceneDescriptionState,
        val locale: SupportedTtsLocale,
        val modelState: com.example.blindassistcompanion.domain.speech.WhisperModelState,
        val isOnline: Boolean
    )
}
