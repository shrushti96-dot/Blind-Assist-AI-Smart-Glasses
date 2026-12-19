package com.example.blindassistcompanion.speech

import com.example.blindassistcompanion.data.audio.CentralAudioArbitrator
import com.example.blindassistcompanion.data.camera.Esp32CameraSourcePlaceholder
import com.example.blindassistcompanion.data.camera.SampleFramePayload
import com.example.blindassistcompanion.data.camera.SampleImageCameraSource
import com.example.blindassistcompanion.data.repository.CameraRepositoryImpl
import com.example.blindassistcompanion.domain.assistant.AssistantSessionState
import com.example.blindassistcompanion.domain.assistant.AssistantSessionStateMachine
import com.example.blindassistcompanion.domain.audio.FeedbackCuePlayer
import com.example.blindassistcompanion.domain.navigation.NavigationCoordinator
import com.example.blindassistcompanion.domain.navigation.NavigationLaunchOutcome
import com.example.blindassistcompanion.domain.repository.GenerativeAiRepository
import com.example.blindassistcompanion.domain.repository.TtsPreferencesRepository
import com.example.blindassistcompanion.domain.repository.TtsRepository
import com.example.blindassistcompanion.domain.repository.WhisperModelManager
import com.example.blindassistcompanion.domain.speech.ActiveMicOwner
import com.example.blindassistcompanion.domain.speech.HybridSpeechResult
import com.example.blindassistcompanion.domain.speech.LanguageDetectionResolver
import com.example.blindassistcompanion.domain.speech.SpeechEngineSelection
import com.example.blindassistcompanion.domain.speech.SpeechEngineType
import com.example.blindassistcompanion.domain.speech.SpeechRecognitionManager
import com.example.blindassistcompanion.domain.speech.SpeechRouteDecision
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.TtsPreferences
import com.example.blindassistcompanion.domain.speech.VoiceActionId
import com.example.blindassistcompanion.domain.speech.VoiceActionRegistry
import com.example.blindassistcompanion.domain.speech.VoiceCommandIntent
import com.example.blindassistcompanion.domain.speech.VoiceCommandRouter
import com.example.blindassistcompanion.domain.speech.WhisperModelState
import com.example.blindassistcompanion.domain.speech.WhisperModelVariant
import com.example.blindassistcompanion.domain.speech.WhisperSpeechLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class Stage2IVoiceFirstTest {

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
    fun actionRegistry_coversAllRequiredVoiceActionsDeterministically() {
        val requiredIds = listOf(
            VoiceActionId.ACTIVATE_ASSISTANT,
            VoiceActionId.STOP_ASSISTANT,
            VoiceActionId.HELP,
            VoiceActionId.DESCRIBE_SCENE,
            VoiceActionId.DETECT_OBJECTS,
            VoiceActionId.ENABLE_OBSTACLE_ALERTS,
            VoiceActionId.DISABLE_OBSTACLE_ALERTS,
            VoiceActionId.READ_TEXT,
            VoiceActionId.IDENTIFY_COLOR,
            VoiceActionId.RECOGNIZE_PERSON,
            VoiceActionId.NAVIGATE_HOME,
            VoiceActionId.NAVIGATE_TO_DESTINATION,
            VoiceActionId.CURRENT_LOCATION,
            VoiceActionId.DEVICE_STATUS,
            VoiceActionId.BATTERY_STATUS,
            VoiceActionId.EMERGENCY_HELP,
            VoiceActionId.CONFIRM_EMERGENCY,
            VoiceActionId.CANCEL_EMERGENCY,
            VoiceActionId.REPEAT_RESPONSE,
            VoiceActionId.STOP_AUDIO,
            VoiceActionId.OPEN_SETTINGS
        )
        requiredIds.forEach { actionId ->
            assertTrue("Missing action $actionId", VoiceActionRegistry.entries.containsKey(actionId))
        }

        assertEquals(VoiceActionId.NAVIGATE_HOME, VoiceCommandRouter.route("Take me home", SupportedTtsLocale.EN_IN).actionId)
        assertEquals(VoiceActionId.NAVIGATE_HOME, VoiceCommandRouter.route("घर जाना है", SupportedTtsLocale.HI_IN).actionId)
        assertEquals(VoiceActionId.NAVIGATE_HOME, VoiceCommandRouter.route("घरी जायचे आहे", SupportedTtsLocale.MR_IN).actionId)

        val navDest = VoiceCommandRouter.route("Navigate to Central Station", SupportedTtsLocale.EN_IN)
        assertTrue(navDest is VoiceCommandIntent.NavigateToDestination)
        assertEquals("central station", (navDest as VoiceCommandIntent.NavigateToDestination).destinationQuery)

        assertEquals(VoiceActionId.CURRENT_LOCATION, VoiceCommandRouter.route("Where am I?", SupportedTtsLocale.EN_IN).actionId)
        assertEquals(VoiceActionId.DETECT_OBJECTS, VoiceCommandRouter.route("What objects are nearby", SupportedTtsLocale.EN_IN).actionId)
        assertEquals(VoiceActionId.ENABLE_OBSTACLE_ALERTS, VoiceCommandRouter.route("Turn on obstacle alerts", SupportedTtsLocale.EN_IN).actionId)
        assertEquals(VoiceActionId.DISABLE_OBSTACLE_ALERTS, VoiceCommandRouter.route("Disable obstacle alerts", SupportedTtsLocale.EN_IN).actionId)
        assertEquals(VoiceActionId.IDENTIFY_COLOR, VoiceCommandRouter.route("What color is this", SupportedTtsLocale.EN_IN).actionId)
        assertEquals(VoiceActionId.RECOGNIZE_PERSON, VoiceCommandRouter.route("Who is in front of me?", SupportedTtsLocale.EN_IN).actionId)
        assertEquals(VoiceActionId.OPEN_SETTINGS, VoiceCommandRouter.route("Open settings", SupportedTtsLocale.EN_IN).actionId)
        assertEquals(VoiceActionId.CHECK_GLASSES, VoiceCommandRouter.route("मेरे चश्मे की स्थिति क्या है?", SupportedTtsLocale.HI_IN).actionId)
        assertEquals(VoiceActionId.CHECK_CAMERA, VoiceCommandRouter.route("माझ्या कॅमेऱ्याची स्थिती काय आहे?", SupportedTtsLocale.MR_IN).actionId)
        assertEquals(VoiceActionId.CHECK_GLASSES, VoiceCommandRouter.route("mere chashme ki sthiti kya hai", SupportedTtsLocale.HI_IN).actionId)

        // Confirm emergency must ONLY trigger when confirmation was explicitly requested
        val spuriousConfirm = VoiceCommandRouter.route("Confirm SOS", SupportedTtsLocale.EN_IN, pendingEmergencyConfirmation = false)
        assertTrue(spuriousConfirm is VoiceCommandIntent.EmergencyHelp)
        val validConfirm = VoiceCommandRouter.route("Confirm SOS", SupportedTtsLocale.EN_IN, pendingEmergencyConfirmation = true)
        assertEquals(VoiceActionId.CONFIRM_EMERGENCY, validConfirm.actionId)
    }

    @Test
    fun languageDetectionResolver_handlesPerUtteranceSwitchAndShortFallback() {
        val (enLoc, _) = LanguageDetectionResolver.resolveUtteranceLocale(
            transcript = "What can you do?",
            providerDetectedLanguage = "en",
            previousLocale = SupportedTtsLocale.MR_IN
        )
        assertEquals(SupportedTtsLocale.EN_IN, enLoc)

        val (hiLoc, _) = LanguageDetectionResolver.resolveUtteranceLocale(
            transcript = "मेरे चश्मे की स्थिति क्या है?",
            providerDetectedLanguage = "hi",
            previousLocale = SupportedTtsLocale.EN_IN
        )
        assertEquals(SupportedTtsLocale.HI_IN, hiLoc)

        // Even if tiny Whisper labels Marathi Devanagari as "hi", Marathi vocabulary cues resolve MR_IN cleanly
        val (mrLoc, _) = LanguageDetectionResolver.resolveUtteranceLocale(
            transcript = "माझ्या कॅमेऱ्याची स्थिती काय आहे?",
            providerDetectedLanguage = "hi",
            previousLocale = SupportedTtsLocale.HI_IN
        )
        assertEquals(SupportedTtsLocale.MR_IN, mrLoc)

        // Single short token without provider override stays in previous conversational locale
        val (keptLoc, _) = LanguageDetectionResolver.resolveUtteranceLocale(
            transcript = "ok",
            providerDetectedLanguage = null,
            previousLocale = SupportedTtsLocale.HI_IN
        )
        assertEquals(SupportedTtsLocale.HI_IN, keptLoc)
    }

    @Test
    fun continuousConversation_switchesEnHiMrEnWithoutManualLanguageButtons() = runTest {
        val tempCache = kotlin.io.path.createTempDirectory("stage2i_conv").toFile()
        try {
            val tts = RecordingLocaleTtsRepo()
            val arbitrator = CentralAudioArbitrator(
                ttsRepository = tts,
                speechRecognitionManager = null,
                cuePlayer = FeedbackCuePlayer {},
                isTalkBackTouchExplorationActive = { false },
                initialLocaleProvider = { SupportedTtsLocale.EN_IN }
            )
            arbitrator.updateBluetoothAudioState(true, "Glasses")

            val queue = ArrayDeque(
                listOf(
                    HybridSpeechResult(
                        transcript = "What can you do?",
                        localeTag = "en-IN",
                        engineType = SpeechEngineType.WHISPER_OFFLINE,
                        providerLabel = "Whisper Offline (auto -> en-IN)",
                        isOnline = false,
                        detectedLanguageCode = "en",
                        detectionConfidence = null,
                        recognitionLatencyMs = 420L
                    ),
                    HybridSpeechResult(
                        transcript = "मेरे चश्मे की स्थिति क्या है?",
                        localeTag = "hi-IN",
                        engineType = SpeechEngineType.WHISPER_OFFLINE,
                        providerLabel = "Whisper Offline (auto -> hi-IN)",
                        isOnline = false,
                        detectedLanguageCode = "hi",
                        detectionConfidence = null,
                        recognitionLatencyMs = 510L
                    ),
                    HybridSpeechResult(
                        transcript = "माझ्या कॅमेऱ्याची स्थिती काय आहे?",
                        localeTag = "mr-IN",
                        engineType = SpeechEngineType.WHISPER_OFFLINE,
                        providerLabel = "Whisper Offline (auto -> mr-IN)",
                        isOnline = false,
                        detectedLanguageCode = "mr",
                        detectionConfidence = null,
                        recognitionLatencyMs = 540L
                    ),
                    HybridSpeechResult(
                        transcript = "Stop assistant.",
                        localeTag = "en-IN",
                        engineType = SpeechEngineType.WHISPER_OFFLINE,
                        providerLabel = "Whisper Offline (auto -> en-IN)",
                        isOnline = false,
                        detectedLanguageCode = "en",
                        detectionConfidence = null,
                        recognitionLatencyMs = 310L
                    )
                )
            )
            val speechMgr = QueueSpeechManager(queue)
            val prefs = MutablePrefsRepo(TtsPreferences(preferredLocale = SupportedTtsLocale.EN_IN, autoDetectLanguage = true))
            val cameraRepo = CameraRepositoryImpl(
                Esp32CameraSourcePlaceholder(),
                SampleImageCameraSource({ SampleFramePayload(byteArrayOf(1), 10, 10) }),
                backgroundScope
            )
            val navCoordinator = FakeNavigationCoordinator(NavigationLaunchOutcome.HomeNotConfigured)

            val sm = AssistantSessionStateMachine(
                cacheDirProvider = { tempCache },
                speechRecognitionManager = speechMgr,
                audioArbitrator = arbitrator,
                ttsPreferencesRepository = prefs,
                cameraRepository = cameraRepo,
                generativeAiRepository = NullAiRepo(),
                whisperModelManager = ReadyModelMgr(),
                bluetoothControlHandler = null,
                navigationCoordinator = navCoordinator,
                defaultConversationMode = true
            )

            sm.startOrToggleSession()
            advanceUntilIdle()

            // Verified natural short activation greeting first
            assertTrue(tts.utterances.first().first.contains("I'm listening", ignoreCase = true))
            // Verified English help -> Hindi glasses reply -> Marathi camera reply -> English stop without overwriting fallback prefs
            assertTrue(tts.utterances.any { it.second == "en-IN" && it.first.contains("You can say", ignoreCase = true) })
            assertTrue(tts.utterances.any { it.second == "hi-IN" && it.first.contains("ब्लूटूथ चश्मा डिस्कनेक्ट है") })
            assertTrue(tts.utterances.any { it.second == "mr-IN" && it.first.contains("कॅमेरा डिस्कनेक्ट झाला आहे") })
            assertEquals(AssistantSessionState.STOPPED, sm.state.value)
            assertEquals(SupportedTtsLocale.EN_IN, prefs.preferences.value.preferredLocale)
            assertNull(sm.lastSpeechMetadata.value?.detectionConfidence)
        } finally {
            tempCache.deleteRecursively()
        }
    }

    @Test
    fun navigationCommand_honestlyReportsMissingHomeOfflineAndLaunched() = runTest {
        val tempCache = kotlin.io.path.createTempDirectory("stage2i_nav").toFile()
        try {
            val tts = RecordingLocaleTtsRepo()
            val arbitrator = CentralAudioArbitrator(tts, null, FeedbackCuePlayer {}, { false }, { SupportedTtsLocale.EN_IN })
            arbitrator.updateBluetoothAudioState(true, "Glasses")
            val cameraRepo = CameraRepositoryImpl(
                Esp32CameraSourcePlaceholder(),
                SampleImageCameraSource({ SampleFramePayload(byteArrayOf(1), 10, 10) }),
                backgroundScope
            )

            val noHomeSm = AssistantSessionStateMachine(
                cacheDirProvider = { tempCache },
                speechRecognitionManager = QueueSpeechManager(ArrayDeque()),
                audioArbitrator = arbitrator,
                ttsPreferencesRepository = MutablePrefsRepo(TtsPreferences()),
                cameraRepository = cameraRepo,
                generativeAiRepository = NullAiRepo(),
                whisperModelManager = ReadyModelMgr(),
                bluetoothControlHandler = null,
                navigationCoordinator = FakeNavigationCoordinator(NavigationLaunchOutcome.HomeNotConfigured),
                defaultConversationMode = false
            )
            val missingHomeReply = noHomeSm.executeNavigateHomeAction(speakFeedback = false)
            assertTrue(missingHomeReply.contains("Home destination is not saved", ignoreCase = true))

            val offlineSm = AssistantSessionStateMachine(
                cacheDirProvider = { tempCache },
                speechRecognitionManager = QueueSpeechManager(ArrayDeque()),
                audioArbitrator = arbitrator,
                ttsPreferencesRepository = MutablePrefsRepo(TtsPreferences()),
                cameraRepository = cameraRepo,
                generativeAiRepository = NullAiRepo(),
                whisperModelManager = ReadyModelMgr(),
                bluetoothControlHandler = null,
                navigationCoordinator = FakeNavigationCoordinator(NavigationLaunchOutcome.OfflineRequired),
                defaultConversationMode = false
            )
            val offlineReply = offlineSm.executeNavigateHomeAction(speakFeedback = false)
            assertTrue(offlineReply.contains("require an internet connection", ignoreCase = true))

            val launchSm = AssistantSessionStateMachine(
                cacheDirProvider = { tempCache },
                speechRecognitionManager = QueueSpeechManager(ArrayDeque()),
                audioArbitrator = arbitrator,
                ttsPreferencesRepository = MutablePrefsRepo(TtsPreferences()),
                cameraRepository = cameraRepo,
                generativeAiRepository = NullAiRepo(),
                whisperModelManager = ReadyModelMgr(),
                bluetoothControlHandler = null,
                navigationCoordinator = FakeNavigationCoordinator(NavigationLaunchOutcome.Launched("Home")),
                defaultConversationMode = false
            )
            val launchedReply = launchSm.executeNavigateHomeAction(speakFeedback = false)
            assertTrue(launchedReply.contains("Google Maps", ignoreCase = true))
        } finally {
            tempCache.deleteRecursively()
        }
    }

    private class RecordingLocaleTtsRepo : TtsRepository {
        val utterances = mutableListOf<Pair<String, String>>()
        override fun speak(text: String) { utterances.add(text to "en-IN") }
        override fun speakInLocale(text: String, localeTag: String) { utterances.add(text to localeTag) }
        override suspend fun speakAndAwait(text: String, localeTag: String?) {
            utterances.add(text to (localeTag ?: "en-IN"))
        }
        override fun stop() {}
        override fun shutdown() {}
    }

    private class MutablePrefsRepo(initial: TtsPreferences) : TtsPreferencesRepository {
        override val preferences = MutableStateFlow(initial)
        override fun setPreferredLocale(locale: SupportedTtsLocale) {
            preferences.value = preferences.value.copy(preferredLocale = locale)
        }
        override fun setAutoDetectLanguage(enabled: Boolean) {
            preferences.value = preferences.value.copy(autoDetectLanguage = enabled)
        }
        override fun setSpeechRate(rate: Float) {}
        override fun setPitch(pitch: Float) {}
    }

    private class QueueSpeechManager(private val queue: ArrayDeque<HybridSpeechResult>) : SpeechRecognitionManager {
        override val engineSelection = MutableStateFlow(SpeechEngineSelection.AUTO_ROUTED)
        override val activeMicOwner = MutableStateFlow(ActiveMicOwner.NONE)
        override val lastRouteDecision = MutableStateFlow(
            SpeechRouteDecision("auto", WhisperSpeechLanguage.AUTO, SpeechEngineType.WHISPER_OFFLINE, true, "ok")
        )
        override val isWhisperOperational = MutableStateFlow(true)
        override val isInternetConnected = MutableStateFlow(false)
        override fun setEngineSelection(selection: SpeechEngineSelection) {}
        override fun evaluateRoute(localeTag: String, isNativeVerifiedOffline: Boolean) = lastRouteDecision.value
        override fun refreshConnectivity() = false
        override fun isSpeechProviderReady(locale: SupportedTtsLocale, autoDetectLanguage: Boolean) = true
        override suspend fun recognizeSingleUtterance(
            locale: SupportedTtsLocale,
            outputWavFile: File,
            onCaptureStarted: () -> Unit,
            onProcessingStarted: () -> Unit,
            autoDetectLanguage: Boolean
        ): Result<HybridSpeechResult> {
            onCaptureStarted()
            return if (queue.isNotEmpty()) {
                Result.success(queue.removeFirst())
            } else {
                Result.failure(InterruptedException("End of queue"))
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

    private class ReadyModelMgr : WhisperModelManager {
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

    private class NullAiRepo : GenerativeAiRepository {
        override val isConfigured = false
        override suspend fun generateSceneDescription(imageBytes: ByteArray) = Result.failure<String>(Exception())
        override suspend fun askAssistant(imageBytes: ByteArray, textPrompt: String) = Result.failure<String>(Exception())
        override suspend fun askAssistantWithAudio(imageBytes: ByteArray, audioBytes: ByteArray, textPrompt: String) = Result.failure<String>(Exception())
    }

    private class FakeNavigationCoordinator(private val outcome: NavigationLaunchOutcome) : NavigationCoordinator {
        override fun launchWalkingNavigationToHome(isOnline: Boolean) = outcome
        override fun launchWalkingNavigation(destinationQuery: String, isOnline: Boolean) = outcome
    }
}
