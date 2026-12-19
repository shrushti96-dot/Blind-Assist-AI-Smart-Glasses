package com.example.blindassistcompanion.accessibility

import com.example.blindassistcompanion.data.audio.CentralAudioArbitrator
import com.example.blindassistcompanion.data.camera.Esp32CameraSourcePlaceholder
import com.example.blindassistcompanion.data.camera.SampleFramePayload
import com.example.blindassistcompanion.data.camera.SampleImageCameraSource
import com.example.blindassistcompanion.data.repository.CameraRepositoryImpl
import com.example.blindassistcompanion.domain.assistant.AssistantSessionState
import com.example.blindassistcompanion.domain.assistant.AssistantSessionStateMachine
import com.example.blindassistcompanion.domain.audio.AudioPriority
import com.example.blindassistcompanion.domain.audio.FeedbackCuePlayer
import com.example.blindassistcompanion.domain.audio.HapticCue
import com.example.blindassistcompanion.domain.hardware.GlassesConnectionState
import com.example.blindassistcompanion.domain.hardware.UnintegratedWakeWordEngine
import com.example.blindassistcompanion.domain.hardware.WakeWordState
import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.model.CameraSourceType
import com.example.blindassistcompanion.domain.model.FamilyMember
import com.example.blindassistcompanion.domain.repository.FamilyRepository
import com.example.blindassistcompanion.domain.repository.GenerativeAiRepository
import com.example.blindassistcompanion.domain.repository.SosDeliveryState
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
import com.example.blindassistcompanion.presentation.dashboard.DashboardUiState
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class Stage2HAccessibilityTest {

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
    fun voiceCommandRouter_handlesMultilingualIntentsDeterministically() {
        assertEquals(VoiceCommandIntent.ActivateAssistant, VoiceCommandRouter.route("Activate assistant", SupportedTtsLocale.EN_IN))
        assertEquals(VoiceCommandIntent.StopListening, VoiceCommandRouter.route("Stop listening", SupportedTtsLocale.EN_IN))
        assertEquals(VoiceCommandIntent.DescribeSurroundings, VoiceCommandRouter.route("Describe surroundings", SupportedTtsLocale.EN_IN))
        assertEquals(VoiceCommandIntent.ReadText, VoiceCommandRouter.route("Read text", SupportedTtsLocale.EN_IN))
        assertEquals(VoiceCommandIntent.CheckDeviceStatus, VoiceCommandRouter.route("Device status", SupportedTtsLocale.EN_IN))
        assertEquals(VoiceCommandIntent.BatteryStatus, VoiceCommandRouter.route("Battery status", SupportedTtsLocale.EN_IN))
        assertEquals(VoiceCommandIntent.RepeatLastResponse, VoiceCommandRouter.route("Repeat", SupportedTtsLocale.EN_IN))
        assertEquals(VoiceCommandIntent.StopSpeaking, VoiceCommandRouter.route("Stop speaking", SupportedTtsLocale.EN_IN))
        assertEquals(VoiceCommandIntent.Help, VoiceCommandRouter.route("Help", SupportedTtsLocale.EN_IN))
        assertEquals(
            VoiceCommandIntent.ChangePreferredLanguage(SupportedTtsLocale.HI_IN),
            VoiceCommandRouter.route("Switch to Hindi", SupportedTtsLocale.EN_IN)
        )
        assertEquals(
            VoiceCommandIntent.DescribeSurroundings,
            VoiceCommandRouter.route("मेरे सामने क्या है?", SupportedTtsLocale.HI_IN, fromOfflineWhisper = true)
        )
        assertEquals(
            VoiceCommandIntent.DescribeSurroundings,
            VoiceCommandRouter.route("माझ्यासमोर काय आहे?", SupportedTtsLocale.MR_IN, fromOfflineWhisper = true)
        )
    }

    @Test
    fun voiceCommandRouter_blocksAmbiguousNegatedAndHallucinatedEmergency() {
        val validEmergency = VoiceCommandRouter.route("Emergency help", SupportedTtsLocale.EN_IN)
        assertTrue(validEmergency is VoiceCommandIntent.EmergencyHelp)
        assertTrue((validEmergency as VoiceCommandIntent.EmergencyHelp).requiresConfirmation)

        val negatedEmergency = VoiceCommandRouter.route("Do not call emergency", SupportedTtsLocale.EN_IN)
        assertEquals(VoiceCommandIntent.CancelEmergency, negatedEmergency)

        val hallucinatedHindi = VoiceCommandRouter.route(
            transcript = "Emergency help my dear",
            selectedLocale = SupportedTtsLocale.HI_IN,
            fromOfflineWhisper = true
        )
        assertTrue(hallucinatedHindi is VoiceCommandIntent.UncertainOrBlocked)

        val hallucinatedMarathi = VoiceCommandRouter.route(
            transcript = "Mahaj has some order, sos",
            selectedLocale = SupportedTtsLocale.MR_IN,
            fromOfflineWhisper = true
        )
        assertTrue(hallucinatedMarathi is VoiceCommandIntent.UncertainOrBlocked)
    }

    @Test
    fun centralAudioArbitrator_enforcesPriorityAndBluetoothFallbackPrivacy() = runTest {
        val tts = FakeTtsRepo()
        val cues = mutableListOf<HapticCue>()
        var btArbitrator: CentralAudioArbitrator? = null
        btArbitrator = CentralAudioArbitrator(
            ttsRepository = tts,
            speechRecognitionManager = null,
            cuePlayer = FeedbackCuePlayer { cues.add(it) },
            isTalkBackTouchExplorationActive = { false },
            initialLocaleProvider = { SupportedTtsLocale.EN_IN }
        )

        btArbitrator.updateBluetoothAudioState(connected = true, deviceName = "ZOSMIC")

        // Speak assistant response, then confirm lower priority general feedback is dropped,
        // while EMERGENCY interrupts immediately.
        assertTrue(btArbitrator.announce(AudioPriority.ASSISTANT_RESPONSE, "Door ahead.", SupportedTtsLocale.EN_IN))
        assertFalse(btArbitrator.announce(AudioPriority.GENERAL_FEEDBACK, "Hint", SupportedTtsLocale.EN_IN))
        assertTrue(
            btArbitrator.announce(
                AudioPriority.EMERGENCY,
                "Emergency SOS active",
                SupportedTtsLocale.EN_IN,
                HapticCue.URGENT_WARNING
            )
        )
        assertTrue(tts.stopCount >= 1)
        assertTrue(cues.contains(HapticCue.URGENT_WARNING))

        // Finish emergency utterance before lower-priority repeat/device fallback tests
        advanceUntilIdle()

        // Repeat last assistant/device response works
        assertTrue(btArbitrator.repeatLastResponse(SupportedTtsLocale.EN_IN))
        advanceUntilIdle()
        assertEquals("Door ahead.", tts.spoken.last())

        // Disconnect BT with speaker fallback enabled -> announces AUDIO_DISCONNECTED
        btArbitrator.updateBluetoothAudioState(connected = false)
        advanceUntilIdle()
        assertTrue(tts.spoken.any { it.contains("phone speaker", ignoreCase = true) })

        // Disconnect BT with privacy speaker fallback OFF -> mutes general feedback, permits EMERGENCY
        btArbitrator.setSpeakerFallbackEnabled(false)
        assertFalse(btArbitrator.announce(AudioPriority.GENERAL_FEEDBACK, "Quiet hint", SupportedTtsLocale.EN_IN))
        assertTrue(btArbitrator.announce(AudioPriority.EMERGENCY, "Urgent emergency", SupportedTtsLocale.EN_IN))
        advanceUntilIdle()
    }

    @Test
    fun assistantSessionStateMachine_transitionsStopAndAnnouncesUnintegratedFeatures() = runTest {
        val tempCache = kotlin.io.path.createTempDirectory("sm_test").toFile()
        try {
            val tts = FakeTtsRepo()
            val arbitrator = CentralAudioArbitrator(
                ttsRepository = tts,
                speechRecognitionManager = null,
                cuePlayer = FeedbackCuePlayer {},
                isTalkBackTouchExplorationActive = { false },
                initialLocaleProvider = { SupportedTtsLocale.EN_IN }
            )
            arbitrator.updateBluetoothAudioState(true, "Glasses")

            val speechMgr = FakeSpeechManager(
                Result.success(
                    HybridSpeechResult(
                        transcript = "Device status",
                        localeTag = "en-IN",
                        engineType = SpeechEngineType.ANDROID_ON_DEVICE,
                        providerLabel = "Native",
                        isOnline = false
                    )
                )
            )
            val cameraRepo = CameraRepositoryImpl(
                Esp32CameraSourcePlaceholder(),
                SampleImageCameraSource({ SampleFramePayload(byteArrayOf(1), 10, 10) }),
                backgroundScope
            )
            val sm = AssistantSessionStateMachine(
                cacheDirProvider = { tempCache },
                speechRecognitionManager = speechMgr,
                audioArbitrator = arbitrator,
                ttsPreferencesRepository = FakePrefsRepo(),
                cameraRepository = cameraRepo,
                generativeAiRepository = FakeAiRepo(),
                whisperModelManager = FakeModelMgr(),
                bluetoothControlHandler = null
            )

            assertEquals(AssistantSessionState.READY, sm.state.value)
            sm.announceObstacleAlertsAvailability()
            advanceUntilIdle()
            assertTrue(tts.spoken.last().contains("not operational yet", ignoreCase = true))

            sm.announceReadTextAvailability()
            advanceUntilIdle()
            assertTrue(tts.spoken.last().contains("not integrated yet", ignoreCase = true))

            var deviceStatusNavigated = false
            sm.startOrToggleSession { deviceStatusNavigated = true }
            advanceUntilIdle()
            assertTrue(deviceStatusNavigated)
            assertEquals("Device status", sm.lastTranscript.value)
            assertTrue(sm.lastResponseText.value?.contains("Camera disconnected") == true)
            assertEquals(AssistantSessionState.READY, sm.state.value)

            sm.stopSession()
            assertEquals(AssistantSessionState.STOPPED, sm.state.value)
        } finally {
            tempCache.deleteRecursively()
        }
    }

    @Test
    fun wakeWordEngine_honestlyReportsUnintegratedWithoutFakeActivation() {
        val wakeWord = UnintegratedWakeWordEngine()
        assertFalse(wakeWord.isSupported)
        assertEquals(WakeWordState.UNAVAILABLE_NOT_INTEGRATED, wakeWord.state.value)
        assertTrue(wakeWord.startForegroundWakeWord().isFailure)
    }

    @Test
    fun dashboardUiState_honestlyReportsMissingCameraAndGlasses() {
        val state = DashboardUiState.from(
            connectionState = CameraConnectionState.Disconnected,
            sourceType = CameraSourceType.ESP32_WIFI,
            isSampleMode = false,
            fps = null,
            latencyMs = null,
            isCloudAiConfigured = false,
            glassesState = GlassesConnectionState.DISCONNECTED,
            isOfflineModelVerified = true,
            pendingEmergencyConfirmation = true
        )
        assertEquals("Disconnected", state.cameraStatusLabel)
        assertEquals("Disconnected", state.glassesStatusLabel)
        assertFalse(state.isGlassesConnected)
        assertTrue(state.pendingEmergencyConfirmation)
    }

    @Test
    fun sosViewModel_differentiatesCallDeliveryUnconfirmedAirplaneCellularAndCancel() = runTest {
        val contacts = listOf(
            FamilyMember("1", "Mom", "Mother", "+911234567890", true, FloatArray(0), 0L, 0L, 0, 0f, 0f, 0f)
        )
        val tts = FakeTtsRepo()

        // 1. Airplane mode blocks SMS cleanly
        val airplaneGateway = FakeSosGateway(airplane = true, cellular = false, dialOk = false)
        val airplaneVm = SosViewModel(FakeFamilyRepo(contacts), tts, airplaneGateway)
        airplaneVm.triggerSos()
        advanceUntilIdle()
        assertEquals(SosDeliveryState.FAILED, airplaneVm.deliveryState.value)
        assertTrue(airplaneVm.statusMessage.value.contains("Airplane Mode", ignoreCase = true))
        assertEquals(0, airplaneGateway.smsCount)

        // 2. Call dialer opened -> CALL_INITIATED
        val callGateway = FakeSosGateway(airplane = false, cellular = true, dialOk = true)
        val callVm = SosViewModel(FakeFamilyRepo(contacts), tts, callGateway)
        callVm.callPrimaryContact()
        advanceUntilIdle()
        assertEquals(SosDeliveryState.CALL_INITIATED, callVm.deliveryState.value)

        // 3. SMS sent -> DELIVERY_UNCONFIRMED, then Cancel -> IDLE
        callVm.triggerSos()
        advanceUntilIdle()
        assertEquals(SosDeliveryState.DELIVERY_UNCONFIRMED, callVm.deliveryState.value)
        callVm.cancelEmergency()
        assertFalse(callVm.isSosTriggered.value)
        assertEquals(SosDeliveryState.IDLE, callVm.deliveryState.value)
        assertTrue(tts.spoken.any { it.contains("cancelled", ignoreCase = true) })
    }

    @Test
    fun voiceCommandRouter_handlesSection6CommandsAndSessionActivationPhrases() {
        assertEquals(VoiceCommandIntent.Help, VoiceCommandRouter.route("Help", SupportedTtsLocale.EN_IN))
        assertEquals(VoiceCommandIntent.Help, VoiceCommandRouter.route("What can you do?", SupportedTtsLocale.EN_IN))
        assertEquals(VoiceCommandIntent.CheckDeviceStatus, VoiceCommandRouter.route("Device status", SupportedTtsLocale.EN_IN))
        assertEquals(VoiceCommandIntent.CheckGlasses, VoiceCommandRouter.route("Check glasses", SupportedTtsLocale.EN_IN))
        assertEquals(VoiceCommandIntent.CheckCamera, VoiceCommandRouter.route("Check camera", SupportedTtsLocale.EN_IN))
        assertEquals(VoiceCommandIntent.RepeatLastResponse, VoiceCommandRouter.route("Repeat that", SupportedTtsLocale.EN_IN))
        assertEquals(VoiceCommandIntent.StopSpeaking, VoiceCommandRouter.route("Stop speaking", SupportedTtsLocale.EN_IN))
        assertEquals(VoiceCommandIntent.StopListening, VoiceCommandRouter.route("Stop assistant", SupportedTtsLocale.EN_IN))
        assertEquals(
            VoiceCommandIntent.ChangePreferredLanguage(SupportedTtsLocale.EN_IN),
            VoiceCommandRouter.route("Speak English", SupportedTtsLocale.EN_IN)
        )
        assertEquals(
            VoiceCommandIntent.ChangePreferredLanguage(SupportedTtsLocale.HI_IN),
            VoiceCommandRouter.route("Speak Hindi", SupportedTtsLocale.EN_IN)
        )
        assertEquals(
            VoiceCommandIntent.ChangePreferredLanguage(SupportedTtsLocale.MR_IN),
            VoiceCommandRouter.route("Speak Marathi", SupportedTtsLocale.EN_IN)
        )
        assertTrue(VoiceCommandRouter.route("Emergency help", SupportedTtsLocale.EN_IN) is VoiceCommandIntent.EmergencyHelp)
        assertEquals(VoiceCommandIntent.CancelEmergency, VoiceCommandRouter.route("Cancel emergency", SupportedTtsLocale.EN_IN))

        assertEquals(VoiceCommandIntent.ActivateAssistant, VoiceCommandRouter.route("Hey Neuro", SupportedTtsLocale.EN_IN))
        assertEquals(VoiceCommandIntent.ActivateAssistant, VoiceCommandRouter.route("Activate assistant", SupportedTtsLocale.EN_IN))
        assertEquals(
            VoiceCommandIntent.ActivateAssistant,
            VoiceCommandRouter.route("असिस्टेंट चालू करो", SupportedTtsLocale.HI_IN, fromOfflineWhisper = true)
        )
        assertEquals(
            VoiceCommandIntent.ActivateAssistant,
            VoiceCommandRouter.route("असिस्टंट सुरू कर", SupportedTtsLocale.MR_IN, fromOfflineWhisper = true)
        )
    }

    @Test
    fun assistantSessionStateMachine_doesNotReportReadyWhenProviderUnavailableAndEntersListeningOnlyOnCaptureStart() = runTest {
        val tempCache = kotlin.io.path.createTempDirectory("sm_2h1_test").toFile()
        try {
            val tts = FakeTtsRepo()
            val arbitrator = CentralAudioArbitrator(
                ttsRepository = tts,
                speechRecognitionManager = null,
                cuePlayer = FeedbackCuePlayer {},
                isTalkBackTouchExplorationActive = { false },
                initialLocaleProvider = { SupportedTtsLocale.EN_IN }
            )
            arbitrator.updateBluetoothAudioState(true, "Glasses")

            val cameraRepo = CameraRepositoryImpl(
                Esp32CameraSourcePlaceholder(),
                SampleImageCameraSource({ SampleFramePayload(byteArrayOf(1), 10, 10) }),
                backgroundScope
            )

            // 1. Provider unavailable -> never claims READY or enters LISTENING
            val unavailableMgr = FakeSpeechManager(
                result = Result.failure(IllegalStateException("Unavailable")),
                providerReady = false
            )
            val unavailableSm = AssistantSessionStateMachine(
                cacheDirProvider = { tempCache },
                speechRecognitionManager = unavailableMgr,
                audioArbitrator = arbitrator,
                ttsPreferencesRepository = FakePrefsRepo(),
                cameraRepository = cameraRepo,
                generativeAiRepository = FakeAiRepo(),
                whisperModelManager = FakeModelMgr(),
                bluetoothControlHandler = null
            )
            assertEquals(AssistantSessionState.IDLE, unavailableSm.state.value)
            unavailableSm.startOrToggleSession()
            advanceUntilIdle()
            assertEquals(AssistantSessionState.ERROR, unavailableSm.state.value)

            // 2. Disconnected camera on "What is in front of me?" -> honest camera disconnected reply, zero cloud calls
            var captureTriggeredState: AssistantSessionState? = null
            val readyMgr = FakeSpeechManager(
                result = Result.success(
                    HybridSpeechResult(
                        transcript = "What is in front of me?",
                        localeTag = "en-IN",
                        engineType = SpeechEngineType.ANDROID_ON_DEVICE,
                        providerLabel = "Native",
                        isOnline = false
                    )
                ),
                providerReady = true
            )
            val readySm = AssistantSessionStateMachine(
                cacheDirProvider = { tempCache },
                speechRecognitionManager = readyMgr,
                audioArbitrator = arbitrator,
                ttsPreferencesRepository = FakePrefsRepo(),
                cameraRepository = cameraRepo,
                generativeAiRepository = FakeAiRepo(),
                whisperModelManager = FakeModelMgr(),
                bluetoothControlHandler = null
            )
            readyMgr.onCaptureHook = { captureTriggeredState = readySm.state.value }
            assertEquals(AssistantSessionState.READY, readySm.state.value)
            readySm.startOrToggleSession()
            // Before coroutine advances or capture starts, state must NOT falsely be LISTENING
            assertEquals(AssistantSessionState.PROCESSING, readySm.state.value)
            advanceUntilIdle()
            assertEquals(AssistantSessionState.LISTENING, captureTriggeredState)
            assertTrue(readySm.lastResponseText.value?.contains("Camera disconnected", ignoreCase = true) == true)
            assertEquals(AssistantSessionState.READY, readySm.state.value)
        } finally {
            tempCache.deleteRecursively()
        }
    }

    private class FakeTtsRepo : TtsRepository {
        val spoken = mutableListOf<String>()
        var stopCount = 0
        override fun speak(text: String) { spoken.add(text) }
        override fun stop() { stopCount++ }
        override fun shutdown() {}
    }

    private class FakePrefsRepo : TtsPreferencesRepository {
        override val preferences = MutableStateFlow(TtsPreferences())
        override fun setPreferredLocale(locale: SupportedTtsLocale) {
            preferences.value = preferences.value.copy(preferredLocale = locale)
        }
        override fun setSpeechRate(rate: Float) {}
        override fun setPitch(pitch: Float) {}
    }

    private class FakeAiRepo : GenerativeAiRepository {
        override val isConfigured: Boolean = false
        override suspend fun generateSceneDescription(imageBytes: ByteArray) = Result.failure<String>(Exception())
        override suspend fun askAssistant(imageBytes: ByteArray, textPrompt: String) = Result.failure<String>(Exception())
        override suspend fun askAssistantWithAudio(imageBytes: ByteArray, audioBytes: ByteArray, textPrompt: String) = Result.failure<String>(Exception())
    }

    private class FakeModelMgr : WhisperModelManager {
        override val modelState = MutableStateFlow(WhisperModelState(installedVariants = setOf(WhisperModelVariant.TINY_Q5_1)))
        override fun selectVariant(variant: WhisperModelVariant) {}
        override fun refreshInstalledModels() {}
        override fun hasVerifiedModel(variant: WhisperModelVariant) = true
        override suspend fun downloadSelectedModel() = Result.failure<File>(IOException())
        override fun cancelDownload() {}
        override fun verifyModelFile(variant: WhisperModelVariant) = Result.failure<File>(IOException())
        override fun deleteModel(variant: WhisperModelVariant) = Result.success(Unit)
        override fun reportModelLoading(variant: WhisperModelVariant) {}
        override fun reportModelReady(variant: WhisperModelVariant, initLatencyMs: Long) {}
        override fun reportModelTranscribing(variant: WhisperModelVariant) {}
        override fun reportModelUnloaded() {}
        override fun reportModelError(message: String) {}
    }

    private class FakeSpeechManager(
        private val result: Result<HybridSpeechResult>,
        private val providerReady: Boolean = true
    ) : SpeechRecognitionManager {
        var onCaptureHook: (() -> Unit)? = null
        override val engineSelection = MutableStateFlow(SpeechEngineSelection.AUTO_ROUTED)
        override val activeMicOwner = MutableStateFlow(ActiveMicOwner.NONE)
        override val lastRouteDecision = MutableStateFlow(
            SpeechRouteDecision("en-IN", WhisperSpeechLanguage.EN, SpeechEngineType.ANDROID_ON_DEVICE, true, "ok")
        )
        override val isWhisperOperational = MutableStateFlow(true)
        override val isInternetConnected = MutableStateFlow(false)
        override fun setEngineSelection(selection: SpeechEngineSelection) {}
        override fun evaluateRoute(localeTag: String, isNativeVerifiedOffline: Boolean) = lastRouteDecision.value
        override fun refreshConnectivity() = false
        override fun isSpeechProviderReady(
            locale: SupportedTtsLocale,
            autoDetectLanguage: Boolean
        ) = providerReady
        override suspend fun recognizeSingleUtterance(
            locale: SupportedTtsLocale,
            outputWavFile: File,
            onCaptureStarted: () -> Unit,
            onProcessingStarted: () -> Unit,
            autoDetectLanguage: Boolean
        ): Result<HybridSpeechResult> {
            onCaptureStarted()
            onCaptureHook?.invoke()
            return result
        }
        override fun stopActiveRecognition() {}
        override fun acquireMicForNativeStt() = Result.success(Unit)
        override fun releaseNativeStt() {}
        override fun acquireMicForPcmRecorder() = Result.success(Unit)
        override fun releasePcmRecorder() {}
        override fun notifyTtsSpeaking(speaking: Boolean) {}
        override fun canStartTts() = true
    }

    private class FakeFamilyRepo(initial: List<FamilyMember>) : FamilyRepository {
        private val flow = MutableStateFlow(initial)
        override fun getAllFamilyMembers(): Flow<List<FamilyMember>> = flow
        override suspend fun getMemberById(uuid: String) = flow.value.find { it.uuid == uuid }
        override suspend fun saveFamilyMember(member: FamilyMember) {}
        override suspend fun deleteFamilyMember(uuid: String) {}
    }

    private class FakeSosGateway(
        private val airplane: Boolean,
        private val cellular: Boolean,
        private val dialOk: Boolean
    ) : SosPlatformGateway {
        var smsCount = 0
        override suspend fun getLastKnownLocation(): SosLocation? = null
        override fun sendSms(phoneNumber: String, message: String): Result<Unit> {
            smsCount++
            return Result.success(Unit)
        }
        override fun isAirplaneModeEnabled() = airplane
        override fun isCellularAvailable() = cellular
        override fun openPhoneDialer(phoneNumber: String): Result<Unit> =
            if (dialOk) Result.success(Unit) else Result.failure(IllegalStateException("Dial failed"))
    }
}
