package com.example.blindassistcompanion.stage32

import com.example.blindassistcompanion.data.camera.Esp32CameraSourcePlaceholder
import com.example.blindassistcompanion.data.camera.SampleFramePayload
import com.example.blindassistcompanion.data.camera.SampleImageCameraSource
import com.example.blindassistcompanion.data.repository.CameraRepositoryImpl
import com.example.blindassistcompanion.data.vision.LetterboxTransform
import com.example.blindassistcompanion.data.vision.ObjectDetectionPostProcessor
import com.example.blindassistcompanion.data.vision.OcrReadingOrderFormatter
import com.example.blindassistcompanion.data.vision.RawOcrBlock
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
import com.example.blindassistcompanion.domain.repository.CameraSource
import com.example.blindassistcompanion.domain.repository.EmergencyPreferences
import com.example.blindassistcompanion.domain.repository.EmergencySettingsRepository
import com.example.blindassistcompanion.domain.repository.FamilyRepository
import com.example.blindassistcompanion.domain.repository.GenerativeAiRepository
import com.example.blindassistcompanion.domain.repository.NoSpeechTimeoutException
import com.example.blindassistcompanion.domain.repository.SosDeliveryState
import com.example.blindassistcompanion.domain.repository.SosLocation
import com.example.blindassistcompanion.domain.repository.SosPlatformGateway
import com.example.blindassistcompanion.domain.repository.TtsPreferencesRepository
import com.example.blindassistcompanion.domain.repository.TtsRepository
import com.example.blindassistcompanion.domain.repository.WhisperModelManager
import com.example.blindassistcompanion.domain.speech.HybridSpeechResult
import com.example.blindassistcompanion.domain.speech.ReadingSpeechFormatter
import com.example.blindassistcompanion.domain.speech.SpeechEngineSelection
import com.example.blindassistcompanion.domain.speech.SpeechEngineType
import com.example.blindassistcompanion.domain.speech.SpeechRecognitionManager
import com.example.blindassistcompanion.domain.speech.SpeechRouteDecision
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.TtsPreferences
import com.example.blindassistcompanion.domain.speech.UnifiedLanguageManager
import com.example.blindassistcompanion.domain.speech.VoiceCommandIntent
import com.example.blindassistcompanion.domain.speech.VoiceCommandRouter
import com.example.blindassistcompanion.domain.speech.WhisperModelState
import com.example.blindassistcompanion.domain.speech.WhisperModelVariant
import com.example.blindassistcompanion.domain.speech.WhisperSpeechLanguage
import com.example.blindassistcompanion.domain.vision.BoundingBoxNormalized
import com.example.blindassistcompanion.domain.vision.DetectedObject
import com.example.blindassistcompanion.domain.vision.HorizontalZone
import com.example.blindassistcompanion.domain.vision.ObstacleTemporalTracker
import com.example.blindassistcompanion.domain.vision.OcrParagraph
import com.example.blindassistcompanion.domain.vision.OcrTextResult
import com.example.blindassistcompanion.presentation.sos.SosViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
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

