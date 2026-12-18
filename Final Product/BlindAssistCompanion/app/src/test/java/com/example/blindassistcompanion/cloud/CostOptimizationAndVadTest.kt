package com.example.blindassistcompanion.cloud

import com.example.blindassistcompanion.data.cloud.SharedPreferencesCloudUsageRepository
import com.example.blindassistcompanion.data.sarvam.SarvamApiService
import com.example.blindassistcompanion.data.sarvam.SarvamSttResponse
import com.example.blindassistcompanion.data.sarvam.SarvamTtsRequest
import com.example.blindassistcompanion.data.sarvam.SarvamTtsResponse
import com.example.blindassistcompanion.data.speech.DefaultSpeechRecognitionManager
import com.example.blindassistcompanion.data.speech.NativeEnglishRecognizer
import com.example.blindassistcompanion.data.speech.NativeTranscribeOutcome
import com.example.blindassistcompanion.data.speech.NetworkConnectivityChecker
import com.example.blindassistcompanion.data.speech.WhisperCppSpeechRecognitionEngine
import com.example.blindassistcompanion.data.speech.WhisperNativeApi
import com.example.blindassistcompanion.domain.cloud.CloudFailureKind
import com.example.blindassistcompanion.domain.cloud.CloudGateDecision
import com.example.blindassistcompanion.domain.cloud.CloudGovernancePolicy
import com.example.blindassistcompanion.domain.cloud.CloudOperatingMode
import com.example.blindassistcompanion.domain.model.FamilyMember
import com.example.blindassistcompanion.domain.repository.FamilyRepository
import com.example.blindassistcompanion.domain.repository.LocalPcmRecorder
import com.example.blindassistcompanion.domain.repository.SosDeliveryState
import com.example.blindassistcompanion.domain.repository.SosLocation
import com.example.blindassistcompanion.domain.repository.SosPlatformGateway
import com.example.blindassistcompanion.domain.repository.TtsRepository
import com.example.blindassistcompanion.domain.repository.WhisperModelManager
import com.example.blindassistcompanion.domain.speech.LocalVoiceActivityDetector
import com.example.blindassistcompanion.domain.speech.PcmRecorderState
import com.example.blindassistcompanion.domain.speech.PcmRecordingResult
import com.example.blindassistcompanion.domain.speech.SpeechEngineType
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.WhisperModelLifecycleState
import com.example.blindassistcompanion.domain.speech.WhisperModelState
import com.example.blindassistcompanion.domain.speech.WhisperModelVariant
import com.example.blindassistcompanion.presentation.sos.SosViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.File
import kotlin.math.sin

