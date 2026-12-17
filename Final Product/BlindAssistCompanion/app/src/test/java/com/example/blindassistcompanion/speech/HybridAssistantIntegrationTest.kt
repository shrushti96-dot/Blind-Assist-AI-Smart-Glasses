package com.example.blindassistcompanion.speech

import com.example.blindassistcompanion.data.audio.WavHeaderUtil
import com.example.blindassistcompanion.data.camera.Esp32CameraSourcePlaceholder
import com.example.blindassistcompanion.data.camera.SampleFramePayload
import com.example.blindassistcompanion.data.camera.SampleImageCameraSource
import com.example.blindassistcompanion.data.repository.CameraRepositoryImpl
import com.example.blindassistcompanion.data.sarvam.SarvamApiService
import com.example.blindassistcompanion.data.sarvam.SarvamSttResponse
import com.example.blindassistcompanion.data.sarvam.SarvamTtsRequest
import com.example.blindassistcompanion.data.sarvam.SarvamTtsResponse
import com.example.blindassistcompanion.data.speech.DefaultSpeechRecognitionManager
import com.example.blindassistcompanion.data.speech.MemorySampler
import com.example.blindassistcompanion.data.speech.NativeEnglishRecognizer
import com.example.blindassistcompanion.data.speech.NativeTranscribeOutcome
import com.example.blindassistcompanion.data.speech.NetworkConnectivityChecker
import com.example.blindassistcompanion.data.speech.ProcessMemorySnapshot
import com.example.blindassistcompanion.data.speech.WhisperCppSpeechRecognitionEngine
import com.example.blindassistcompanion.data.speech.WhisperNativeApi
import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.model.CameraSourceType
import com.example.blindassistcompanion.domain.repository.GenerativeAiRepository
import com.example.blindassistcompanion.domain.repository.LocalPcmRecorder
import com.example.blindassistcompanion.domain.repository.TtsPreferencesRepository
import com.example.blindassistcompanion.domain.repository.TtsRepository
import com.example.blindassistcompanion.domain.repository.WhisperModelManager
import com.example.blindassistcompanion.domain.scene.AiAssistantUseCase
import com.example.blindassistcompanion.domain.scene.SceneDescriptionState
import com.example.blindassistcompanion.domain.speech.NormalAssistantStatus
import com.example.blindassistcompanion.domain.speech.OfflineSetupRequiredException
import com.example.blindassistcompanion.domain.speech.PcmRecorderState
import com.example.blindassistcompanion.domain.speech.PcmRecordingResult
import com.example.blindassistcompanion.domain.speech.SpeechEngineType
import com.example.blindassistcompanion.domain.speech.SpeechTranscriptValidator
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.TtsPreferences
import com.example.blindassistcompanion.domain.speech.UncertainRecognitionException
import com.example.blindassistcompanion.domain.speech.WhisperModelLifecycleState
import com.example.blindassistcompanion.domain.speech.WhisperModelState
import com.example.blindassistcompanion.domain.speech.WhisperModelVariant
import com.example.blindassistcompanion.presentation.dashboard.DashboardUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okhttp3.MultipartBody
import okhttp3.RequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class HybridAssistantIntegrationTest {

    @Test
    fun whisperEngine_ensureLoaded_reusesExistingVerifiedModelWithoutReinitializing() = runTest {
        val modelFile = File.createTempFile("tiny_q5_1", ".bin")
        try {
            val nativeApi = CountingFakeWhisperNativeApi()
            val modelManager = StaticVerifiedModelManager(modelFile, hasModel = true)
            val engine = WhisperCppSpeechRecognitionEngine(
                modelManager = modelManager,
                nativeApi = nativeApi,
                memorySampler = MemorySampler { ProcessMemorySnapshot(350_000L, 430_000L) },
                threadCount = 4
            )

            val firstInit = engine.ensureLoaded(WhisperModelVariant.TINY_Q5_1)
            val secondInit = engine.ensureLoaded(WhisperModelVariant.TINY_Q5_1)

            assertTrue(firstInit.isSuccess)
            assertTrue(secondInit.isSuccess)
            assertEquals(1, nativeApi.initCount)
            assertEquals(0, modelManager.downloadCallCount)
        } finally {
            modelFile.delete()
        }
    }

    @Test
    fun hybridSpeechManager_onlineFailureFallsBackToOfflineWhisperWithRequestedLanguage() = runTest {
        val modelFile = File.createTempFile("tiny_q5_1", ".bin")
        val wavFile = File.createTempFile("utt", ".wav")
        try {
            val nativeApi = CountingFakeWhisperNativeApi().apply {
                nextOutcome = NativeTranscribeOutcome.Success("सामने क्या है")
            }
            val modelManager = StaticVerifiedModelManager(modelFile, hasModel = true)
            val engine = WhisperCppSpeechRecognitionEngine(modelManager, nativeApi)
            val recorder = FakeWavCapturingRecorder()
            val failingSarvam = FakeSarvamService(shouldFail = true)

            val manager = DefaultSpeechRecognitionManager(
                whisperEngine = engine,
                whisperModelManager = modelManager,
                localPcmRecorder = recorder,
                sarvamApi = failingSarvam,
                networkChecker = object : NetworkConnectivityChecker {
                    override fun isOnline(): Boolean = true
                },
                nativeEnglishRecognizer = FakeNativeEnglishRecognizer(available = true),
                sarvamApiKeyProvider = { "configured-test-key" }
            )

            val res = manager.recognizeSingleUtterance(SupportedTtsLocale.HI_IN, wavFile)
            assertTrue(res.isSuccess)
            val hybrid = res.getOrThrow()
            assertEquals("hi-IN", failingSarvam.lastLanguageCodeRequested)
            assertEquals("hi", nativeApi.lastLanguageCode)
            assertEquals(SpeechEngineType.WHISPER_OFFLINE, hybrid.engineType)
            assertEquals("सामने क्या है", hybrid.transcript)
        } finally {
            modelFile.delete()
            wavFile.delete()
        }
    }

    @Test
    fun hybridSpeechManager_offlineEnglishUsesNativeFirst_andFallsBackToWhisper() = runTest {
        val modelFile = File.createTempFile("tiny_q5_1", ".bin")
        val wavFile = File.createTempFile("utt_en", ".wav")
        try {
            val nativeApi = CountingFakeWhisperNativeApi().apply {
                nextOutcome = NativeTranscribeOutcome.Success("what is in front of me")
            }
            val modelManager = StaticVerifiedModelManager(modelFile, hasModel = true)
            val engine = WhisperCppSpeechRecognitionEngine(modelManager, nativeApi)
            val nativeEn = FakeNativeEnglishRecognizer(
                available = true,
                result = Result.success("hello assistant")
            )

            val manager = DefaultSpeechRecognitionManager(
                whisperEngine = engine,
                whisperModelManager = modelManager,
                localPcmRecorder = FakeWavCapturingRecorder(),
                sarvamApi = FakeSarvamService(shouldFail = true),
                networkChecker = object : NetworkConnectivityChecker {
                    override fun isOnline(): Boolean = false
                },
                nativeEnglishRecognizer = nativeEn,
                sarvamApiKeyProvider = { "" }
            )

            // Verified Android native English path
            val first = manager.recognizeSingleUtterance(SupportedTtsLocale.EN_IN, wavFile)
            assertTrue(first.isSuccess)
            assertEquals(SpeechEngineType.ANDROID_ON_DEVICE, first.getOrThrow().engineType)
            assertEquals("hello assistant", first.getOrThrow().transcript)

            // When native English fails, falls back automatically to Whisper EN
            nativeEn.nextResult = Result.failure(IllegalStateException("Google native error"))
            val fallback = manager.recognizeSingleUtterance(SupportedTtsLocale.EN_IN, wavFile)
            assertTrue(fallback.isSuccess)
            assertEquals(SpeechEngineType.WHISPER_OFFLINE, fallback.getOrThrow().engineType)
            assertEquals("en", nativeApi.lastLanguageCode)
            assertEquals("what is in front of me", fallback.getOrThrow().transcript)

            // Hindi & Marathi go directly to Whisper offline without touching native English
            nativeApi.nextOutcome = NativeTranscribeOutcome.Success("माझ्यासमोर काय आहे")
            val mr = manager.recognizeSingleUtterance(SupportedTtsLocale.MR_IN, wavFile)
            assertTrue(mr.isSuccess)
            assertEquals(SpeechEngineType.WHISPER_OFFLINE, mr.getOrThrow().engineType)
            assertEquals("mr", nativeApi.lastLanguageCode)
            assertEquals("माझ्यासमोर काय आहे", mr.getOrThrow().transcript)
        } finally {
            modelFile.delete()
            wavFile.delete()
        }
    }

    @Test
    fun hybridSpeechManager_whenOfflineAndModelMissing_requestsOneTimeSetup() = runTest {
        val modelFile = File.createTempFile("missing", ".bin")
        val wavFile = File.createTempFile("utt_missing", ".wav")
        try {
            val modelManager = StaticVerifiedModelManager(modelFile, hasModel = false)
            val engine = WhisperCppSpeechRecognitionEngine(modelManager, CountingFakeWhisperNativeApi())
            val manager = DefaultSpeechRecognitionManager(
                whisperEngine = engine,
                whisperModelManager = modelManager,
                localPcmRecorder = FakeWavCapturingRecorder(),
                sarvamApi = FakeSarvamService(shouldFail = false),
                networkChecker = object : NetworkConnectivityChecker {
                    override fun isOnline(): Boolean = false
                },
                nativeEnglishRecognizer = FakeNativeEnglishRecognizer(available = false),
                sarvamApiKeyProvider = { "" }
            )

            val res = manager.recognizeSingleUtterance(SupportedTtsLocale.MR_IN, wavFile)
            assertTrue(res.isFailure)
            assertTrue(res.exceptionOrNull() is OfflineSetupRequiredException)
        } finally {
            modelFile.delete()
            wavFile.delete()
        }
    }

    @Test
    fun aiAssistantUseCase_offlineMarathi_worksWithoutSarvamKeyAndDoesNotFabricateScene() = runTest {
        val modelFile = File.createTempFile("tiny_q5_1", ".bin")
        val cacheDir = kotlin.io.path.createTempDirectory("assistant_test").toFile()
        try {
            val nativeApi = CountingFakeWhisperNativeApi().apply {
                nextOutcome = NativeTranscribeOutcome.Success("माझ्या समोर काय आहे")
            }
            val modelManager = StaticVerifiedModelManager(modelFile, hasModel = true)
            val engine = WhisperCppSpeechRecognitionEngine(modelManager, nativeApi)
            val speechManager = DefaultSpeechRecognitionManager(
                whisperEngine = engine,
                whisperModelManager = modelManager,
                localPcmRecorder = FakeWavCapturingRecorder(),
                sarvamApi = FakeSarvamService(shouldFail = true),
                networkChecker = object : NetworkConnectivityChecker {
                    override fun isOnline(): Boolean = false
                },
                nativeEnglishRecognizer = FakeNativeEnglishRecognizer(available = false),
                sarvamApiKeyProvider = { "" } // Blank Sarvam key must NOT block offline recognition!
            )

            val cameraRepo = CameraRepositoryImpl(
                Esp32CameraSourcePlaceholder(),
                SampleImageCameraSource({ SampleFramePayload(byteArrayOf(1), 10, 10) }),
                backgroundScope
            )
            val tts = RecordingAssistantTts()
            val prefs = StaticTtsPreferencesRepository(TtsPreferences(preferredLocale = SupportedTtsLocale.MR_IN))
            val unconfiguredAi = object : GenerativeAiRepository {
                override val isConfigured: Boolean = false
                override suspend fun generateSceneDescription(imageBytes: ByteArray) = Result.failure<String>(Exception())
                override suspend fun askAssistant(imageBytes: ByteArray, textPrompt: String) = Result.failure<String>(Exception())
                override suspend fun askAssistantWithAudio(imageBytes: ByteArray, audioBytes: ByteArray, textPrompt: String) = Result.failure<String>(Exception())
            }

            val useCase = AiAssistantUseCase(
                cacheDirProvider = { cacheDir },
                cameraRepository = cameraRepo,
                generativeAiRepository = unconfiguredAi,
                ttsRepository = tts,
                ttsPreferencesRepository = prefs,
                speechRecognitionManager = speechManager,
                whisperModelManager = modelManager
            )

            val states = useCase().toList()
            val last = states.last()
            assertTrue(last is SceneDescriptionState.Success)
            val output = (last as SceneDescriptionState.Success).description
            assertTrue(output.contains("माझ्या समोर काय आहे"))
            assertTrue(output.contains("ऑफलाइन व्हिज्युअल एआय"))
            assertFalse(output.contains("not configured yet"))
            assertTrue(tts.spokenLocales.all { it == "mr-IN" })
        } finally {
            modelFile.delete()
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun dashboardUiState_mapsNormalAssistantStatusesCorrectly() {
        val readyOffline = DashboardUiState.from(
            connectionState = CameraConnectionState.Disconnected,
            sourceType = CameraSourceType.ESP32_WIFI,
            isSampleMode = false,
            fps = null,
            latencyMs = null,
            isCloudAiConfigured = false,
            isOnline = false,
            isOfflineModelVerified = true
        )
        assertEquals(NormalAssistantStatus.ASSISTANT_READY, readyOffline.assistantStatus)
        assertEquals(NormalAssistantStatus.OFFLINE_MODE, readyOffline.modeStatus)
        assertFalse(readyOffline.needsOneTimeOfflineSetup)

        val needsSetup = DashboardUiState.from(
            connectionState = CameraConnectionState.Disconnected,
            sourceType = CameraSourceType.ESP32_WIFI,
            isSampleMode = false,
            fps = null,
            latencyMs = null,
            isCloudAiConfigured = false,
            isOnline = false,
            isOfflineModelVerified = false
        )
        assertEquals(NormalAssistantStatus.ONE_TIME_SETUP_REQUIRED, needsSetup.assistantStatus)
        assertTrue(needsSetup.needsOneTimeOfflineSetup)

        val listeningOnline = DashboardUiState.from(
            connectionState = CameraConnectionState.Disconnected,
            sourceType = CameraSourceType.ESP32_WIFI,
            isSampleMode = false,
            fps = null,
            latencyMs = null,
            isCloudAiConfigured = true,
            sceneState = SceneDescriptionState.Listening,
            isOnline = true,
            isOfflineModelVerified = true
        )
        assertEquals(NormalAssistantStatus.LISTENING, listeningOnline.assistantStatus)
        assertEquals(NormalAssistantStatus.ONLINE_MODE, listeningOnline.modeStatus)
    }

    @Test
    fun speechTranscriptValidator_rejectsLatinHallucinationsForHindiAndMarathi() {
        val hindiLatin = SpeechTranscriptValidator.validateForLocale(
            transcript = "My dear, sammi kya hai.",
            locale = SupportedTtsLocale.HI_IN,
            requireDevanagariScript = true
        )
        assertTrue(hindiLatin.isFailure)
        assertTrue(hindiLatin.exceptionOrNull() is UncertainRecognitionException)

        val marathiLatin = SpeechTranscriptValidator.validateForLocale(
            transcript = "Mahaj has some order, kaayahi.",
            locale = SupportedTtsLocale.MR_IN,
            requireDevanagariScript = true
        )
        assertTrue(marathiLatin.isFailure)
        assertTrue(marathiLatin.exceptionOrNull() is UncertainRecognitionException)

        val validHindi = SpeechTranscriptValidator.validateForLocale(
            transcript = "मेरे सामने क्या है?",
            locale = SupportedTtsLocale.HI_IN,
            requireDevanagariScript = true
        )
        assertTrue(validHindi.isSuccess)

        val validMarathi = SpeechTranscriptValidator.validateForLocale(
            transcript = "माझ्यासमोर काय आहे?",
            locale = SupportedTtsLocale.MR_IN,
            requireDevanagariScript = true
        )
        assertTrue(validMarathi.isSuccess)

        val validEnglish = SpeechTranscriptValidator.validateForLocale(
            transcript = "What is in front of me?",
            locale = SupportedTtsLocale.EN_IN,
            requireDevanagariScript = true
        )
        assertTrue(validEnglish.isSuccess)
    }

    @Test
    fun aiAssistantUseCase_uncertainOfflineHindi_speaksRetryAndSkipsGemini() = runTest {
        val modelFile = File.createTempFile("tiny_q5_1", ".bin")
        val cacheDir = kotlin.io.path.createTempDirectory("assistant_uncertain_test").toFile()
        try {
            val nativeApi = CountingFakeWhisperNativeApi().apply {
                nextOutcome = NativeTranscribeOutcome.Success("My dear, sammi kya hai.")
            }
            val modelManager = StaticVerifiedModelManager(modelFile, hasModel = true)
            val engine = WhisperCppSpeechRecognitionEngine(modelManager, nativeApi)
            val speechManager = DefaultSpeechRecognitionManager(
                whisperEngine = engine,
                whisperModelManager = modelManager,
                localPcmRecorder = FakeWavCapturingRecorder(),
                sarvamApi = FakeSarvamService(shouldFail = true),
                networkChecker = object : NetworkConnectivityChecker {
                    override fun isOnline(): Boolean = false
                },
                nativeEnglishRecognizer = FakeNativeEnglishRecognizer(available = false),
                sarvamApiKeyProvider = { "" }
            )

            var geminiCalled = false
            val aiRepo = object : GenerativeAiRepository {
                override val isConfigured: Boolean = true
                override suspend fun generateSceneDescription(imageBytes: ByteArray) = Result.success("unused")
                override suspend fun askAssistant(imageBytes: ByteArray, textPrompt: String): Result<String> {
                    geminiCalled = true
                    return Result.success("unused")
                }
                override suspend fun askAssistantWithAudio(imageBytes: ByteArray, audioBytes: ByteArray, textPrompt: String) =
                    Result.success("unused")
            }

            val cameraRepo = CameraRepositoryImpl(
                Esp32CameraSourcePlaceholder(),
                SampleImageCameraSource({ SampleFramePayload(byteArrayOf(1), 10, 10) }),
                backgroundScope
            )
            val tts = RecordingAssistantTts()
            val prefs = StaticTtsPreferencesRepository(TtsPreferences(preferredLocale = SupportedTtsLocale.HI_IN))

            val useCase = AiAssistantUseCase(
                cacheDirProvider = { cacheDir },
                cameraRepository = cameraRepo,
                generativeAiRepository = aiRepo,
                ttsRepository = tts,
                ttsPreferencesRepository = prefs,
                speechRecognitionManager = speechManager,
                whisperModelManager = modelManager
            )

            val states = useCase().toList()
            assertFalse(geminiCalled)
            val last = states.last()
            assertTrue(last is SceneDescriptionState.Error)
            assertTrue((last as SceneDescriptionState.Error).message.contains("हिंदी"))
            assertEquals("hi", nativeApi.lastLanguageCode)
        } finally {
            modelFile.delete()
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun sarvamApiService_usesUnderscoreLanguageCodeAndTranscribeMode() = runTest {
        val modelFile = File.createTempFile("tiny_q5_1", ".bin")
        val wavFile = File.createTempFile("utt_sarvam", ".wav")
        try {
            val method = SarvamApiService::class.java.methods.first { it.name == "transcribeSpeech" }
            val partAnnotations = method.parameterAnnotations
                .flatten()
                .filterIsInstance<retrofit2.http.Part>()
                .map { it.value }
            assertTrue(partAnnotations.contains("language_code"))
            assertTrue(partAnnotations.contains("mode"))

            val modelManager = StaticVerifiedModelManager(modelFile, hasModel = true)
            val engine = WhisperCppSpeechRecognitionEngine(modelManager, CountingFakeWhisperNativeApi())
            val fakeSarvam = FakeSarvamService(shouldFail = false)
            val manager = DefaultSpeechRecognitionManager(
                whisperEngine = engine,
                whisperModelManager = modelManager,
                localPcmRecorder = FakeWavCapturingRecorder(),
                sarvamApi = fakeSarvam,
                networkChecker = object : NetworkConnectivityChecker {
                    override fun isOnline(): Boolean = true
                },
                nativeEnglishRecognizer = FakeNativeEnglishRecognizer(available = false),
                sarvamApiKeyProvider = { "configured-key" }
            )

            val res = manager.recognizeSingleUtterance(SupportedTtsLocale.MR_IN, wavFile)
            assertTrue(res.isSuccess)
            assertEquals("mr-IN", fakeSarvam.lastLanguageCodeRequested)
            assertEquals("saaras:v4", fakeSarvam.lastModelRequested)
            assertEquals("transcribe", fakeSarvam.lastModeRequested)
            assertEquals(SpeechEngineType.SARVAM_ONLINE, res.getOrThrow().engineType)
        } finally {
            modelFile.delete()
            wavFile.delete()
        }
    }

    private class CountingFakeWhisperNativeApi : WhisperNativeApi {
        var initCount = 0
        var lastLanguageCode: String? = null
        var nextOutcome: NativeTranscribeOutcome = NativeTranscribeOutcome.Success("ok")

        override fun ensureLoaded(): Result<Unit> = Result.success(Unit)
        override fun initFromFile(modelPath: String): Long {
            initCount++
            return 100L + initCount
        }
        override fun free(handlePtr: Long) {}
        override fun cancel(handlePtr: Long) {}
        override fun transcribePcm(
            handlePtr: Long,
            pcmSamples: FloatArray,
            languageCode: String,
            numThreads: Int
        ): NativeTranscribeOutcome {
            lastLanguageCode = languageCode
            return nextOutcome
        }
        override fun getSystemInfo(): String = "NEON"
    }

    private class StaticVerifiedModelManager(
        private val file: File,
        private val hasModel: Boolean
    ) : WhisperModelManager {
        var downloadCallCount = 0
        override val modelState = MutableStateFlow(
            WhisperModelState(
                selectedVariant = WhisperModelVariant.TINY_Q5_1,
                lifecycleState = if (hasModel) WhisperModelLifecycleState.MODEL_VERIFIED else WhisperModelLifecycleState.NOT_DOWNLOADED,
                installedVariants = if (hasModel) setOf(WhisperModelVariant.TINY_Q5_1) else emptySet()
            )
        )

        override fun selectVariant(variant: WhisperModelVariant) {}
        override fun refreshInstalledModels() {}
        override fun hasVerifiedModel(variant: WhisperModelVariant): Boolean = hasModel
        override suspend fun downloadSelectedModel(): Result<File> {
            downloadCallCount++
            return Result.success(file)
        }
        override fun cancelDownload() {}
        override fun verifyModelFile(variant: WhisperModelVariant): Result<File> =
            if (hasModel) Result.success(file) else Result.failure(IOException("Missing model"))
        override fun deleteModel(variant: WhisperModelVariant) = Result.success(Unit)
        override fun reportModelLoading(variant: WhisperModelVariant) {}
        override fun reportModelReady(variant: WhisperModelVariant, initLatencyMs: Long) {}
        override fun reportModelTranscribing(variant: WhisperModelVariant) {}
        override fun reportModelUnloaded() {}
        override fun reportModelError(message: String) {}
    }

    private class FakeWavCapturingRecorder : LocalPcmRecorder {
        override val state = MutableStateFlow(PcmRecorderState.IDLE)
        override val lastRecording = MutableStateFlow<PcmRecordingResult?>(null)
        override val lastError = MutableStateFlow<String?>(null)
        override val isAudioFocusHeld = MutableStateFlow(false)
        override val isPlayingBack = MutableStateFlow(false)

        override fun startRecording(outputWavFile: File): Result<Unit> = Result.success(Unit)
        override fun stopRecording(): Result<PcmRecordingResult> = Result.failure(IllegalStateException())
        override suspend fun recordUtteranceAutoStop(
            outputWavFile: File,
            maxDurationMs: Long,
            silenceTimeoutMs: Long,
            noSpeechTimeoutMs: Long
        ): Result<PcmRecordingResult> {
            val samples = ShortArray(8_000) { i -> ((i % 200) * 50).toShort() }
            val pcm = ByteArray(samples.size * 2)
            ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(samples)
            val header = WavHeaderUtil.buildWavHeader(pcm.size.toLong(), 16_000, 1, 16)
            outputWavFile.parentFile?.mkdirs()
            outputWavFile.writeBytes(header + pcm)
            val rec = PcmRecordingResult(
                filePath = outputWavFile.absolutePath,
                sampleRateHz = 16_000,
                channelCount = 1,
                bitsPerSample = 16,
                durationMs = 500L,
                sampleCount = samples.size,
                peakAmplitude = 9_950
            )
            lastRecording.value = rec
            return Result.success(rec)
        }

        override fun playLastRecording() = Result.success(Unit)
        override fun stopPlayback() {}
        override fun release() {}
    }

    private class FakeSarvamService(private val shouldFail: Boolean) : SarvamApiService {
        var lastLanguageCodeRequested: String? = null
        var lastModelRequested: String? = null
        var lastModeRequested: String? = null

        override suspend fun generateSpeech(request: SarvamTtsRequest): SarvamTtsResponse =
            SarvamTtsResponse(emptyList())

        override suspend fun translateSpeechToText(
            file: MultipartBody.Part,
            model: RequestBody,
            prompt: RequestBody?,
            languageCode: RequestBody?
        ): SarvamSttResponse = SarvamSttResponse("unused")

        override suspend fun transcribeSpeech(
            file: MultipartBody.Part,
            model: RequestBody,
            prompt: RequestBody?,
            languageCode: RequestBody?,
            mode: RequestBody?
        ): SarvamSttResponse {
            fun readPart(body: RequestBody?): String? = body?.let {
                val buf = okio.Buffer()
                it.writeTo(buf)
                buf.readUtf8()
            }
            lastModelRequested = readPart(model)
            lastLanguageCodeRequested = readPart(languageCode)
            lastModeRequested = readPart(mode)
            if (shouldFail) throw IOException("Simulated Sarvam network failure")
            return SarvamSttResponse("online sarvam transcript", lastLanguageCodeRequested)
        }
    }

    private class FakeNativeEnglishRecognizer(
        private val available: Boolean,
        result: Result<String> = Result.success("english default")
    ) : NativeEnglishRecognizer {
        var nextResult = result
        override fun isOnDeviceAvailable(): Boolean = available
        override suspend fun recognizeOnceEnIn(
            timeoutMs: Long,
            onReadyForSpeech: () -> Unit
        ): Result<String> {
            onReadyForSpeech()
            return nextResult
        }
        override fun cancel() {}
    }

    private class RecordingAssistantTts : TtsRepository {
        val spokenTexts = mutableListOf<String>()
        val spokenLocales = mutableListOf<String>()
        override fun speak(text: String) {
            spokenTexts.add(text)
        }
        override fun speakInLocale(text: String, localeTag: String) {
            spokenTexts.add(text)
            spokenLocales.add(localeTag)
        }
        override suspend fun speakAndAwait(text: String, localeTag: String?) {
            spokenTexts.add(text)
            localeTag?.let { spokenLocales.add(it) }
        }
        override fun stop() {}
        override fun shutdown() {}
    }

    private class StaticTtsPreferencesRepository(initial: TtsPreferences) : TtsPreferencesRepository {
        override val preferences = MutableStateFlow(initial)
        override fun setPreferredLocale(locale: SupportedTtsLocale) {
            preferences.value = preferences.value.copy(preferredLocale = locale)
        }
        override fun setSpeechRate(rate: Float) {}
        override fun setPitch(pitch: Float) {}
    }
}
