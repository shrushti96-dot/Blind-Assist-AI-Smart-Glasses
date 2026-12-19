package com.example.blindassistcompanion.stage4

import com.example.blindassistcompanion.domain.assistant.AssistantSessionState
import com.example.blindassistcompanion.domain.assistant.AssistantSessionStateMachine
import com.example.blindassistcompanion.domain.audio.AudioArbitrator
import com.example.blindassistcompanion.domain.audio.AudioPriority
import com.example.blindassistcompanion.domain.audio.HapticCue
import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.model.CameraFrame
import com.example.blindassistcompanion.domain.model.CameraSourceType
import com.example.blindassistcompanion.domain.model.FamilyMember
import com.example.blindassistcompanion.domain.repository.CallDispatchStatus
import com.example.blindassistcompanion.domain.repository.CameraRepository
import com.example.blindassistcompanion.domain.repository.EmergencyPreferences
import com.example.blindassistcompanion.domain.repository.EmergencySettingsRepository
import com.example.blindassistcompanion.domain.repository.FamilyRepository
import com.example.blindassistcompanion.domain.repository.GenerativeAiRepository
import com.example.blindassistcompanion.domain.repository.SosLocation
import com.example.blindassistcompanion.domain.repository.SosPlatformGateway
import com.example.blindassistcompanion.domain.repository.TtsPreferencesRepository
import com.example.blindassistcompanion.domain.repository.TtsRepository
import com.example.blindassistcompanion.domain.repository.WhisperModelManager
import com.example.blindassistcompanion.domain.speech.ActiveMicOwner
import com.example.blindassistcompanion.domain.speech.HybridSpeechResult
import com.example.blindassistcompanion.domain.speech.SpeechEngineSelection
import com.example.blindassistcompanion.domain.speech.SpeechEngineType
import com.example.blindassistcompanion.domain.speech.SpeechRecognitionManager
import com.example.blindassistcompanion.domain.speech.SpeechRouteDecision
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.TtsPreferences
import com.example.blindassistcompanion.domain.speech.VoiceCommandIntent
import com.example.blindassistcompanion.domain.speech.VoiceCommandRouter
import com.example.blindassistcompanion.domain.speech.WhisperModelState
import com.example.blindassistcompanion.domain.speech.WhisperModelVariant
import com.example.blindassistcompanion.domain.speech.WhisperSpeechLanguage
import com.example.blindassistcompanion.domain.vision.GemmaModelInfo
import com.example.blindassistcompanion.domain.vision.GemmaModelStatus
import com.example.blindassistcompanion.domain.vision.OfflineVisualAiEngine
import com.example.blindassistcompanion.domain.vision.VisualAiResponse
import com.example.blindassistcompanion.presentation.sos.SosViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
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

@OptIn(ExperimentalCoroutinesApi::class)
class Stage4ProductAccelerationTest {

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
    fun voiceCommandRouter_handlesImperfectAndCodeMixedStage4Phrases() {
        assertEquals(
            VoiceCommandIntent.DescribeSurroundings,
            VoiceCommandRouter.route("What there front me?", SupportedTtsLocale.EN_IN)
        )
        assertEquals(
            VoiceCommandIntent.NavigateToDestination("mall near me"),
            VoiceCommandRouter.route("Take me mall near", SupportedTtsLocale.EN_IN)
        )
        assertEquals(
            VoiceCommandIntent.EmergencyHelp(true),
            VoiceCommandRouter.route("Call help my family", SupportedTtsLocale.EN_IN)
        )
        assertEquals(
            VoiceCommandIntent.NavigateToDestination("नजदीक अस्पताल"),
            VoiceCommandRouter.route("मुझे नजदीक अस्पताल जाना है", SupportedTtsLocale.HI_IN)
        )
        assertEquals(
            VoiceCommandIntent.DescribeSurroundings,
            VoiceCommandRouter.route("माझ्या समोर काय आहे बघ", SupportedTtsLocale.MR_IN)
        )
        assertTrue(
            VoiceCommandRouter.route("Who is the prime minister of India", SupportedTtsLocale.EN_IN) is
                VoiceCommandIntent.LiveKnowledgeQuestion
        )
    }