@OptIn(ExperimentalCoroutinesApi::class)
class CostOptimizationAndVadTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class InMemoryStore : SharedPreferencesCloudUsageRepository.KeyValueStore {
        private val map = HashMap<String, Any>()
        override fun getString(key: String, default: String) = (map[key] as? String) ?: default
        override fun getInt(key: String, default: Int) = (map[key] as? Int) ?: default
        override fun getLong(key: String, default: Long) = (map[key] as? Long) ?: default
        override fun getBoolean(key: String, default: Boolean) = (map[key] as? Boolean) ?: default
        override fun edit(block: SharedPreferencesCloudUsageRepository.KeyValueStore.Editor.() -> Unit) {
            block(object : SharedPreferencesCloudUsageRepository.KeyValueStore.Editor {
                override fun putString(key: String, value: String) { map[key] = value }
                override fun putInt(key: String, value: Int) { map[key] = value }
                override fun putLong(key: String, value: Long) { map[key] = value }
                override fun putBoolean(key: String, value: Boolean) { map[key] = value }
            })
        }
    }

    @Test
    fun localVoiceActivityDetector_rejectsSilenceAndTrimsLongPaddingAroundSpeech() {
        // 1.5s of low ambient hum (< 120 amplitude)
        val silent = ShortArray(24_000) { i -> ((sin(i * 0.05) * 90.0)).toInt().toShort() }
        val (silentRes, silentOut) = LocalVoiceActivityDetector.analyzeSamples(silent)
        assertFalse(silentRes.hasSpeech)
        assertEquals(0, silentOut.size)

        // 1.0s silence + 0.8s speech + 1.2s silence = 3.0s total (48,000 samples)
        val mixed = ShortArray(48_000) { idx ->
            if (idx in 16_000 until 28_800) {
                (sin(idx * 0.18) * 4_500.0).toInt().toShort()
            } else {
                (sin(idx * 0.04) * 80.0).toInt().toShort()
            }
        }
        val (speechRes, trimmed) = LocalVoiceActivityDetector.analyzeSamples(mixed)
        assertTrue(speechRes.hasSpeech)
        assertEquals(3_000L, speechRes.totalDurationMs)
        // Trimmed audio preserves margins (~180ms + 800ms + 220ms ~= 1.2s) and saves ~60% upload audio
        assertTrue(trimmed.size < 26_000)
        assertTrue(speechRes.trimmedDurationMs < 1_600L)
    }

    @Test
    fun cloudUsageRepository_enforcesDailyCapsDeduplicationCreditExhaustionAndRollover() {
        var fakeClockMs = 1_765_900_800_000L // fixed day
        val repo = SharedPreferencesCloudUsageRepository(InMemoryStore()) { fakeClockMs }
        repo.updateLimits { it.copy(dailySarvamAudioSecondsLimit = 10, monthlySarvamAudioSecondsLimit = 20, dailyGeminiCallsLimit = 1) }

        assertTrue(repo.tryBeginSarvamStt(6_000L, "hashA") is CloudGateDecision.Allowed)
        repo.recordSarvamSuccess(6_000L)
        assertEquals(6, repo.ledger.value.dailySarvamSecondsUsed)

        // Duplicate identical payload within 15s is denied without consuming quota
        val dup = repo.tryBeginSarvamStt(3_000L, "hashA")
        assertTrue(dup is CloudGateDecision.Denied)
        assertEquals(1, repo.ledger.value.blockedDuplicateCount)

        // Exceeds daily 10s cap (6 + 5 > 10)
        val overDaily = repo.tryBeginSarvamStt(5_000L, "hashB")
        assertTrue(overDaily is CloudGateDecision.Denied)
        assertTrue((overDaily as CloudGateDecision.Denied).isQuotaOrCreditExhausted)

        // Advance clock by 25 hours -> daily counter resets, monthly stays 6s
        fakeClockMs += 25L * 3_600L * 1000L
        assertTrue(repo.tryBeginSarvamStt(4_000L, "hashC") is CloudGateDecision.Allowed)
        // Simulate HTTP 402 credit exhaustion
        repo.recordSarvamFailure(402, "Insufficient credits")
        assertTrue(repo.ledger.value.sarvamCreditExhausted)
        val afterExhaust = repo.tryBeginSarvamStt(2_000L, "hashD")
        assertTrue(afterExhaust is CloudGateDecision.Denied)

        // Gemini daily limit = 1
        assertTrue(repo.tryBeginGeminiVision("g1") is CloudGateDecision.Allowed)
        repo.recordGeminiSuccess()
        assertTrue(repo.tryBeginGeminiVision("g2") is CloudGateDecision.Denied)
        assertEquals(CloudFailureKind.RATE_LIMITED, CloudGovernancePolicy.classifyHttpOrError(429, "rate limit"))
    }

    @Test
    fun speechManager_englishManualAndSilenceVadAnd402FallbackKeepCostsZero() = runTest {
        val modelFile = File.createTempFile("tiny", ".bin")
        val wavFile = File.createTempFile("vad_test", ".wav")
        try {
            val usageRepo = SharedPreferencesCloudUsageRepository(InMemoryStore()) { 1_765_900_800_000L }
            val modelManager = StaticModelManager(modelFile)
            val whisperNative = FakeWhisperNative("नमस्ते")
            val whisperEngine = WhisperCppSpeechRecognitionEngine(modelManager, whisperNative)

            var sarvamCalls = 0
            val sarvam = object : SarvamApiService {
                override suspend fun generateSpeech(request: SarvamTtsRequest) = SarvamTtsResponse(emptyList())
                override suspend fun translateSpeechToText(f: MultipartBody.Part, m: RequestBody, p: RequestBody?, l: RequestBody?) =
                    SarvamSttResponse("")
                override suspend fun transcribeSpeech(f: MultipartBody.Part, m: RequestBody, p: RequestBody?, l: RequestBody?, mode: RequestBody?): SarvamSttResponse {
                    sarvamCalls++
                    throw HttpException(
                        Response.error<Any>(402, "{\"error\":\"insufficient credits\"}".toResponseBody("application/json".toMediaTypeOrNull()))
                    )
                }
            }

            val recorder = SampleRecorder(shortArrayOf())
            val nativeEn = object : NativeEnglishRecognizer {
                override fun isOnDeviceAvailable(): Boolean = true
                override suspend fun recognizeOnceEnIn(timeoutMs: Long, onReadyForSpeech: () -> Unit): Result<String> {
                    onReadyForSpeech()
                    return Result.success("what is in front of me")
                }
                override fun cancel() {}
            }

            val manager = DefaultSpeechRecognitionManager(
                whisperEngine = whisperEngine,
                whisperModelManager = modelManager,
                localPcmRecorder = recorder,
                sarvamApi = sarvam,
                networkChecker = object : NetworkConnectivityChecker { override fun isOnline() = true },
                nativeEnglishRecognizer = nativeEn,
                sarvamApiKeyProvider = { "test-key" },
                cloudUsageRepository = usageRepo
            )

            // 1. Even online, explicit English mode uses Android On-Device EN STT -> 0 Sarvam calls
            val enRes = manager.recognizeSingleUtterance(SupportedTtsLocale.EN_IN, wavFile, autoDetectLanguage = false)
            assertTrue(enRes.isSuccess)
            assertEquals(SpeechEngineType.ANDROID_ON_DEVICE, enRes.getOrThrow().engineType)
            assertEquals(0, sarvamCalls)

            // 2. Silence in Hindi mode blocked by local VAD -> 0 Sarvam calls
            recorder.samplesToWrite = ShortArray(16_000) { 40 }
            val silenceRes = manager.recognizeSingleUtterance(SupportedTtsLocale.HI_IN, wavFile, autoDetectLanguage = false)
            assertTrue(silenceRes.isFailure)
            assertEquals(0, sarvamCalls)
            assertEquals(1, usageRepo.ledger.value.blockedVadSilenceCount)

            // 3. Spoken audio in Hindi hits Sarvam 402 -> triggers exhausted cooldown + automatic Whisper fallback
            recorder.samplesToWrite = ShortArray(16_000) { idx -> (sin(idx * 0.2) * 5_000.0).toInt().toShort() }
            val hiRes = manager.recognizeSingleUtterance(SupportedTtsLocale.HI_IN, wavFile, autoDetectLanguage = false)
            assertTrue(hiRes.isSuccess)
            assertEquals(1, sarvamCalls)
            assertTrue(usageRepo.ledger.value.sarvamCreditExhausted)
            assertEquals(SpeechEngineType.WHISPER_OFFLINE, hiRes.getOrThrow().engineType)

            // 4. Subsequent request skips Sarvam immediately while exhausted (still 1 total HTTP call)
            recorder.samplesToWrite = ShortArray(16_000) { idx -> (sin(idx * 0.22) * 5_100.0).toInt().toShort() }
            val hiRes2 = manager.recognizeSingleUtterance(SupportedTtsLocale.HI_IN, wavFile, autoDetectLanguage = false)
            assertTrue(hiRes2.isSuccess)
            assertEquals(1, sarvamCalls)
            assertEquals(CloudOperatingMode.LOCAL_FIRST_HYBRID, usageRepo.limits.value.operatingMode)
        } finally {
            modelFile.delete()
            wavFile.delete()
        }
    }

    @Test
    fun sosEmergencyProtocol_remainsOperationalWhenCloudCreditsExhausted() = runTest {
        val flow = MutableStateFlow(
            listOf(FamilyMember("1", "Mom", "Mother", "+911234567890", true, FloatArray(0), 0L, 0L, 0, 0f, 0f, 0f))
        )
        val fakeFamily = object : FamilyRepository {
            override fun getAllFamilyMembers(): Flow<List<FamilyMember>> = flow
            override suspend fun getMemberById(uuid: String): FamilyMember? = flow.value.find { it.uuid == uuid }
            override suspend fun saveFamilyMember(member: FamilyMember) { flow.value = flow.value + member }
            override suspend fun deleteFamilyMember(uuid: String) { flow.value = flow.value.filterNot { it.uuid == uuid } }
        }
        val fakeTts = object : TtsRepository {
            override fun speak(text: String) {}
            override fun stop() {}
            override fun shutdown() {}
        }
        var smsCalled = 0
        val fakeSosGateway = object : SosPlatformGateway {
            override suspend fun getLastKnownLocation(): SosLocation = SosLocation(18.5204, 73.8567)
            override fun sendSms(phoneNumber: String, message: String): Result<Unit> {
                smsCalled++
                return Result.success(Unit)
            }
        }

        val sosVm = SosViewModel(fakeFamily, fakeTts, fakeSosGateway)
        sosVm.triggerSos()
        advanceUntilIdle()

        assertEquals(1, smsCalled)
        assertTrue(sosVm.isSosTriggered.value)
        assertNotEquals(SosDeliveryState.FAILED, sosVm.deliveryState.value)
    }

    private class StaticModelManager(private val f: File) : WhisperModelManager {
        override val modelState = MutableStateFlow(
            WhisperModelState(
                selectedVariant = WhisperModelVariant.TINY_Q5_1,
                lifecycleState = WhisperModelLifecycleState.MODEL_VERIFIED,
                installedVariants = setOf(WhisperModelVariant.TINY_Q5_1)
            )
        )
        override fun selectVariant(variant: WhisperModelVariant) {}
        override fun refreshInstalledModels() {}
        override fun hasVerifiedModel(variant: WhisperModelVariant) = true
        override suspend fun downloadSelectedModel() = Result.success(f)
        override fun cancelDownload() {}
        override fun verifyModelFile(variant: WhisperModelVariant) = Result.success(f)
        override fun deleteModel(variant: WhisperModelVariant) = Result.success(Unit)
        override fun reportModelLoading(variant: WhisperModelVariant) {}
        override fun reportModelReady(variant: WhisperModelVariant, initLatencyMs: Long) {}
        override fun reportModelTranscribing(variant: WhisperModelVariant) {}
        override fun reportModelUnloaded() {}
        override fun reportModelError(message: String) {}
    }

    private class FakeWhisperNative(private val outputText: String) : WhisperNativeApi {
        override fun ensureLoaded(): Result<Unit> = Result.success(Unit)
        override fun initFromFile(modelPath: String) = 1L
        override fun free(handlePtr: Long) {}
        override fun cancel(handlePtr: Long) {}
        override fun transcribePcm(handlePtr: Long, pcmSamples: FloatArray, languageCode: String, numThreads: Int) =
            NativeTranscribeOutcome.Success(outputText, detectedLanguageCode = "hi")
        override fun getSystemInfo() = "NEON"
    }

    private class SampleRecorder(var samplesToWrite: ShortArray) : LocalPcmRecorder {
        override val state = MutableStateFlow(PcmRecorderState.IDLE)
        override val lastRecording = MutableStateFlow<PcmRecordingResult?>(null)
        override val lastError = MutableStateFlow<String?>(null)
        override val isAudioFocusHeld = MutableStateFlow(false)
        override val isPlayingBack = MutableStateFlow(false)
        override fun startRecording(outputWavFile: File) = Result.success(Unit)
        override fun stopRecording(): Result<PcmRecordingResult> = Result.failure(IllegalStateException())
        override suspend fun recordUtteranceAutoStop(
            outputWavFile: File,
            maxDurationMs: Long,
            silenceTimeoutMs: Long,
            noSpeechTimeoutMs: Long
        ): Result<PcmRecordingResult> {
            LocalVoiceActivityDetector.writePcm16MonoWav(outputWavFile, samplesToWrite, 16_000)
            val rec = PcmRecordingResult(
                filePath = outputWavFile.absolutePath,
                sampleRateHz = 16_000,
                channelCount = 1,
                bitsPerSample = 16,
                durationMs = (samplesToWrite.size * 1000L) / 16_000L,
                sampleCount = samplesToWrite.size,
                peakAmplitude = samplesToWrite.maxOfOrNull { kotlin.math.abs(it.toInt()) } ?: 0
            )
            return Result.success(rec)
        }
        override fun playLastRecording() = Result.success(Unit)
        override fun stopPlayback() {}
        override fun release() {}
    }
}
