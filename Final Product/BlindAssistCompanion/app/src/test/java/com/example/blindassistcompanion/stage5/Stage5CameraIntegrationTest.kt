package com.example.blindassistcompanion.stage5

import com.example.blindassistcompanion.data.repository.CameraRepositoryImpl
import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.model.CameraFrame
import com.example.blindassistcompanion.domain.model.CameraQualityProfile
import com.example.blindassistcompanion.domain.model.CameraSourceType
import com.example.blindassistcompanion.domain.model.ImageLightingClass
import com.example.blindassistcompanion.domain.repository.CameraSource
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.vision.ImageQualityAnalyzer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Stage5CameraIntegrationTest {

    @Test
    fun `image quality analyzer distinguishes adequate, low light, and severely limited visibility`() {
        val adequate = FloatArray(100) { idx -> if (idx % 2 == 0) 90f else 150f }
        val resAdeq = ImageQualityAnalyzer.evaluateLuminanceGrid(adequate, 10, 10)
        assertEquals(ImageLightingClass.ADEQUATE, resAdeq.lightingClass)
        assertTrue(resAdeq.isUsableForVision)
        assertNull(ImageQualityAnalyzer.localizedWarning(resAdeq.lightingClass, SupportedTtsLocale.EN_IN))

        val lowLight = FloatArray(100) { idx -> if (idx % 2 == 0) 24f else 44f }
        val resLow = ImageQualityAnalyzer.evaluateLuminanceGrid(lowLight, 10, 10)
        assertEquals(ImageLightingClass.LOW_LIGHT, resLow.lightingClass)
        assertTrue(resLow.isUsableForVision)
        assertNotNull(ImageQualityAnalyzer.localizedWarning(resLow.lightingClass, SupportedTtsLocale.HI_IN))

        val pitchDark = FloatArray(100) { 4f }
        val resDark = ImageQualityAnalyzer.evaluateLuminanceGrid(pitchDark, 10, 10)
        assertEquals(ImageLightingClass.SEVERELY_LIMITED, resDark.lightingClass)
        assertFalse(resDark.isUsableForVision)
        val warnEn = ImageQualityAnalyzer.localizedWarning(resDark.lightingClass, SupportedTtsLocale.EN_IN)!!
        assertTrue(warnEn.contains("cannot inspect the path safely", ignoreCase = true))
        assertNotNull(ImageQualityAnalyzer.localizedWarning(resDark.lightingClass, SupportedTtsLocale.MR_IN))
    }

    @Test
    fun `camera repository connects ESP32 automatically when reachable and stops cleanly on end`() = runTest {
        val esp32 = FakeConfigurableSource(CameraSourceType.ESP32_WIFI, shouldConnect = true)
        val phone = FakeConfigurableSource(CameraSourceType.PHONE_CAMERAX, shouldConnect = true)
        val sample = FakeConfigurableSource(CameraSourceType.SAMPLE_IMAGE, shouldConnect = true)
        val repo = CameraRepositoryImpl(esp32, sample, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), phone)

        val chosen = repo.beginAssistiveCameraSession().getOrThrow()
        assertEquals(CameraSourceType.ESP32_WIFI, chosen)
        assertEquals(CameraSourceType.ESP32_WIFI, repo.activeSourceType.value)
        assertEquals(CameraConnectionState.Connected, repo.connectionState.value)

        val readingFrame = repo.captureFrameForProfile(CameraQualityProfile.READING).getOrThrow()
        assertEquals(CameraSourceType.ESP32_WIFI, readingFrame.sourceType)
        assertEquals(CameraQualityProfile.READING, esp32.lastRequestedProfile)

        repo.endAssistiveCameraSession()
        assertEquals(CameraConnectionState.Disconnected, esp32.connectionState.value)
    }

    @Test
    fun `camera repository announces fallback explicitly when ESP32 disconnects instead of silent substitution`() = runTest {
        val esp32 = FakeConfigurableSource(CameraSourceType.ESP32_WIFI, shouldConnect = true)
        val phone = FakeConfigurableSource(CameraSourceType.PHONE_CAMERAX, shouldConnect = true)
        val sample = FakeConfigurableSource(CameraSourceType.SAMPLE_IMAGE, shouldConnect = true)
        val repo = CameraRepositoryImpl(esp32, sample, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), phone)

        repo.beginAssistiveCameraSession()
        // Simulate sudden ESP32 Wi-Fi drop mid-session
        esp32.failCapture = true
        val fallbackFrame = repo.captureFrameForProfile(CameraQualityProfile.DETAILED).getOrThrow()

        assertEquals(CameraSourceType.PHONE_CAMERAX, fallbackFrame.sourceType)
        val event = repo.consumeSourceFallbackEvent()
        assertNotNull("Expected explicit fallback notification when ESP32 drops", event)
        assertTrue(event!!.contains("phone camera", ignoreCase = true))
        assertNull(repo.consumeSourceFallbackEvent())
    }

    private class FakeConfigurableSource(
        override val sourceType: CameraSourceType,
        private val shouldConnect: Boolean
    ) : CameraSource {
        override val connectionState = MutableStateFlow<CameraConnectionState>(CameraConnectionState.Disconnected)
        override val latestFrame = MutableStateFlow<CameraFrame?>(null)
        override val measuredFps = MutableStateFlow<Float?>(null)
        override val measuredLatencyMs = MutableStateFlow<Long?>(null)

        var lastRequestedProfile: CameraQualityProfile? = null
        var failCapture: Boolean = false

        override suspend fun connect(): Result<Unit> {
            return if (shouldConnect) {
                connectionState.value = CameraConnectionState.Connected
                Result.success(Unit)
            } else {
                connectionState.value = CameraConnectionState.Error("unreachable")
                Result.failure(IllegalStateException("unreachable"))
            }
        }

        override suspend fun disconnect(): Result<Unit> {
            connectionState.value = CameraConnectionState.Disconnected
            return Result.success(Unit)
        }

        override suspend fun captureFrame(): Result<CameraFrame> =
            captureFrameForProfile(CameraQualityProfile.PERFORMANCE)

        override suspend fun captureFrameForProfile(profile: CameraQualityProfile): Result<CameraFrame> {
            lastRequestedProfile = profile
            if (failCapture) {
                connectionState.value = CameraConnectionState.Error("ESP32 dropped")
                return Result.failure(IllegalStateException("ESP32 dropped"))
            }
            return Result.success(
                CameraFrame(
                    imageBytes = byteArrayOf(1, 2, 3, 4),
                    width = profile.targetWidth,
                    height = profile.targetHeight,
                    capturedAtEpochMs = 100L,
                    receivedAtEpochMs = 110L,
                    sourceType = sourceType,
                    isTestSample = false,
                    qualityProfile = profile
                )
            )
        }
    }
}