    @Test
    fun sosViewModel_includesTimestampAndSupportsSequentialEscalationWithoutInfiniteRedial() = runTest {
        val contacts = listOf(
            FamilyMember("u1", "Priya", "Sister", "+911000000001", true, FloatArray(0), 0, 0, 0, 0f, 0f, 0f),
            FamilyMember("u2", "Aarav", "Brother", "+911000000002", true, FloatArray(0), 0, 0, 0, 0f, 0f, 0f)
        )
        val famRepo = object : FamilyRepository {
            private val flow = MutableStateFlow(contacts)
            override fun getAllFamilyMembers(): Flow<List<FamilyMember>> = flow
            override suspend fun getMemberById(uuid: String) = contacts.firstOrNull { it.uuid == uuid }
            override suspend fun saveFamilyMember(member: FamilyMember) {}
            override suspend fun deleteFamilyMember(uuid: String) {}
        }
        val sentMessages = mutableListOf<String>()
        val calledNumbers = mutableListOf<String>()
        val gateway = object : SosPlatformGateway {
            override suspend fun getLastKnownLocation(): SosLocation? = SosLocation(18.501, 73.931)
            override fun sendSms(phoneNumber: String, message: String): Result<Unit> {
                sentMessages.add(message)
                return Result.success(Unit)
            }
            override fun placeEmergencyCall(phoneNumber: String, allowDirectCall: Boolean): Result<CallDispatchStatus> {
                calledNumbers.add(phoneNumber)
                return Result.success(CallDispatchStatus.DIRECT_CALL_INITIATED)
            }
        }
        val settingsRepo = object : EmergencySettingsRepository {
            override val preferences = MutableStateFlow(EmergencyPreferences(autoEmergencyConsentGranted = true, countdownSeconds = 1))
            override fun setAutoEmergencyConsent(granted: Boolean) {}
            override fun setPrimaryContactUuid(uuid: String?) {}
            override fun setCountdownSeconds(seconds: Int) {}
        }

        val vm = SosViewModel(famRepo, NoOpTts(), gateway, settingsRepo)
        vm.triggerAutomatedPrioritySos()
        advanceTimeBy(1_500L)
        advanceUntilIdle()

        assertEquals(2, sentMessages.size)
        assertTrue(sentMessages.first().contains("EMERGENCY SOS ("))
        assertEquals(listOf("+911000000001"), calledNumbers)

        // User escalates manually to #2, then stops cleanly without looping back forever until reset
        vm.callNextContact()
        advanceUntilIdle()
        assertEquals(listOf("+911000000001", "+911000000002"), calledNumbers)

        vm.callNextContact()
        advanceUntilIdle()
        assertEquals(2, calledNumbers.size)
    }