@OptIn(ExperimentalCoroutinesApi::class)
class Stage32CoreRepairTest {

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
    fun voiceCommandRouter_extractsDynamicNavigationAndFlexBoardOcrAndHindiMarathiRepeat() {
        val en1 = VoiceCommandRouter.route("Navigate me to Noble Hospital in Hadapsar", SupportedTtsLocale.EN_IN)
        assertEquals(VoiceCommandIntent.NavigateToDestination("noble hospital in hadapsar"), en1)

        val en2 = VoiceCommandRouter.route("Take me to Pune Railway Station please", SupportedTtsLocale.EN_IN)
        assertEquals(VoiceCommandIntent.NavigateToDestination("pune railway station"), en2)

        val en3 = VoiceCommandRouter.route("Navigate to the nearest pharmacy", SupportedTtsLocale.EN_IN)
        assertEquals(VoiceCommandIntent.NavigateToDestination("nearest pharmacy"), en3)

        val hiNav = VoiceCommandRouter.route("मुझे नोबल हॉस्पिटल हड़पसर ले चलो", SupportedTtsLocale.HI_IN)
        assertEquals(VoiceCommandIntent.NavigateToDestination("नोबल हॉस्पिटल हड़पसर"), hiNav)

        val mrNav = VoiceCommandRouter.route("मला हडपसरमधील नोबल हॉस्पिटलमध्ये घेऊन चल", SupportedTtsLocale.MR_IN)
        assertEquals(VoiceCommandIntent.NavigateToDestination("हडपसरमधील नोबल हॉस्पिटल"), mrNav)

        val ambig = VoiceCommandRouter.route("Navigate", SupportedTtsLocale.EN_IN)
        assertEquals(VoiceCommandIntent.AskNavigationDestination, ambig)

        val flexOcr = VoiceCommandRouter.route("Read the text in front of me which is on the flex board", SupportedTtsLocale.EN_IN)
        assertEquals(VoiceCommandIntent.ReadText, flexOcr)

        assertEquals(VoiceCommandIntent.RepeatLastResponse, VoiceCommandRouter.route("फिर से बताओ", SupportedTtsLocale.HI_IN))
        assertEquals(VoiceCommandIntent.RepeatLastResponse, VoiceCommandRouter.route("पुन्हा सांग", SupportedTtsLocale.MR_IN))
        assertEquals(VoiceCommandIntent.PauseReading, VoiceCommandRouter.route("Pause reading", SupportedTtsLocale.EN_IN))
        assertEquals(VoiceCommandIntent.ContinueReading, VoiceCommandRouter.route("Continue reading", SupportedTtsLocale.EN_IN))
        assertEquals(VoiceCommandIntent.RepeatReading, VoiceCommandRouter.route("Repeat reading", SupportedTtsLocale.EN_IN))
    }

    @Test
    fun ocrFormatterAndReadingController_preserveNumbersAndBuildNaturalSentenceParagraphPauses() {
        val blocks = listOf(
            RawOcrBlock("NOBLE HOSPITAL", 20, 10, 400, 50, fromDevanagariRecognizer = false, blockIndex = 0),
            RawOcrBlock("x", 500, 490, 506, 496, fromDevanagariRecognizer = false, blockIndex = 9), // speck dropped
            RawOcrBlock("Dr. Kale visits at 10:30 p.m. Fee is Rs. 250.50.", 20, 100, 450, 140, fromDevanagariRecognizer = false, blockIndex = 1),
            RawOcrBlock("Emergency desk open 24 hours. Dial 108.", 20, 148, 450, 184, fromDevanagariRecognizer = false, blockIndex = 1),
            RawOcrBlock("आपत्कालीन विभाग २४ तास सुरू", 20, 260, 420, 300, fromDevanagariRecognizer = true, blockIndex = 2)
        )
        val paragraphs = OcrReadingOrderFormatter.mergeIntoParagraphs(blocks)
        assertEquals(3, paragraphs.size)
        assertTrue(paragraphs[0].isHeading)
        assertFalse(paragraphs[1].text.contains("x\n"))

        val ocr = OcrTextResult(
            fullText = paragraphs.joinToString("\n\n") { it.text },
            blockCount = blocks.size,
            containsDevanagari = true,
            containsLatin = true,
            isBlurryOrDark = false,
            sharpnessScore = 80f,
            meanLuminance = 130f,
            latencyMs = 40L,
            paragraphs = paragraphs
        )
        val chunks = ReadingSpeechFormatter.buildReadingChunks(ocr, SupportedTtsLocale.MR_IN)
        assertTrue(chunks.size >= 4)
        assertTrue(chunks[0].isHeading)
        assertTrue(chunks[0].pauseAfterMs >= 600L)
        assertTrue(chunks.any { it.text.contains("10:30 PM") })
        assertTrue(chunks.any { it.text.contains("Rupees 250.50") })
        assertTrue(chunks.any { it.text.contains("108.") })
        assertEquals(SupportedTtsLocale.MR_IN, chunks.last().locale)
    }

