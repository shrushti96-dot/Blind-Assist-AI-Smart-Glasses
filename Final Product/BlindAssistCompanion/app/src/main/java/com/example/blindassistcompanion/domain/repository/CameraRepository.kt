package com.example.blindassistcompanion.domain.repository

import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.model.CameraFrame
import com.example.blindassistcompanion.domain.model.CameraSourceType
import kotlinx.coroutines.flow.StateFlow

interface CameraRepository {
    val activeSourceType: StateFlow<CameraSourceType>
    val connectionState: StateFlow<CameraConnectionState>
    val latestFrame: StateFlow<CameraFrame?>
    val measuredFps: StateFlow<Float?>
    val measuredLatencyMs: StateFlow<Long?>
    val isSampleMode: StateFlow<Boolean>

    suspend fun selectSource(sourceType: CameraSourceType): Result<Unit>
    suspend fun connect(): Result<Unit>
    suspend fun disconnect(): Result<Unit>
    suspend fun captureLatestFrame(): Result<CameraFrame>
    suspend fun captureHighResStill(): Result<CameraFrame> = captureLatestFrame()
}