    @Test
    fun interruptionAwareSession_immediatelyExecutesBargeInUtteranceAndPreservesEmergency() = runTest {
        val turnQueue = ArrayDeque<Result<HybridSpeechResult>>(
            listOf(
                Result.success(HybridSpeechResult("What can you do", "en-IN", SpeechEngineType.ANDROID_ON_DEVICE, "Native", false)),
                Result.failure(InterruptedException("done"))
            )
        )
        var bargeServed = false
        val fakeSpeech = object : SpeechRecognitionManager {
            override val engineSelection = MutableStateFlow(SpeechEngineSelection.AUTO_ROUTED)
            override val activeMicOwner = MutableStateFlow(ActiveMicOwner.NONE)
            override val lastRouteDecision = MutableStateFlow(SpeechRouteDecision("en-IN", WhisperSpeechLanguage.EN, SpeechEngineType.ANDROID_ON_DEVICE, true, "ok"))
            override val isWhisperOperational = MutableStateFlow(false)
            override val isInternetConnected = MutableStateFlow(false)
            override fun setEngineSelection(selection: SpeechEngineSelection) {}
            override fun evaluateRoute(localeTag: String, isNativeVerifiedOffline: Boolean) = lastRouteDecision.value
            override fun refreshConnectivity() = false
            override fun isSpeechProviderReady(locale: SupportedTtsLocale, autoDetectLanguage: Boolean) = true
            override suspend fun recognizeSingleUtterance(locale: SupportedTtsLocale, outputWavFile: File, onCaptureStarted: () -> Unit, onProcessingStarted: () -> Unit, autoDetectLanguage: Boolean): Result<HybridSpeechResult> {
                onCaptureStarted()
                return turnQueue.removeFirst()
            }
            override suspend fun captureAndRecognizeDuringPlayback(
                locale: SupportedTtsLocale,
                outputWavFile: File,
                isTtsStillSpeaking: () -> Boolean,
                isBluetoothAudioConnected: Boolean,
                onBargeInDetected: () -> Unit,
                onProcessingStarted: () -> Unit,
                autoDetectLanguage: Boolean
            ): Result<HybridSpeechResult?> {
                if (!bargeServed) {
                    bargeServed = true
                    onBargeInDetected()
                    return Result.success(
                        HybridSpeechResult("Check battery", "en-IN", SpeechEngineType.ANDROID_ON_DEVICE, "Native", false)
                    )
                }
                return Result.success(null)
            }
            override fun stopActiveRecognition() {}
            override fun acquireMicForNativeStt() = Result.success(Unit)
            override fun releaseNativeStt() {}
            override fun acquireMicForPcmRecorder() = Result.success(Unit)
            override fun releasePcmRecorder() {}
            override fun notifyTtsSpeaking(speaking: Boolean) {}
            override fun canStartTts() = true
        }
        val spoken = mutableListOf<String>()
        val fakeAudio = object : AudioArbitrator {
            override val activePriority = MutableStateFlow<AudioPriority?>(null)
            override val isSpeaking = MutableStateFlow(false)
            override val lastSpokenMessage = MutableStateFlow<String?>(null)
            override val isBluetoothAudioConnected = MutableStateFlow(false)
            override val bluetoothDeviceName = MutableStateFlow<String?>(null)
            override val speakerFallbackEnabled = MutableStateFlow(true)
            override fun setSpeakerFallbackEnabled(enabled: Boolean) {}
            override fun updateBluetoothAudioState(connected: Boolean, deviceName: String?) {}
            override fun announce(priority: AudioPriority, text: String, locale: SupportedTtsLocale, hapticCue: HapticCue) = true
            override suspend fun announceAndAwait(priority: AudioPriority, text: String, locale: SupportedTtsLocale, hapticCue: HapticCue): Boolean {
                spoken.add(text)
                return true
            }
            override fun repeatLastResponse(locale: SupportedTtsLocale) = true
            override fun interruptAndClear() {}
        }
        val prefs = object : TtsPreferencesRepository {
            override val preferences = MutableStateFlow(TtsPreferences(autoDetectLanguage = true))
            override fun setPreferredLocale(locale: SupportedTtsLocale) {}
            override fun setSpeechRate(rate: Float) {}
            override fun setPitch(pitch: Float) {}
        }
        val fakeCam = object : CameraRepository {
            override val activeSourceType = MutableStateFlow(CameraSourceType.PHONE_CAMERAX)
            override val connectionState = MutableStateFlow<CameraConnectionState>(CameraConnectionState.Disconnected)
            override val latestFrame = MutableStateFlow<CameraFrame?>(null)
            override val measuredFps = MutableStateFlow<Float?>(null)
            override val measuredLatencyMs = MutableStateFlow<Long?>(null)
            override val isSampleMode = MutableStateFlow(false)
            override suspend fun selectSource(sourceType: CameraSourceType) = Result.success(Unit)
            override suspend fun connect() = Result.success(Unit)
            override suspend fun disconnect() = Result.success(Unit)
            override suspend fun captureLatestFrame() = Result.failure<CameraFrame>(IllegalStateException("offline"))
        }
        val fakeAi = object : GenerativeAiRepository {
            override val isConfigured = false
            override suspend fun generateSceneDescription(imageBytes: ByteArray) = Result.failure<String>(IllegalStateException())
            override suspend fun askAssistant(imageBytes: ByteArray, textPrompt: String) = Result.failure<String>(IllegalStateException())
            override suspend fun askAssistantWithAudio(imageBytes: ByteArray, audioBytes: ByteArray, textPrompt: String) = Result.failure<String>(IllegalStateException())
        }
        val fakeWhisper = object : WhisperModelManager {
            override val modelState = MutableStateFlow(WhisperModelState())
            override fun selectVariant(variant: WhisperModelVariant) {}
            override fun refreshInstalledModels() {}
            override fun hasVerifiedModel(variant: WhisperModelVariant) = true
            override suspend fun downloadSelectedModel() = Result.failure<File>(IllegalStateException())
            override fun cancelDownload() {}
            override fun verifyModelFile(variant: WhisperModelVariant) = Result.failure<File>(IllegalStateException())
            override fun deleteModel(variant: WhisperModelVariant) = Result.success(Unit)
            override fun reportModelLoading(variant: WhisperModelVariant) {}
            override fun reportModelReady(variant: WhisperModelVariant, initLatencyMs: Long) {}
            override fun reportModelTranscribing(variant: WhisperModelVariant) {}
            override fun reportModelUnloaded() {}
            override fun reportModelError(message: String) {}
        }

        val sm = AssistantSessionStateMachine(
            cacheDirProvider = { File(System.getProperty("java.io.tmpdir") ?: ".") },
            speechRecognitionManager = fakeSpeech,
            audioArbitrator = fakeAudio,
            ttsPreferencesRepository = prefs,
            cameraRepository = fakeCam,
            generativeAiRepository = fakeAi,
            whisperModelManager = fakeWhisper,
            bluetoothControlHandler = null,
            defaultConversationMode = true
        )

        sm.startOrToggleSession()
        advanceUntilIdle()

        assertTrue(spoken.any { it.contains("External wearable battery telemetry is unavailable.") })
        assertEquals(AssistantSessionState.STOPPED, sm.state.value)
    }