    @Test
    fun ssdLetterboxRestoreAndObstacleTemporalTracker_enforceConsistencyAndCooldown() {
        val letterbox = LetterboxTransform.compute(640, 480, 320) // padY = 40px on 320x320
        val ssd = ObjectDetectionPostProcessor.parseSsdDetections(
            locations = floatArrayOf(0.25f, 0.40f, 0.75f, 0.60f),
            classes = floatArrayOf(0f),
            scores = floatArrayOf(0.88f),
            count = 1,
            labels = listOf("person"),
            letterbox = letterbox
        )
        assertEquals(1, ssd.size)
        assertEquals(HorizontalZone.CENTER, ssd[0].zone)

        val tracker = ObstacleTemporalTracker(minConsecutiveFrames = 2, duplicateCooldownMs = 5_000L)
        val chairLeft = DetectedObject("chair", 0.75f, BoundingBoxNormalized(0.05f, 0.2f, 0.25f, 0.8f), HorizontalZone.LEFT)
        // Frame 1: not yet consistent
        assertNull(tracker.evaluateFrame(listOf(chairLeft), 1_000L))
        // Frame 2: confirmed
        val alert1 = tracker.evaluateFrame(listOf(chairLeft), 1_800L)
        assertNotNull(alert1)
        assertEquals("chair", alert1?.label)
        // Frame 3 within 5s cooldown: suppressed
        assertNull(tracker.evaluateFrame(listOf(chairLeft), 3_000L))
        // Frame 4 after cooldown: fires again
        assertNotNull(tracker.evaluateFrame(listOf(chairLeft), 7_000L))
    }

    @Test
    fun automatedPrioritySos_supports5sCancelBoundedLocationSmsAllAndPrimaryCall() = runTest {
        val contacts = listOf(
            FamilyMember("u1", "Mom", "Mother", "+911111111111", true, FloatArray(0), 0, 0, 0, 0f, 0f, 0f),
            FamilyMember("u2", "Brother", "Brother", "+912222222222", true, FloatArray(0), 0, 0, 0, 0f, 0f, 0f)
        )
        val famRepo = object : FamilyRepository {
            private val flow = MutableStateFlow(contacts)
            override fun getAllFamilyMembers(): Flow<List<FamilyMember>> = flow
            override suspend fun getMemberById(uuid: String) = contacts.firstOrNull { it.uuid == uuid }
            override suspend fun saveFamilyMember(member: FamilyMember) {}
            override suspend fun deleteFamilyMember(uuid: String) {}
        }
        val sentSmsNumbers = mutableListOf<String>()
        val calledNumbers = mutableListOf<String>()
        val gateway = object : SosPlatformGateway {
            override suspend fun getLastKnownLocation(): SosLocation? = null // test missing GPS non-blocking
            override fun sendSms(phoneNumber: String, message: String): Result<Unit> {
                sentSmsNumbers.add(phoneNumber)
                return Result.success(Unit)
            }
            override fun placeEmergencyCall(phoneNumber: String, allowDirectCall: Boolean): Result<CallDispatchStatus> {
                calledNumbers.add(phoneNumber)
                return Result.success(CallDispatchStatus.DIRECT_CALL_INITIATED)
            }
        }
        val settingsRepo = object : EmergencySettingsRepository {
            override val preferences = MutableStateFlow(EmergencyPreferences(autoEmergencyConsentGranted = true, primaryContactUuid = "u2", countdownSeconds = 5))
            override fun setAutoEmergencyConsent(granted: Boolean) {}
            override fun setPrimaryContactUuid(uuid: String?) {}
            override fun setCountdownSeconds(seconds: Int) {}
        }

        val vm = SosViewModel(famRepo, NoOpTts(), gateway, settingsRepo)

        // 1. Cancelled within 5s window -> zero SMS and zero calls
        vm.triggerAutomatedPrioritySos()
        advanceTimeBy(2_500L)
        vm.cancelEmergency()
        advanceUntilIdle()
        assertTrue(sentSmsNumbers.isEmpty())
        assertTrue(calledNumbers.isEmpty())

        // 2. Allowed through 5s window -> SMS ALL ordered contacts (#1 u2 Brother first, then u1 Mom) + call #1 (Brother)
        vm.triggerAutomatedPrioritySos()
        advanceTimeBy(6_000L)
        advanceUntilIdle()
        assertEquals(listOf("+912222222222", "+911111111111"), sentSmsNumbers)
        assertEquals(listOf("+912222222222"), calledNumbers)
        assertEquals(SosDeliveryState.DELIVERY_UNCONFIRMED, vm.deliveryState.value)
    }

