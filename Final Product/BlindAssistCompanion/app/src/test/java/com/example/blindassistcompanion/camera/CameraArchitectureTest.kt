package com.example.blindassistcompanion.camera

import com.example.blindassistcompanion.data.camera.Esp32CameraSourcePlaceholder
import com.example.blindassistcompanion.data.camera.SampleFramePayload
import com.example.blindassistcompanion.data.camera.SampleFrameProvider
import com.example.blindassistcompanion.data.camera.SampleImageCameraSource
import com.example.blindassistcompanion.data.repository.CameraRepositoryImpl
import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.model.CameraSourceType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CameraArchitectureTest {

    private val validProvider = SampleFrameProvider {
        SampleFramePayload(bytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02), width = 320, height = 240)
    }

    @Test
    fun esp32Placeholder_startsDisconnected_andRefusesCaptureWithoutTelemetry() = runTest {
        val source = Esp32CameraSourcePlaceholder()

        assertEquals(CameraConnectionState.Disconnected, source.connectionState.value)
        assertNull(source.latestFrame.value)
        assertNull(source.measuredFps.value)
        assertNull(source.measuredLatencyMs.value)

        val captureResult = source.captureFrame()
        assertTrue(captureResult.isFailure)
        assertEquals(CameraConnectionState.Disconnected, source.connectionState.value)
    }

    @Test
    fun esp32Placeholder_connectTransitionsThroughConnectingToError_andDisconnectResets() = runTest {
        val source = Esp32CameraSourcePlaceholder()
        val observedStates = mutableListOf<CameraConnectionState>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            source.connectionState.toList(observedStates)
        }

        val connectResult = source.connect()
        assertTrue(connectResult.isFailure)
        assertTrue(source.connectionState.value is CameraConnectionState.Error)

        val disconnectResult = source.disconnect()
        assertTrue(disconnectResult.isSuccess)
        assertEquals(CameraConnectionState.Disconnected, source.connectionState.value)

        collectJob.cancel()
        assertEquals(
            listOf(
                CameraConnectionState.Disconnected,
                CameraConnectionState.Connecting,
                source.connectionState.let {
                    observedStates[2] // Error
                },
                CameraConnectionState.Disconnected
            ),
            observedStates
        )
        assertTrue(observedStates[2] is CameraConnectionState.Error)
    }

    @Test
    fun sampleImageSource_failsBeforeConnect_andYieldsLabeledTestFramesAfterConnect() = runTest {
        val source = SampleImageCameraSource(validProvider) { 123456L }

        assertEquals(CameraConnectionState.Disconnected, source.connectionState.value)
        assertTrue(source.captureFrame().isFailure)

        val observedStates = mutableListOf<CameraConnectionState>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            source.connectionState.toList(observedStates)
        }

        val connectResult = source.connect()
        assertTrue(connectResult.isSuccess)
        assertEquals(CameraConnectionState.Connected, source.connectionState.value)

        val frameResult = source.captureFrame()
        assertTrue(frameResult.isSuccess)
        val frame = frameResult.getOrThrow()
        assertTrue(frame.isTestSample)
        assertEquals(CameraSourceType.SAMPLE_IMAGE, frame.sourceType)
        assertEquals(320, frame.width)
        assertEquals(240, frame.height)
        assertEquals(123456L, frame.receivedAtEpochMs)
        assertNull(frame.capturedAtEpochMs)
        assertNull(source.measuredFps.value)
        assertNull(source.measuredLatencyMs.value)

        source.disconnect()
        assertEquals(CameraConnectionState.Disconnected, source.connectionState.value)
        assertNull(source.latestFrame.value)

        collectJob.cancel()
        assertEquals(
            listOf(
                CameraConnectionState.Disconnected,
                CameraConnectionState.Connecting,
                CameraConnectionState.Connected,
                CameraConnectionState.Disconnected
            ),
            observedStates
        )
    }

    @Test
    fun sampleImageSource_providerError_setsErrorState() = runTest {
        val failingProvider = SampleFrameProvider {
            throw IllegalStateException("Corrupt sample asset")
        }
        val source = SampleImageCameraSource(failingProvider)

        val connectResult = source.connect()
        assertTrue(connectResult.isFailure)
        val state = source.connectionState.value
        assertTrue(state is CameraConnectionState.Error)
        assertEquals("Corrupt sample asset", (state as CameraConnectionState.Error).message)
        assertTrue(source.captureFrame().isFailure)
    }

    @Test
    fun cameraRepository_switchesBetweenEsp32AndSampleSourcesCleanly() = runTest {
        val esp32 = Esp32CameraSourcePlaceholder()
        val sample = SampleImageCameraSource(validProvider)
        val repo = CameraRepositoryImpl(esp32, sample, backgroundScope)

        assertEquals(CameraSourceType.ESP32_WIFI, repo.activeSourceType.value)
        assertFalse(repo.isSampleMode.value)
        assertEquals(CameraConnectionState.Disconnected, repo.connectionState.value)
        assertTrue(repo.captureLatestFrame().isFailure)

        repo.selectSource(CameraSourceType.SAMPLE_IMAGE)
        assertEquals(CameraSourceType.SAMPLE_IMAGE, repo.activeSourceType.value)
        assertTrue(repo.isSampleMode.value)

        assertTrue(repo.connect().isSuccess)
        assertEquals(CameraConnectionState.Connected, repo.connectionState.value)
        assertTrue(repo.captureLatestFrame().getOrThrow().isTestSample)

        repo.selectSource(CameraSourceType.ESP32_WIFI)
        assertEquals(CameraSourceType.ESP32_WIFI, repo.activeSourceType.value)
        assertFalse(repo.isSampleMode.value)
        assertEquals(CameraConnectionState.Disconnected, sample.connectionState.value)
        assertEquals(CameraConnectionState.Disconnected, repo.connectionState.value)
    }
}
