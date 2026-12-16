package com.example.blindassistcompanion.presentation.dashboard

import com.example.blindassistcompanion.data.ai.GeminiGenerativeAiRepositoryImpl
import com.example.blindassistcompanion.data.camera.Esp32CameraSourcePlaceholder
import com.example.blindassistcompanion.data.camera.SampleFramePayload
import com.example.blindassistcompanion.data.camera.SampleImageCameraSource
import com.example.blindassistcompanion.data.repository.CameraRepositoryImpl
import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.model.CameraSourceType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModelTest {

    @Test
    fun dashboardUiState_whenDisconnected_displaysHonestUnavailableFields() = runTest {
        val cameraRepo = CameraRepositoryImpl(
            Esp32CameraSourcePlaceholder(),
            SampleImageCameraSource({ SampleFramePayload(byteArrayOf(1, 2), 10, 10) }),
            backgroundScope
        )
        val aiRepo = GeminiGenerativeAiRepositoryImpl("")

        val state = DashboardUiState.from(
            connectionState = cameraRepo.connectionState.value,
            sourceType = cameraRepo.activeSourceType.value,
            isSampleMode = cameraRepo.isSampleMode.value,
            fps = cameraRepo.measuredFps.value,
            latencyMs = cameraRepo.measuredLatencyMs.value,
            isCloudAiConfigured = aiRepo.isConfigured
        )

        assertEquals("Disconnected", state.cameraStatusLabel)
        assertEquals("Unavailable", state.cameraFpsLabel)
        assertEquals("Unavailable", state.cameraLatencyLabel)
        assertEquals("Unavailable", state.batteryLabel)
        assertEquals("Not configured", state.aiEngineLabel)
        assertFalse(state.isSampleTestMode)
    }

    @Test
    fun dashboardUiState_whenSampleModeConnected_identifiesTestModeAndKeepsMetricsUnavailable() = runTest {
        val cameraRepo = CameraRepositoryImpl(
            Esp32CameraSourcePlaceholder(),
            SampleImageCameraSource({ SampleFramePayload(byteArrayOf(1, 2), 10, 10) }),
            backgroundScope
        )
        cameraRepo.selectSource(CameraSourceType.SAMPLE_IMAGE)
        cameraRepo.connect()

        val state = DashboardUiState.from(
            connectionState = cameraRepo.connectionState.value,
            sourceType = cameraRepo.activeSourceType.value,
            isSampleMode = cameraRepo.isSampleMode.value,
            fps = cameraRepo.measuredFps.value,
            latencyMs = cameraRepo.measuredLatencyMs.value,
            isCloudAiConfigured = false
        )

        assertTrue(state.isSampleTestMode)
        assertEquals("Connected (Test Sample)", state.cameraStatusLabel)
        assertEquals("Unavailable", state.cameraFpsLabel)
        assertEquals("Unavailable", state.cameraLatencyLabel)
        assertEquals("Unavailable", state.batteryLabel)
        assertEquals("Not configured", state.aiEngineLabel)
    }

    @Test
    fun dashboardUiState_whenEsp32ConnectFails_reportsErrorState() = runTest {
        val cameraRepo = CameraRepositoryImpl(
            Esp32CameraSourcePlaceholder(),
            SampleImageCameraSource({ SampleFramePayload(byteArrayOf(1, 2), 10, 10) }),
            backgroundScope
        )
        cameraRepo.connect()

        val state = DashboardUiState.from(
            connectionState = cameraRepo.connectionState.value,
            sourceType = cameraRepo.activeSourceType.value,
            isSampleMode = cameraRepo.isSampleMode.value,
            fps = cameraRepo.measuredFps.value,
            latencyMs = cameraRepo.measuredLatencyMs.value,
            isCloudAiConfigured = false
        )

        assertTrue(state.cameraConnectionState is CameraConnectionState.Error)
        assertTrue(state.cameraStatusLabel.startsWith("Error:"))
        assertEquals("Unavailable", state.cameraFpsLabel)
        assertEquals("Unavailable", state.cameraLatencyLabel)
    }
}
