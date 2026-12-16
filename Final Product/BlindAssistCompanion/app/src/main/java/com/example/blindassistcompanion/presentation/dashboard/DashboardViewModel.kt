package com.example.blindassistcompanion.presentation.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.model.CameraSourceType
import com.example.blindassistcompanion.domain.repository.CameraRepository
import com.example.blindassistcompanion.domain.repository.GenerativeAiRepository
import com.example.blindassistcompanion.domain.scene.AiAssistantUseCase
import com.example.blindassistcompanion.domain.scene.DescribeSurroundingsUseCase
import com.example.blindassistcompanion.domain.scene.SceneDescriptionState
import dagger.hilt.android.lifecycle.HiltViewModel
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
    val aiEngineLabel: String = "Not configured"
) {
    companion object {
        fun from(
            connectionState: CameraConnectionState,
            sourceType: CameraSourceType,
            isSampleMode: Boolean,
            fps: Float?,
            latencyMs: Long?,
            isCloudAiConfigured: Boolean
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
            val aiLabel = if (isCloudAiConfigured) {
                "Local AI: Not configured | Gemini Cloud: Configured (optional)"
            } else {
                "Not configured"
            }

            return DashboardUiState(
                cameraConnectionState = connectionState,
                cameraSourceType = sourceType,
                isSampleTestMode = isSampleMode,
                cameraStatusLabel = cameraLabel,
                cameraFpsLabel = fpsLabel,
                cameraLatencyLabel = latencyLabel,
                batteryLabel = "Unavailable",
                aiEngineLabel = aiLabel
            )
        }
    }
}

@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val cameraRepository: CameraRepository,
    private val generativeAiRepository: GenerativeAiRepository,
    private val describeSurroundingsUseCase: DescribeSurroundingsUseCase,
    private val aiAssistantUseCase: AiAssistantUseCase
) : ViewModel() {

    private val _sceneState = MutableStateFlow<SceneDescriptionState>(SceneDescriptionState.Idle)
    val sceneState = _sceneState.asStateFlow()

    val uiState: StateFlow<DashboardUiState> = combine(
        cameraRepository.connectionState,
        cameraRepository.activeSourceType,
        cameraRepository.isSampleMode,
        cameraRepository.measuredFps,
        cameraRepository.measuredLatencyMs
    ) { connectionState, sourceType, isSampleMode, fps, latencyMs ->
        DashboardUiState.from(
            connectionState = connectionState,
            sourceType = sourceType,
            isSampleMode = isSampleMode,
            fps = fps,
            latencyMs = latencyMs,
            isCloudAiConfigured = generativeAiRepository.isConfigured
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
            isCloudAiConfigured = generativeAiRepository.isConfigured
        )
    )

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
        viewModelScope.launch {
            aiAssistantUseCase().collect { state ->
                _sceneState.value = state
            }
        }
    }

    fun resetSceneState() {
        _sceneState.value = SceneDescriptionState.Idle
    }
}