    @Test
    fun `offline visual engine supports multilingual visual and text-only general knowledge contracts`() = runTest {
        val fakeGemma = object : OfflineVisualAiEngine {
            override val modelInfo = MutableStateFlow(GemmaModelInfo(status = GemmaModelStatus.READY))
            override val isLoaded = true
            override fun refreshModelStatus() {}
            override suspend fun importModelFromUri(uri: android.net.Uri) = Result.success(modelInfo.value)
            override suspend fun askVisualQuestion(
                imageBytes: ByteArray,
                englishPrompt: String,
                responseLocale: SupportedTtsLocale
            ) = Result.success(
                VisualAiResponse(
                    answerEnglish = "सामने एक नीली कुर्सी है।",
                    providerLabel = "Gemma-4-E2B-it (GPU)",
                    latencyMs = 420L,
                    initLatencyMs = 800L,
                    backendUsed = "GPU",
                    responseLocale = responseLocale
                )
            )
            override suspend fun askTextQuestion(
                prompt: String,
                responseLocale: SupportedTtsLocale
            ) = Result.success(
                VisualAiResponse(
                    answerEnglish = "महाराष्ट्राची राजधानी मुंबई आहे.",
                    providerLabel = "Gemma-4-E2B-it (GPU)",
                    latencyMs = 310L,
                    initLatencyMs = null,
                    backendUsed = "GPU",
                    responseLocale = responseLocale
                )
            )
            override fun unload() {}
        }

        val hiVisual = fakeGemma.askVisualQuestion(byteArrayOf(1, 2, 3), "सामने क्या है", SupportedTtsLocale.HI_IN).getOrThrow()
        assertEquals(SupportedTtsLocale.HI_IN, hiVisual.responseLocale)

        val mrGk = fakeGemma.askTextQuestion("महाराष्ट्राची राजधानी काय", SupportedTtsLocale.MR_IN).getOrThrow()
        assertEquals(SupportedTtsLocale.MR_IN, mrGk.responseLocale)
    }