    @Test
    fun continuousSession_handlesFiveQuestionsWithoutStoppingAndTimesOutCleanlyOnSilence() = runTest {
        val scriptedSpeech = ArrayDeque<Result<HybridSpeechResult>>(
            listOf(
                Result.success(HybridSpeechResult("Help", "en-IN", SpeechEngineType.ANDROID_ON_DEVICE, "Native", false)),
                Result.success(HybridSpeechResult("Check camera", "en-IN", SpeechEngineType.ANDROID_ON_DEVICE, "Native", false)),
                Result.success(HybridSpeechResult("What is the time", "en-IN", SpeechEngineType.ANDROID_ON_DEVICE, "Native", false)),
                Result.success(HybridSpeechResult("Check glasses", "en-IN", SpeechEngineType.ANDROID_ON_DEVICE, "Native", false)),
                Result.success(HybridSpeechResult("Stop assistant", "en-IN", SpeechEngineType.ANDROID_ON_DEVICE, "Native", false))
            )
        )
        val fakeSpeechMgr = object : SpeechRecognitionManager {
            override val engineSelection = MutableStateFlow(SpeechEngineSelection.AUTO_ROUTED)
            override val activeMicOwner = MutableStateFlow(com.example.blindassistcompanion.domain.speech.ActiveMicOwner.NONE)
            override val lastRouteDecision = MutableStateFlow(SpeechRouteDecision("en-IN", WhisperSpeechLanguage.EN, SpeechEngineType.ANDROID_ON_DEVICE, true, "ok"))
            override val isWhisperOperational = MutableStateFlow(false)
            override val isInternetConnected = MutableStateFlow(false)
            override fun setEngineSelection(selection: SpeechEngineSelection) {}
            override fun refreshConnectivity() = false
            override fun isSpeechProviderReady(locale: SupportedTtsLocale, autoDetectLanguage: Boolean) = true
            override fun evaluateRoute(localeTag: String, isNativeVerifiedOffline: Boolean) = lastRouteDecision.value
            override suspend fun recognizeSingleUtterance(locale: SupportedTtsLocale, outputWavFile: File, onCaptureStarted: () -> Unit, onProcessingStarted: () -> Unit, autoDetectLanguage: Boolean): Result<HybridSpeechResult> {
                onCaptureStarted()
                return if (scriptedSpeech.isNotEmpty()) {
                    scriptedSpeech.removeFirst()
                } else {
                    Result.failure(NoSpeechTimeoutException("silent"))
                }
            }
            override fun stopActiveRecognition() {}
            override fun acquireMicForNativeStt() = Result.success(Unit)
            override fun releaseNativeStt() {}
            override fun acquireMicForPcmRecorder() = Result.success(Unit)
            override fun releasePcmRecorder() {}
            override fun notifyTtsSpeaking(speaking: Boolean) {}
            override fun canStartTts() = true
        }
        val fakeAudio = RecordingAudioArbitrator()
        val fakePrefs = object : TtsPreferencesRepository {
            override val preferences = MutableStateFlow(TtsPreferences(autoDetectLanguage = true, sessionInactivityTimeoutSec = 30))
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
            override suspend fun captureLatestFrame() = Result.failure<CameraFrame>(IllegalStateException("Disconnected"))
        }
        val fakeAi = object : GenerativeAiRepository {
            override val isConfigured = false
            override suspend fun generateSceneDescription(imageBytes: ByteArray) = Result.failure<String>(IllegalStateException())
            override suspend fun askAssistant(imageBytes: ByteArray, textPrompt: String) = Result.failure<String>(IllegalStateException())
            override suspend fun askAssistantWithAudio(imageBytes: ByteArray, audioBytes: ByteArray, textPrompt: String) = Result.failure<String>(IllegalStateException())
        }
        val fakeWhisperMgr = object : WhisperModelManager {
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

        val stateMachine = AssistantSessionStateMachine(
            cacheDirProvider = { File(System.getProperty("java.io.tmpdir") ?: ".") },
            speechRecognitionManager = fakeSpeechMgr,
            audioArbitrator = fakeAudio,
            ttsPreferencesRepository = fakePrefs,
            cameraRepository = fakeCam,
            generativeAiRepository = fakeAi,
            whisperModelManager = fakeWhisperMgr,
            bluetoothControlHandler = null,
            defaultConversationMode = true
        )

        stateMachine.startOrToggleSession()
        advanceUntilIdle()

        // Greeting + 4 non-exit answers + "Stopped listening." = 6 spoken outputs across all 5 consecutive commands
        assertTrue(fakeAudio.spokenHistory.size >= 6)
        assertEquals(AssistantSessionState.STOPPED, stateMachine.state.value)
        // Repeatable buffer does NOT get overwritten by "Stopped listening."
        assertFalse(fakeAudio.lastRepeatable.orEmpty().contains("Stopped listening"))
    }

    @Test
    fun continuousSession_endsOnInactivityWithoutRepeatingSpeechNotUnderstood() = runTest {
        var silentCalls = 0
        val fakeSpeechMgr = object : SpeechRecognitionManager {
            override val engineSelection = MutableStateFlow(SpeechEngineSelection.AUTO_ROUTED)
            override val activeMicOwner = MutableStateFlow(com.example.blindassistcompanion.domain.speech.ActiveMicOwner.NONE)
            override val lastRouteDecision = MutableStateFlow(SpeechRouteDecision("en-IN", WhisperSpeechLanguage.EN, SpeechEngineType.ANDROID_ON_DEVICE, true, "ok"))
            override val isWhisperOperational = MutableStateFlow(false)
            override val isInternetConnected = MutableStateFlow(false)
            override fun setEngineSelection(selection: SpeechEngineSelection) {}
            override fun refreshConnectivity() = false
            override fun isSpeechProviderReady(locale: SupportedTtsLocale, autoDetectLanguage: Boolean) = true
            override fun evaluateRoute(localeTag: String, isNativeVerifiedOffline: Boolean) = lastRouteDecision.value
            override suspend fun recognizeSingleUtterance(locale: SupportedTtsLocale, outputWavFile: File, onCaptureStarted: () -> Unit, onProcessingStarted: () -> Unit, autoDetectLanguage: Boolean): Result<HybridSpeechResult> {
                onCaptureStarted()
                silentCalls++
                kotlinx.coroutines.delay(6_000L)
                return Result.failure(NoSpeechTimeoutException("silent"))
            }
            override fun stopActiveRecognition() {}
            override fun acquireMicForNativeStt() = Result.success(Unit)
            override fun releaseNativeStt() {}
            override fun acquireMicForPcmRecorder() = Result.success(Unit)
            override fun releasePcmRecorder() {}
            override fun notifyTtsSpeaking(speaking: Boolean) {}
            override fun canStartTts() = true
        }
        val fakeAudio = RecordingAudioArbitrator()
        val fakePrefs = object : TtsPreferencesRepository {
            override val preferences = MutableStateFlow(TtsPreferences(autoDetectLanguage = true, sessionInactivityTimeoutSec = 30))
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
            override suspend fun captureLatestFrame() = Result.failure<CameraFrame>(IllegalStateException())
        }
        val fakeAi = object : GenerativeAiRepository {
            override val isConfigured = false
            override suspend fun generateSceneDescription(imageBytes: ByteArray) = Result.failure<String>(IllegalStateException())
            override suspend fun askAssistant(imageBytes: ByteArray, textPrompt: String) = Result.failure<String>(IllegalStateException())
            override suspend fun askAssistantWithAudio(imageBytes: ByteArray, audioBytes: ByteArray, textPrompt: String) = Result.failure<String>(IllegalStateException())
        }
        val fakeWhisperMgr = object : WhisperModelManager {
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

        val stateMachine = AssistantSessionStateMachine(
            cacheDirProvider = { File(System.getProperty("java.io.tmpdir") ?: ".") },
            speechRecognitionManager = fakeSpeechMgr,
            audioArbitrator = fakeAudio,
            ttsPreferencesRepository = fakePrefs,
            cameraRepository = fakeCam,
            generativeAiRepository = fakeAi,
            whisperModelManager = fakeWhisperMgr,
            bluetoothControlHandler = null,
            defaultConversationMode = true
        )

        stateMachine.startOrToggleSession()
        advanceTimeBy(35_000L)
        advanceUntilIdle()

        // Must NOT interrupt silent waits with "Speech not understood"
        assertFalse(fakeAudio.spokenHistory.any { it.contains("Speech not understood") })
        assertTrue(fakeAudio.spokenHistory.any { it.contains("inactivity") })
        assertEquals(AssistantSessionState.STOPPED, stateMachine.state.value)
        assertTrue(silentCalls >= 5)
    }

    @Test
    fun unifiedLanguageManager_neverForcesStaleHindiInAutoModeAndIgnoresStrayDevanagariDanda() {
        val prefs = MutableStateFlow(
            TtsPreferences(
                preferredLocale = SupportedTtsLocale.HI_IN, // stale fallback from earlier setup
                autoDetectLanguage = true
            )
        )
        val prefsRepo = object : TtsPreferencesRepository {
            override val preferences = prefs
            override fun setPreferredLocale(locale: SupportedTtsLocale) {}
            override fun setSpeechRate(rate: Float) {}
            override fun setPitch(pitch: Float) {}
        }
        val langMgr = UnifiedLanguageManager(prefsRepo)
        // Auto mode session must start cleanly in EN_IN, NOT forced HI_IN
        assertEquals(SupportedTtsLocale.EN_IN, langMgr.beginSessionLocale())

        langMgr.updateFromUtterance(SupportedTtsLocale.MR_IN)
        assertEquals(SupportedTtsLocale.MR_IN, langMgr.resolveInteractionLocale())

        langMgr.updateFromUtterance(SupportedTtsLocale.EN_IN)
        assertEquals(SupportedTtsLocale.EN_IN, langMgr.resolveInteractionLocale())

        // English OCR page with stray Devanagari danda/artifact must remain EN_IN
        val docLocale = UnifiedLanguageManager.resolveDocumentLocale(
            paragraphs = listOf(OcrParagraph("NeuroEdge FREE |॥ 2026 Report", false)),
            fullText = "NeuroEdge FREE |॥ 2026 Report",
            conversationLocale = SupportedTtsLocale.HI_IN
        )
        assertEquals(SupportedTtsLocale.EN_IN, docLocale)

        // Genuine Marathi printed document with MR_IN conversation stays MR_IN
        val mrDoc = UnifiedLanguageManager.resolveDocumentLocale(
            paragraphs = listOf(OcrParagraph("पुणे महानगरपालिका सूचना फलक", false)),
            fullText = "पुणे महानगरपालिका सूचना फलक",
            conversationLocale = SupportedTtsLocale.MR_IN
        )
        assertEquals(SupportedTtsLocale.MR_IN, mrDoc)
    }

    @Test
    fun ocrReadingOrderFormatter_dropsStrayDandaNoiseAndPreservesCleanEnglish() {
        val blocks = listOf(
            RawOcrBlock("FREE", 10, 10, 110, 40, fromDevanagariRecognizer = false),
            RawOcrBlock("।", 12, 10, 28, 40, fromDevanagariRecognizer = true),
            RawOcrBlock("॥", 5, 60, 18, 90, fromDevanagariRecognizer = true),
            RawOcrBlock("Open 24 Hours", 10, 100, 240, 130, fromDevanagariRecognizer = false)
        )
        val merged = OcrReadingOrderFormatter.mergeAndOrderBlocks(blocks)
        assertTrue(merged.contains("FREE"))
        assertTrue(merged.contains("Open 24 Hours"))
        assertFalse(merged.contains("।"))
        assertFalse(merged.contains("॥"))
    }

    @Test
    fun cameraRepository_fallsBackToPhoneCameraWhenEsp32IsDisconnected() = runTest {
        val phoneConnected = MutableStateFlow<CameraConnectionState>(CameraConnectionState.Disconnected)
        val phoneFrameFlow = MutableStateFlow<CameraFrame?>(null)
        val fakePhoneSource = object : CameraSource {
            override val sourceType = CameraSourceType.PHONE_CAMERAX
            override val connectionState = phoneConnected
            override val latestFrame = phoneFrameFlow
            override val measuredFps = MutableStateFlow<Float?>(30f)
            override val measuredLatencyMs = MutableStateFlow<Long?>(25L)
            override suspend fun connect(): Result<Unit> {
                phoneConnected.value = CameraConnectionState.Connected
                return Result.success(Unit)
            }
            override suspend fun disconnect(): Result<Unit> {
                phoneConnected.value = CameraConnectionState.Disconnected
                return Result.success(Unit)
            }
            override suspend fun captureFrame(): Result<CameraFrame> {
                val frame = CameraFrame(
                    imageBytes = byteArrayOf(1, 2, 3),
                    width = 640,
                    height = 480,
                    capturedAtEpochMs = 100L,
                    receivedAtEpochMs = 100L,
                    sourceType = CameraSourceType.PHONE_CAMERAX,
                    isTestSample = false
                )
                phoneFrameFlow.value = frame
                return Result.success(frame)
            }
        }
        val repo = CameraRepositoryImpl(
            esp32Source = Esp32CameraSourcePlaceholder(),
            sampleSource = SampleImageCameraSource({ SampleFramePayload(byteArrayOf(9), 10, 10) }),
            scope = backgroundScope,
            phoneCameraSource = fakePhoneSource,
            initialSourceType = CameraSourceType.ESP32_WIFI
        )

        val latestRes = repo.captureLatestFrame()
        assertTrue(latestRes.isSuccess)
        assertEquals(CameraSourceType.PHONE_CAMERAX, repo.activeSourceType.value)
        assertEquals(CameraConnectionState.Connected, repo.connectionState.value)

        val stillRes = repo.captureHighResStill()
        assertTrue(stillRes.isSuccess)
    }

    private class NoOpTts : TtsRepository {
        override fun speak(text: String) {}
        override fun stop() {}
        override fun shutdown() {}
    }

    private class RecordingAudioArbitrator : AudioArbitrator {
        val spokenHistory = mutableListOf<String>()
        var lastRepeatable: String? = null
        override val activePriority = MutableStateFlow<AudioPriority?>(null)
        override val isSpeaking = MutableStateFlow(false)
        override val lastSpokenMessage = MutableStateFlow<String?>(null)
        override val isBluetoothAudioConnected = MutableStateFlow(false)
        override val bluetoothDeviceName = MutableStateFlow<String?>(null)
        override val speakerFallbackEnabled = MutableStateFlow(true)
        override fun setSpeakerFallbackEnabled(enabled: Boolean) {}
        override fun updateBluetoothAudioState(connected: Boolean, deviceName: String?) {}
        override fun setRepeatableResponse(text: String?, locale: SupportedTtsLocale) {
            lastRepeatable = text
            lastSpokenMessage.value = text
        }
        override fun announce(priority: AudioPriority, text: String, locale: SupportedTtsLocale, hapticCue: HapticCue): Boolean {
            spokenHistory.add(text)
            return true
        }
        override suspend fun announceAndAwait(priority: AudioPriority, text: String, locale: SupportedTtsLocale, hapticCue: HapticCue): Boolean {
            spokenHistory.add(text)
            return true
        }
        override fun repeatLastResponse(locale: SupportedTtsLocale) = true
        override fun interruptAndClear() {}
    }
}
