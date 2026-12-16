package com.example.blindassistcompanion.speech

import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import com.example.blindassistcompanion.data.audio.WavHeaderUtil
import com.example.blindassistcompanion.data.speech.PlaceholderOfflineWhisperEngine
import com.example.blindassistcompanion.data.speech.SpeechErrorMapper
import com.example.blindassistcompanion.domain.repository.LocalPcmRecorder
import com.example.blindassistcompanion.domain.repository.SpeechDiagnosticsRepository
import com.example.blindassistcompanion.domain.speech.BluetoothAudioInspection
import com.example.blindassistcompanion.domain.speech.LocaleSpeechCheck
import com.example.blindassistcompanion.domain.speech.PcmRecorderState
import com.example.blindassistcompanion.domain.speech.PcmRecordingResult
import com.example.blindassistcompanion.domain.speech.SpeechEngineStatus
import com.example.blindassistcompanion.domain.speech.TtsLocaleTestResult
import com.example.blindassistcompanion.domain.speech.TtsVoiceInfo
import com.example.blindassistcompanion.presentation.speech.SpeechDiagnosticsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@OptIn(ExperimentalCoroutinesApi::class)
class SpeechDiagnosticsTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun wavHeaderUtil_writesValid44ByteRiffWaveHeader() {
        val pcmBytes = 32_000L
        val header = WavHeaderUtil.buildWavHeader(pcmBytes, sampleRateHz = 16_000, channelCount = 1, bitsPerSample = 16)

