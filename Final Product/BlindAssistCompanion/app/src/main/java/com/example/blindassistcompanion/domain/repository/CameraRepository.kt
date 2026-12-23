package com.example.blindassistcompanion.domain.repository

import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.model.CameraFrame
import com.example.blindassistcompanion.domain.model.CameraQualityProfile
import com.example.blindassistcompanion.domain.model.CameraSourceType
import com.example.blindassistcompanion.domain.model.Esp32LifecycleState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

interface CameraRepository {
    val activeSourceType: StateFlow<CameraSourceType>
    val connectionState: StateFlow<CameraConnectionState>
    val latestFrame: StateFlow<CameraFrame?>
    val measuredFps: StateFlow<Float?>
    val measuredLatencyMs: StateFlow<Long?>
    val isSampleMode: StateFlow<Boolean>

    val esp32LifecycleState: StateFlow<Esp32LifecycleState>
        get() = MutableStateFlow(Esp32LifecycleState.DISCONNECTED)
    val sourceFallbackEvent: StateFlow<String?>
        get() = MutableStateFlow(null)
    val consentPromptNotice: StateFlow<String?>
        get() = MutableStateFlow(null)

    suspend fun selectSource(sourceType: CameraSourceType): Result<Unit>
    suspend fun connect(): Result<Unit>
    suspend fun disconnect(): Result<Unit>
    suspend fun captureLatestFrame(): Result<CameraFrame>
    suspend fun captureHighResStill(): Result<CameraFrame> = captureLatestFrame()
    suspend fun captureFrameForProfile(profile: CameraQualityProfile): Result<CameraFrame> =
        if (profile == CameraQualityProfile.READING || profile == CameraQualityProfile.DETAILED) {
            captureHighResStill()
        } else {
            captureLatestFrame()
        }
    suspend fun beginAssistiveCameraSession(): Result<CameraSourceType> = Result.success(activeSourceType.value)
    suspend fun endAssistiveCameraSession(): Result<Unit> = disconnect()
    suspend fun configureEsp32LowLight(enabled: Boolean): Result<Unit> = Result.success(Unit)
    suspend fun autoDiscoverAndConnectIfNearby(): Result<CameraSourceType> = Result.success(activeSourceType.value)
    suspend fun runEsp32FourProfileDiagnostic(): String = "Not supported"
    fun setContinuousMonitorStreaming(enabled: Boolean) {}
    suspend fun captureLatestMonitorFrame(): Result<CameraFrame> = captureFrameForProfile(CameraQualityProfile.PERFORMANCE)
    fun consumeSourceFallbackEvent(): String? = null
    fun consumeConsentPromptNotice(): String? = null
}
