package com.example.blindassistcompanion.domain.repository

import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.model.CameraFrame
import com.example.blindassistcompanion.domain.model.CameraQualityProfile
import com.example.blindassistcompanion.domain.model.CameraSourceType
import kotlinx.coroutines.flow.StateFlow

interface CameraSource {
    val sourceType: CameraSourceType
    val connectionState: StateFlow<CameraConnectionState>
    val latestFrame: StateFlow<CameraFrame?>
    val measuredFps: StateFlow<Float?>
    val measuredLatencyMs: StateFlow<Long?>

    suspend fun connect(): Result<Unit>
    suspend fun disconnect(): Result<Unit>
    suspend fun captureFrame(): Result<CameraFrame>
    suspend fun captureHighResStill(): Result<CameraFrame> = captureFrame()
    suspend fun captureFrameForProfile(profile: CameraQualityProfile): Result<CameraFrame> =
        if (profile == CameraQualityProfile.READING || profile == CameraQualityProfile.DETAILED) {
            captureHighResStill()
        } else {
            captureFrame()
        }
}
