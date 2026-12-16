package com.example.blindassistcompanion.data.camera

import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.model.CameraFrame
import com.example.blindassistcompanion.domain.model.CameraSourceType
import com.example.blindassistcompanion.domain.repository.CameraSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

/**
 * Honest disconnected placeholder for the DFRobot ESP32-S3 OV3660 Wi-Fi camera.
 * Wi-Fi streaming will be implemented in a later stage; this placeholder never fabricates
 * physical connections, FPS, latency, or frames.
 */
class Esp32CameraSourcePlaceholder @Inject constructor() : CameraSource {

    override val sourceType: CameraSourceType = CameraSourceType.ESP32_WIFI

    private val _connectionState = MutableStateFlow<CameraConnectionState>(CameraConnectionState.Disconnected)
    override val connectionState: StateFlow<CameraConnectionState> = _connectionState.asStateFlow()

    private val _latestFrame = MutableStateFlow<CameraFrame?>(null)
    override val latestFrame: StateFlow<CameraFrame?> = _latestFrame.asStateFlow()

    private val _measuredFps = MutableStateFlow<Float?>(null)
    override val measuredFps: StateFlow<Float?> = _measuredFps.asStateFlow()

    private val _measuredLatencyMs = MutableStateFlow<Long?>(null)
    override val measuredLatencyMs: StateFlow<Long?> = _measuredLatencyMs.asStateFlow()

    override suspend fun connect(): Result<Unit> {
        _connectionState.value = CameraConnectionState.Connecting
        val message = "ESP32-S3 Wi-Fi camera transport is not implemented yet."
        _connectionState.value = CameraConnectionState.Error(message)
        return Result.failure(IllegalStateException(message))
    }

    override suspend fun disconnect(): Result<Unit> {
        _latestFrame.value = null
        _measuredFps.value = null
        _measuredLatencyMs.value = null
        _connectionState.value = CameraConnectionState.Disconnected
        return Result.success(Unit)
    }

    override suspend fun captureFrame(): Result<CameraFrame> {
        val currentState = _connectionState.value
        val reason = when (currentState) {
            is CameraConnectionState.Error -> currentState.message
            else -> "ESP32-S3 camera is disconnected."
        }
        return Result.failure(IllegalStateException(reason))
    }
}