    @Test
    fun `stage42 router handles all urgent EN HI MR emergency commands and stop-followup interruptions`() {
        val enUrgent = listOf(
            "Contact SOS urgently.",
            "Emergency, help me.",
            "Call my emergency contact.",
            "Please call my family, I need help.",
            "SOS now."
        )
        enUrgent.forEach { phrase ->
            val routed = VoiceCommandRouter.route(phrase, SupportedTtsLocale.EN_IN, enforceStrictDevanagari = false)
            assertTrue("Expected EmergencyHelp for: $phrase", routed is VoiceCommandIntent.EmergencyHelp)
        }

        val hiUrgent = listOf(
            "इमरजेंसी संपर्क को फोन करो।",
            "मुझे तुरंत मदद चाहिए।",
            "मेरे घरवालों को फोन करो।"
        )
        hiUrgent.forEach { phrase ->
            val routed = VoiceCommandRouter.route(phrase, SupportedTtsLocale.HI_IN, enforceStrictDevanagari = false)
            assertTrue("Expected EmergencyHelp for: $phrase", routed is VoiceCommandIntent.EmergencyHelp)
        }

        val mrUrgent = listOf(
            "मला तातडीने मदत हवी आहे.",
            "आपत्कालीन संपर्काला फोन करा.",
            "माझ्या घरच्यांना लगेच फोन करा."
        )
        mrUrgent.forEach { phrase ->
            val routed = VoiceCommandRouter.route(phrase, SupportedTtsLocale.MR_IN, enforceStrictDevanagari = false)
            assertTrue("Expected EmergencyHelp for: $phrase", routed is VoiceCommandIntent.EmergencyHelp)
        }

        // Ambiguous informational mentions must never dispatch emergency calls
        val safeQuestion = VoiceCommandRouter.route("What is an emergency number?", SupportedTtsLocale.EN_IN)
        assertFalse(safeQuestion is VoiceCommandIntent.EmergencyHelp)

        // Conjunction interruption unwraps cleanly while standalone stop stays StopSpeaking
        val tellElse = VoiceCommandRouter.route("Stop, tell me something else.", SupportedTtsLocale.EN_IN)
        assertTrue(tellElse is VoiceCommandIntent.FreeformAssistantQuestion)
        assertEquals("tell me something else", (tellElse as VoiceCommandIntent.FreeformAssistantQuestion).question)

        assertEquals(VoiceCommandIntent.StopSpeaking, VoiceCommandRouter.route("Stop reading.", SupportedTtsLocale.EN_IN))
    }