        assertEquals(44, header.size)
        assertEquals("RIFF", String(header, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(header, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(header, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(header, 36, 4, Charsets.US_ASCII))

        val buf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals((pcmBytes + 36).toInt(), buf.getInt(4))
        assertEquals(1.toShort(), buf.getShort(20)) // PCM format
        assertEquals(1.toShort(), buf.getShort(22)) // Mono
        assertEquals(16_000, buf.getInt(24)) // Sample rate
        assertEquals(32_000, buf.getInt(28)) // Byte rate
        assertEquals(16.toShort(), buf.getShort(34)) // Bits per sample
        assertEquals(pcmBytes.toInt(), buf.getInt(40))
    }

    @Test
    fun placeholderWhisperEngine_reportsNotIntegrated_andRejectsTranscription() = runTest {
        val engine = PlaceholderOfflineWhisperEngine()
        assertEquals(SpeechEngineStatus.NOT_INTEGRATED, engine.status.value)

        val result = engine.transcribePcm16(ShortArray(160), 16_000)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is UnsupportedOperationException)
    }

    @Test
    fun speechErrorMapper_describesRecognitionAndTtsErrors() {
        assertTrue(SpeechErrorMapper.describeRecognitionError(13).contains("ERROR_LANGUAGE_UNAVAILABLE"))
        assertTrue(
            SpeechErrorMapper.describeRecognitionError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
                .contains("ERROR_INSUFFICIENT_PERMISSIONS")
        )
        assertEquals("Missing offline voice data", SpeechErrorMapper.describeTtsLanguageStatus(TextToSpeech.LANG_MISSING_DATA))
    }

    @Test
    fun viewModel_exposesLocaleAndTtsState_andStopsCaptureOnLifecycleStop() = runTest {
        val fakeRepo = FakeSpeechDiagnosticsRepository()
        val fakeRecorder = FakeLocalPcmRecorder()
        val whisper = PlaceholderOfflineWhisperEngine()
        val tempDir = File(System.getProperty("java.io.tmpdir"))

        val vm = SpeechDiagnosticsViewModel(
            cacheDirProvider = { tempDir },
            diagnosticsRepository = fakeRepo,
            localPcmRecorder = fakeRecorder,
            whisperEngine = whisper
        )
        val collectJob = launch { vm.uiState.collect {} }

        vm.checkAllOnDeviceRecognitionLocales()
        vm.startPcmRecording()
        vm.verifyWhisperPlaceholderBoundary()
        advanceUntilIdle()

        val activeState = vm.uiState.first { it.pcmRecorderState == PcmRecorderState.RECORDING }
        assertEquals(3, activeState.localeChecks.size)
        assertEquals(1, activeState.offlineVoiceCount)
        assertEquals(2, activeState.totalVoiceCount)
        assertEquals(SpeechEngineStatus.NOT_INTEGRATED, activeState.whisperStatus)
        assertTrue(activeState.whisperInterfaceTestOutput?.contains("not integrated", ignoreCase = true) == true)

        vm.onForegroundLifecycleStop()
        advanceUntilIdle()

        assertTrue(fakeRecorder.stopCalled)
        assertTrue(fakeRepo.stopRecognitionCalled)
        assertTrue(fakeRepo.stopTtsCalled)
        assertFalse(vm.uiState.value.isListeningOffline)

        collectJob.cancel()
    }

    private class FakeLocalPcmRecorder : LocalPcmRecorder {
        override val state = MutableStateFlow(PcmRecorderState.IDLE)
        override val lastRecording = MutableStateFlow<PcmRecordingResult?>(null)
        override val lastError = MutableStateFlow<String?>(null)
        override val isAudioFocusHeld = MutableStateFlow(false)
        var stopCalled = false

        override fun startRecording(outputWavFile: File): Result<Unit> {
            state.value = PcmRecorderState.RECORDING
            isAudioFocusHeld.value = true
            return Result.success(Unit)
        }

        override fun stopRecording(): Result<PcmRecordingResult> {
            stopCalled = true
            state.value = PcmRecorderState.SAVED
            isAudioFocusHeld.value = false
            val res = PcmRecordingResult("test.wav", 16_000, 1, 16, 1000L, 16_000, 500)
            lastRecording.value = res
            return Result.success(res)
        }

        override fun release() {}
    }

    private class FakeSpeechDiagnosticsRepository : SpeechDiagnosticsRepository {
        override val isRecognitionServiceAvailable = MutableStateFlow(true)
        override val isOnDeviceRecognitionAvailable = MutableStateFlow(true)
        override val microphonePermissionGranted = MutableStateFlow(true)
        override val localeChecks = MutableStateFlow(
            mapOf(
                "en-IN" to LocaleSpeechCheck("en-IN", "English (India)", isOnDeviceSupported = true),
                "hi-IN" to LocaleSpeechCheck("hi-IN", "Hindi (India)", isOnDeviceSupported = false, errorCode = 13),
                "mr-IN" to LocaleSpeechCheck("mr-IN", "Marathi (India)", isOnDeviceSupported = false, errorCode = 13)
            )
        )
        override val isListeningOffline = MutableStateFlow(false)
        override val activeListeningLocale = MutableStateFlow<String?>(null)
        override val lastTranscript = MutableStateFlow<String?>(null)
        override val lastRecognitionErrorCode = MutableStateFlow<Int?>(null)
        override val lastRecognitionErrorMessage = MutableStateFlow<String?>(null)
        override val isTtsReady = MutableStateFlow(true)
        override val installedTtsVoices = MutableStateFlow(
            listOf(
                TtsVoiceInfo("en-in-local", "en-IN", requiresNetwork = false, isInstalled = true, quality = 400, latency = 200),
                TtsVoiceInfo("hi-in-net", "hi-IN", requiresNetwork = true, isInstalled = true, quality = 400, latency = 300)
            )
        )
        override val ttsLocaleResults = MutableStateFlow(
            mapOf(
                "en-IN" to TtsLocaleTestResult("en-IN", "English (India)", offlineVoiceAvailable = true),
                "hi-IN" to TtsLocaleTestResult("hi-IN", "Hindi (India)", offlineVoiceAvailable = false),
                "mr-IN" to TtsLocaleTestResult("mr-IN", "Marathi (India)", offlineVoiceAvailable = false)
            )
        )
        override val bluetoothAudioInspection = MutableStateFlow(BluetoothAudioInspection(bluetoothPermissionGranted = true))

        var stopRecognitionCalled = false
        var stopTtsCalled = false

        override fun refreshEnvironmentStatus() {}
        override fun checkAllOnDeviceLocaleSupport() {}
        override fun checkOnDeviceLocaleSupport(localeTag: String) {}
        override fun startOfflineRecognitionTest(localeTag: String) {
            isListeningOffline.value = true
            activeListeningLocale.value = localeTag
        }

        override fun stopOfflineRecognitionTest() {
            stopRecognitionCalled = true
            isListeningOffline.value = false
            activeListeningLocale.value = null
        }

        override fun refreshTtsVoices() {}
        override fun testOfflineTtsSynthesis(localeTag: String) {}
        override fun stopTts() { stopTtsCalled = true }
        override fun release() {}
    }
}
