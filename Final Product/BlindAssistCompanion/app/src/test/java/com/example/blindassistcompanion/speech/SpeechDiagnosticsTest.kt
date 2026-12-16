package com.example.blindassistcompanion.speech

import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import com.example.blindassistcompanion.data.audio.WavHeaderUtil
import com.example.blindassistcompanion.data.speech.PlaceholderOfflineWhisperEngine
import com.example.blindassistcompanion.data.speech.SpeechErrorMapper
import com.example.blindassistcompanion.domain.repository.LocalPcmRecorder
import com.example.blindassistcompanion.domain.repository.SpeechDiagnosticsRepository
import com.example.blindassistcompanion.domain.repository.TtsPreferencesRepository
import com.example.blindassistcompanion.domain.speech.BluetoothAudioInspection
import com.example.blindassistcompanion.domain.speech.LocaleSpeechCheck
import com.example.blindassistcompanion.domain.speech.OfflineVoiceSelector
import com.example.blindassistcompanion.domain.speech.PcmRecorderState
import com.example.blindassistcompanion.domain.speech.PcmRecordingResult
import com.example.blindassistcompanion.domain.speech.RecognitionPhase
import com.example.blindassistcompanion.domain.speech.SpeechEngineStatus
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.TtsLocaleTestResult
import com.example.blindassistcompanion.domain.speech.TtsPreferences
import com.example.blindassistcompanion.domain.speech.TtsVoiceInfo
import com.example.blindassistcompanion.domain.speech.WarningTemplateKey
import com.example.blindassistcompanion.domain.speech.WarningTemplates
import com.example.blindassistcompanion.presentation.speech.SpeechDiagnosticsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        assertEquals(1.toShort(), buf.getShort(20))
        assertEquals(1.toShort(), buf.getShort(22))
        assertEquals(16_000, buf.getInt(24))
        assertEquals(32_000, buf.getInt(28))
        assertEquals(16.toShort(), buf.getShort(34))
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
    fun speechErrorMapper_mapsErrorCodesAndRecognitionPhases() {
        assertTrue(SpeechErrorMapper.describeRecognitionError(12).contains("ERROR_LANGUAGE_NOT_SUPPORTED"))
        assertTrue(SpeechErrorMapper.describeRecognitionError(13).contains("ERROR_LANGUAGE_UNAVAILABLE"))
        assertTrue(
            SpeechErrorMapper.describeRecognitionError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
                .contains("ERROR_INSUFFICIENT_PERMISSIONS")
        )
        assertEquals(RecognitionPhase.LANGUAGE_UNAVAILABLE, SpeechErrorMapper.phaseForRecognitionError(12))
        assertEquals(RecognitionPhase.LANGUAGE_UNAVAILABLE, SpeechErrorMapper.phaseForRecognitionError(13))
        assertEquals(RecognitionPhase.RECOGNITION_FAILED, SpeechErrorMapper.phaseForRecognitionError(SpeechRecognizer.ERROR_NO_MATCH))
        assertEquals("Missing offline voice data", SpeechErrorMapper.describeTtsLanguageStatus(TextToSpeech.LANG_MISSING_DATA))
    }

    @Test
    fun offlineVoiceSelector_picksNonNetworkInstalledVoices_andFlagsMissingOnes() {
        val voices = listOf(
            TtsVoiceInfo("en-in-net", "en-IN", requiresNetwork = true, isInstalled = true, quality = 500, latency = 200),
            TtsVoiceInfo("en-in-local", "en-IN", requiresNetwork = false, isInstalled = true, quality = 400, latency = 200),
            TtsVoiceInfo("hi-in-uninstalled", "hi-IN", requiresNetwork = false, isInstalled = false, quality = 400, latency = 200),
            TtsVoiceInfo("mr-in-net", "mr-IN", requiresNetwork = true, isInstalled = true, quality = 400, latency = 200)
        )

        val enAvail = OfflineVoiceSelector.evaluateAvailability(voices, SupportedTtsLocale.EN_IN, true)
        assertTrue(enAvail.hasInstalledOfflineVoice)
        assertEquals("en-in-local", enAvail.selectedVoiceName)
        assertNull(enAvail.missingReason)

        val hiAvail = OfflineVoiceSelector.evaluateAvailability(voices, SupportedTtsLocale.HI_IN, true)
        assertFalse(hiAvail.hasInstalledOfflineVoice)
        assertNotNull(hiAvail.missingReason)

        val mrAvail = OfflineVoiceSelector.evaluateAvailability(voices, SupportedTtsLocale.MR_IN, true)
        assertFalse(mrAvail.hasInstalledOfflineVoice)
        assertTrue(mrAvail.missingReason?.contains("online fallback is disabled") == true)
    }

    @Test
    fun warningTemplates_andPreferencesNormalization_coverAllThreeLocales() {
        SupportedTtsLocale.entries.forEach { locale ->
            WarningTemplateKey.entries.forEach { key ->
                assertTrue(WarningTemplates.get(key, locale).isNotBlank())
            }
        }

        val clamped = TtsPreferences(
            preferredLocale = SupportedTtsLocale.MR_IN,
            speechRate = 5.0f,
            pitch = 0.1f
        ).normalized()
        assertEquals(TtsPreferences.MAX_RATE, clamped.speechRate)
        assertEquals(TtsPreferences.MIN_PITCH, clamped.pitch)
        assertEquals(SupportedTtsLocale.MR_IN, clamped.preferredLocale)
    }

    @Test
    fun viewModel_handlesTimeoutCallbackSequenceWavPlayback_andLifecycleCleanup() = runTest {
        val fakeRepo = FakeSpeechDiagnosticsRepository()
        val fakeRecorder = FakeLocalPcmRecorder()
        val fakePrefs = FakeTtsPreferencesRepository()
        val whisper = PlaceholderOfflineWhisperEngine()
        val tempDir = File(System.getProperty("java.io.tmpdir") ?: ".")

        val vm = SpeechDiagnosticsViewModel(
            cacheDirProvider = { tempDir },
            diagnosticsRepository = fakeRepo,
            localPcmRecorder = fakeRecorder,
            whisperEngine = whisper,
            ttsPreferencesRepository = fakePrefs
        )
        val collectJob = launch { vm.uiState.collect {} }

        vm.setPreferredLocale(SupportedTtsLocale.HI_IN)
        vm.setSpeechRate(1.25f)
        vm.setPitch(0.9f)
        vm.testArbitraryOfflineTts("hi-IN", "कस्टम परीक्षण वाक्य")
        vm.speakWarningTemplateOffline(WarningTemplateKey.OBSTACLE_AHEAD)
        vm.checkAllOnDeviceRecognitionLocales()
        vm.startPcmRecording()
        vm.verifyWhisperPlaceholderBoundary()
        advanceUntilIdle()

        val activeState = vm.uiState.first { it.pcmRecorderState == PcmRecorderState.RECORDING }
        assertEquals(3, activeState.localeChecks.size)
        assertTrue(activeState.localeChecks.first { it.localeTag == "hi-IN" }.timedOut)
        assertEquals(1, activeState.offlineVoiceCount)
        assertEquals(2, activeState.totalVoiceCount)
        assertEquals(SupportedTtsLocale.HI_IN, activeState.ttsPreferences.preferredLocale)
        assertEquals(1.25f, activeState.ttsPreferences.speechRate)
        assertEquals(0.9f, activeState.ttsPreferences.pitch)
        assertEquals(SpeechEngineStatus.NOT_INTEGRATED, activeState.whisperStatus)
        assertEquals(42L, activeState.lastRecognitionLatencyMs)
        assertTrue(activeState.callbackSequence.isNotEmpty())
        assertTrue(activeState.whisperInterfaceTestOutput?.contains("not integrated", ignoreCase = true) == true)

        vm.stopPcmRecording()
        vm.playLastPcmRecording()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isPlayingBackPcm)

        // Starting recognition test stops playback cleanly
        vm.startOfflineRecognitionTest("en-IN")
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isPlayingBackPcm)
        assertEquals(RecognitionPhase.LISTENING, vm.uiState.value.recognitionPhase)

        vm.onForegroundLifecycleStop()
        advanceUntilIdle()

        assertTrue(fakeRecorder.stopCalled)
        assertTrue(fakeRecorder.stopPlaybackCalled)
        assertTrue(fakeRepo.stopRecognitionCalled)
        assertTrue(fakeRepo.stopTtsCalled)
        assertFalse(vm.uiState.value.isListeningOffline)

        collectJob.cancel()
    }

    private class FakeTtsPreferencesRepository : TtsPreferencesRepository {
        override val preferences = MutableStateFlow(TtsPreferences())
        override fun setPreferredLocale(locale: SupportedTtsLocale) {
            preferences.value = preferences.value.copy(preferredLocale = locale)
        }
        override fun setSpeechRate(rate: Float) {
            preferences.value = preferences.value.copy(speechRate = rate).normalized()
        }
        override fun setPitch(pitch: Float) {
            preferences.value = preferences.value.copy(pitch = pitch).normalized()
        }
    }

    private class FakeLocalPcmRecorder : LocalPcmRecorder {
        override val state = MutableStateFlow(PcmRecorderState.IDLE)
        override val lastRecording = MutableStateFlow<PcmRecordingResult?>(null)
        override val lastError = MutableStateFlow<String?>(null)
        override val isAudioFocusHeld = MutableStateFlow(false)
        override val isPlayingBack = MutableStateFlow(false)
        var stopCalled = false
        var stopPlaybackCalled = false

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

        override fun playLastRecording(): Result<Unit> {
            isPlayingBack.value = true
            return Result.success(Unit)
        }

        override fun stopPlayback() {
            stopPlaybackCalled = true
            isPlayingBack.value = false
        }

        override fun release() {}
    }

    private class FakeSpeechDiagnosticsRepository : SpeechDiagnosticsRepository {
        override val isRecognitionServiceAvailable = MutableStateFlow(true)
        override val isOnDeviceRecognitionAvailable = MutableStateFlow(true)
        override val microphonePermissionGranted = MutableStateFlow(true)
        override val recognitionPhase = MutableStateFlow(RecognitionPhase.READY)
        override val localeChecks = MutableStateFlow(
            mapOf(
                "en-IN" to LocaleSpeechCheck("en-IN", "English (India)", isOnDeviceSupported = true),
                "hi-IN" to LocaleSpeechCheck("hi-IN", "Hindi (India)", isOnDeviceSupported = false, timedOut = true, errorMessage = "Timed out"),
                "mr-IN" to LocaleSpeechCheck("mr-IN", "Marathi (India)", isOnDeviceSupported = false, errorCode = 12)
            )
        )
        override val isListeningOffline = MutableStateFlow(false)
        override val activeListeningLocale = MutableStateFlow<String?>(null)
        override val lastTranscript = MutableStateFlow<String?>(null)
        override val lastRecognitionLatencyMs = MutableStateFlow<Long?>(42L)
        override val lastRecognitionErrorCode = MutableStateFlow<Int?>(null)
        override val lastRecognitionErrorMessage = MutableStateFlow<String?>(null)
        override val callbackSequence = MutableStateFlow(listOf("checkAllOnDeviceLocaleSupport(en-IN, hi-IN, mr-IN)"))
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
        val synthesizedCalls = mutableListOf<Pair<String, String?>>()

        override fun refreshEnvironmentStatus() {}
        override fun checkAllOnDeviceLocaleSupport() {}
        override fun checkOnDeviceLocaleSupport(localeTag: String) {}
        override fun startOfflineRecognitionTest(localeTag: String) {
            recognitionPhase.value = RecognitionPhase.LISTENING
            isListeningOffline.value = true
            activeListeningLocale.value = localeTag
        }

        override fun stopOfflineRecognitionTest() {
            stopRecognitionCalled = true
            isListeningOffline.value = false
            activeListeningLocale.value = null
            recognitionPhase.value = RecognitionPhase.PROCESSING
        }

        override fun refreshTtsVoices() {}
        override fun testOfflineTtsSynthesis(localeTag: String, customText: String?) {
            synthesizedCalls.add(localeTag to customText)
        }
        override fun stopTts() { stopTtsCalled = true }
        override fun release() {}
    }
}