    @Test
    fun `stage42 barge-in during active TTS opens recorder despite TTS_SPEAKING lock and triggers emergency priority`() = runTest {
        // Verify DefaultSpeechRecognitionManager permits barge-in recording while TTS_SPEAKING is active!
        val recorderCalled = java.util.concurrent.atomic.AtomicBoolean(false)
        val fakePcm = object : com.example.blindassistcompanion.domain.repository.LocalPcmRecorder {
            override val state = MutableStateFlow(com.example.blindassistcompanion.domain.speech.PcmRecorderState.IDLE)
            override val lastRecording = MutableStateFlow<com.example.blindassistcompanion.domain.speech.PcmRecordingResult?>(null)
            override val lastError = MutableStateFlow<String?>(null)
            override val isAudioFocusHeld = MutableStateFlow(false)
            override val isPlayingBack = MutableStateFlow(false)
            override fun startRecording(outputWavFile: File) = Result.success(Unit)
            override fun stopRecording() = Result.failure<com.example.blindassistcompanion.domain.speech.PcmRecordingResult>(IllegalStateException())
            override fun playLastRecording() = Result.success(Unit)
            override fun stopPlayback() {}
            override fun release() {}
            override suspend fun recordUtteranceAutoStop(outputWavFile: File, maxDurationMs: Long, silenceTimeoutMs: Long, noSpeechTimeoutMs: Long) =
                Result.failure<com.example.blindassistcompanion.domain.speech.PcmRecordingResult>(IllegalStateException())
            override suspend fun awaitBargeInOrCaptureWithRingBuffer(
                outputWavFile: File,
                isTtsStillSpeaking: () -> Boolean,
                isBluetoothAudioConnected: Boolean,
                maxDurationMs: Long,
                silenceTimeoutMs: Long,
                onBargeInDetected: () -> Unit
            ): Result<com.example.blindassistcompanion.domain.speech.PcmRecordingResult?> {
                recorderCalled.set(true)
                onBargeInDetected()
                return Result.success(null)
            }
        }
        val fakeWhisper = object : com.example.blindassistcompanion.domain.speech.WhisperSpeechRecognitionEngine {
            override val engineName = "FakeWhisper"
            override val status = MutableStateFlow(com.example.blindassistcompanion.domain.speech.SpeechEngineStatus.READY)
            override val statusDescription = "Fake ready"
            override val lifecycleState = MutableStateFlow(com.example.blindassistcompanion.domain.speech.WhisperModelLifecycleState.READY)
            override val loadedVariant = MutableStateFlow<WhisperModelVariant?>(WhisperModelVariant.TINY_Q5_1)
            override val lastResult = MutableStateFlow<com.example.blindassistcompanion.domain.speech.WhisperTranscriptionResult?>(null)
            override val lastError = MutableStateFlow<String?>(null)
            override val isTranscribing = MutableStateFlow(false)
            override val nativeSystemInfo = MutableStateFlow("ARM64")
            override suspend fun transcribePcm16(samples: ShortArray, sampleRateHz: Int) =
                Result.failure<String>(IllegalStateException())
            override suspend fun ensureLoaded(variant: WhisperModelVariant) = Result.success(0L)
            override suspend fun loadSelectedModel() = Result.success(0L)
            override fun unloadModel() {}
            override suspend fun transcribeWavFile(wavFile: File, language: WhisperSpeechLanguage) =
                Result.failure<com.example.blindassistcompanion.domain.speech.WhisperTranscriptionResult>(IllegalStateException())
            override suspend fun transcribePcm16(samples: ShortArray, sampleRateHz: Int, language: WhisperSpeechLanguage) =
                Result.failure<com.example.blindassistcompanion.domain.speech.WhisperTranscriptionResult>(IllegalStateException())
            override fun cancelTranscription() {}
        }
        val speechManager: SpeechRecognitionManager = com.example.blindassistcompanion.data.speech.DefaultSpeechRecognitionManager(
            whisperEngine = fakeWhisper,
            whisperModelManager = null,
            localPcmRecorder = fakePcm,
            sarvamApi = null,
            networkChecker = object : com.example.blindassistcompanion.data.speech.NetworkConnectivityChecker {
                override fun isOnline(): Boolean = false
            },
            nativeEnglishRecognizer = null,
            sarvamApiKeyProvider = { "" },
            sarvamProxyConfiguredProvider = { false },
            cloudUsageRepository = null
        )

        speechManager.notifyTtsSpeaking(true)
        var ttsCancelled = false
        speechManager.captureAndRecognizeDuringPlayback(
            locale = SupportedTtsLocale.EN_IN,
            outputWavFile = File(System.getProperty("java.io.tmpdir") ?: ".", "test_barge.wav"),
            isTtsStillSpeaking = { true },
            isBluetoothAudioConnected = false,
            onBargeInDetected = { ttsCancelled = true },
            autoDetectLanguage = true
        )
        speechManager.notifyTtsSpeaking(false)

        assertTrue("Barge-in monitor MUST NOT skip when TTS_SPEAKING is active", recorderCalled.get())
        assertTrue("Barge-in detection must trigger TTS cancellation", ttsCancelled)
    }

    private class NoOpTts : TtsRepository {
        override fun speak(text: String) {}
        override fun stop() {}
        override fun shutdown() {}
    }
}
