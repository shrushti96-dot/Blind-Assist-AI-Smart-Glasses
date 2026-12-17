package com.example.blindassistcompanion.presentation.speech

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.blindassistcompanion.domain.repository.LocalPcmRecorder
import com.example.blindassistcompanion.domain.repository.SpeechDiagnosticsRepository
import com.example.blindassistcompanion.domain.repository.TtsPreferencesRepository
import com.example.blindassistcompanion.domain.repository.WhisperModelManager
import com.example.blindassistcompanion.domain.speech.ActiveMicOwner
import com.example.blindassistcompanion.domain.speech.BluetoothAudioInspection
import com.example.blindassistcompanion.domain.speech.LocaleSpeechCheck
import com.example.blindassistcompanion.domain.speech.OfflineSpeechToTextEngine
import com.example.blindassistcompanion.domain.speech.PcmRecorderState
import com.example.blindassistcompanion.domain.speech.PcmRecordingResult
import com.example.blindassistcompanion.domain.speech.RecognitionPhase
import com.example.blindassistcompanion.domain.speech.SpeechEngineSelection
import com.example.blindassistcompanion.domain.speech.SpeechEngineStatus
import com.example.blindassistcompanion.domain.speech.SpeechRecognitionManager
import com.example.blindassistcompanion.domain.speech.SpeechRouteDecision
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.TtsLocaleTestResult
import com.example.blindassistcompanion.domain.speech.TtsPreferences
import com.example.blindassistcompanion.domain.speech.TtsVoiceInfo
import com.example.blindassistcompanion.domain.speech.WarningTemplateKey
import com.example.blindassistcompanion.domain.speech.WarningTemplates
import com.example.blindassistcompanion.domain.speech.WhisperModelState
import com.example.blindassistcompanion.domain.speech.WhisperModelVariant
import com.example.blindassistcompanion.domain.speech.WhisperSpeechLanguage
import com.example.blindassistcompanion.domain.speech.WhisperSpeechRecognitionEngine
import com.example.blindassistcompanion.domain.speech.WhisperTranscriptionResult
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

data class SpeechDiagnosticsUiState(
    val isRecognitionServiceAvailable: Boolean = false,
    val isOnDeviceRecognitionAvailable: Boolean = false,
    val microphonePermissionGranted: Boolean = false,
    val recognitionPhase: RecognitionPhase = RecognitionPhase.READY,
    val localeChecks: List<LocaleSpeechCheck> = emptyList(),
    val isListeningOffline: Boolean = false,
    val activeListeningLocale: String? = null,
    val lastTranscript: String? = null,
    val lastRecognitionLatencyMs: Long? = null,
    val lastRecognitionErrorCode: Int? = null,
    val lastRecognitionErrorMessage: String? = null,
    val callbackSequence: List<String> = emptyList(),
    val pcmRecorderState: PcmRecorderState = PcmRecorderState.IDLE,
    val lastPcmRecording: PcmRecordingResult? = null,
    val pcmError: String? = null,
    val isPcmAudioFocusHeld: Boolean = false,
    val isPlayingBackPcm: Boolean = false,
    val whisperEngineName: String = "",
    val whisperStatus: SpeechEngineStatus = SpeechEngineStatus.NOT_INTEGRATED,
    val whisperStatusDescription: String = "",
    val isTtsReady: Boolean = false,
    val totalVoiceCount: Int = 0,
    val offlineVoiceCount: Int = 0,
    val installedTtsVoices: List<TtsVoiceInfo> = emptyList(),
    val ttsLocaleResults: List<TtsLocaleTestResult> = emptyList(),
    val ttsPreferences: TtsPreferences = TtsPreferences(),
    val bluetoothAudio: BluetoothAudioInspection = BluetoothAudioInspection(),
    val whisperInterfaceTestOutput: String? = null,
    val speechEngineSelection: SpeechEngineSelection = SpeechEngineSelection.AUTO_ROUTED,
    val activeMicOwner: ActiveMicOwner = ActiveMicOwner.NONE,
    val lastRouteDecision: SpeechRouteDecision? = null,
    val isWhisperOperational: Boolean = false,
    val whisperModelState: WhisperModelState = WhisperModelState(),
    val whisperLanguage: WhisperSpeechLanguage = WhisperSpeechLanguage.EN,
    val whisperResult: WhisperTranscriptionResult? = null,
    val whisperError: String? = null,
    val whisperIsTranscribing: Boolean = false,
    val whisperNativeSystemInfo: String = ""
)

@HiltViewModel
class SpeechDiagnosticsViewModel(
    private val cacheDirProvider: () -> File,
    private val diagnosticsRepository: SpeechDiagnosticsRepository,
    private val localPcmRecorder: LocalPcmRecorder,
    private val whisperEngine: OfflineSpeechToTextEngine,
    private val ttsPreferencesRepository: TtsPreferencesRepository,
    private val whisperModelManager: WhisperModelManager? = null,
    private val speechRecognitionManager: SpeechRecognitionManager? = null
) : ViewModel() {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        diagnosticsRepository: SpeechDiagnosticsRepository,
        localPcmRecorder: LocalPcmRecorder,
        whisperEngine: WhisperSpeechRecognitionEngine,
        whisperModelManager: WhisperModelManager,
        speechRecognitionManager: SpeechRecognitionManager,
        ttsPreferencesRepository: TtsPreferencesRepository
    ) : this(
        cacheDirProvider = { context.cacheDir },
        diagnosticsRepository = diagnosticsRepository,
        localPcmRecorder = localPcmRecorder,
        whisperEngine = whisperEngine,
        ttsPreferencesRepository = ttsPreferencesRepository,
        whisperModelManager = whisperModelManager,
        speechRecognitionManager = speechRecognitionManager
    )

    private val fullWhisperEngine: WhisperSpeechRecognitionEngine? =
        whisperEngine as? WhisperSpeechRecognitionEngine

    private val _whisperInterfaceTestOutput = MutableStateFlow<String?>(null)
    private val _whisperLanguage = MutableStateFlow(WhisperSpeechLanguage.EN)

    private val recognitionEnvFlow = combine(
        diagnosticsRepository.isRecognitionServiceAvailable,
        diagnosticsRepository.isOnDeviceRecognitionAvailable,
        diagnosticsRepository.microphonePermissionGranted,
        diagnosticsRepository.recognitionPhase,
        diagnosticsRepository.localeChecks
    ) { serviceAvail, onDeviceAvail, micGranted, phase, locales ->
        RecognitionEnvSnapshot(serviceAvail, onDeviceAvail, micGranted, phase, locales.values.toList())
    }

    private val recognitionResultFlow = combine(
        diagnosticsRepository.isListeningOffline,
        diagnosticsRepository.activeListeningLocale,
        diagnosticsRepository.lastTranscript,
        diagnosticsRepository.lastRecognitionLatencyMs,
        diagnosticsRepository.lastRecognitionErrorCode
    ) { listening, activeLocale, transcript, latencyMs, errCode ->
        RecognitionResultSnapshot(listening, activeLocale, transcript, latencyMs, errCode)
    }

    private val recognitionDebugFlow = combine(
        diagnosticsRepository.lastRecognitionErrorMessage,
        diagnosticsRepository.callbackSequence
    ) { errMsg, callbacks ->
        errMsg to callbacks
    }

    private val pcmFlow = combine(
        localPcmRecorder.state,
        localPcmRecorder.lastRecording,
        localPcmRecorder.lastError,
        localPcmRecorder.isAudioFocusHeld,
        localPcmRecorder.isPlayingBack
    ) { recState, lastRec, recErr, focusHeld, playingBack ->
        PcmSnapshot(recState, lastRec, recErr, focusHeld, playingBack)
    }

    private val ttsFlow = combine(
        diagnosticsRepository.isTtsReady,
        diagnosticsRepository.installedTtsVoices,
        diagnosticsRepository.ttsLocaleResults,
        ttsPreferencesRepository.preferences,
        diagnosticsRepository.bluetoothAudioInspection
    ) { ttsReady, voices, ttsLocales, prefs, btInfo ->
        TtsSnapshot(ttsReady, voices, ttsLocales.values.toList(), prefs, btInfo)
    }

    private val routerFlow = combine(
        speechRecognitionManager?.engineSelection ?: flowOf(SpeechEngineSelection.AUTO_ROUTED),
        speechRecognitionManager?.activeMicOwner ?: flowOf(ActiveMicOwner.NONE),
        speechRecognitionManager?.lastRouteDecision ?: flowOf(null),
        speechRecognitionManager?.isWhisperOperational ?: flowOf(false)
    ) { selection, micOwner, decision, operational ->
        RouterSnapshot(selection, micOwner, decision, operational)
    }

    private val whisperDetailFlow = combine(
        whisperEngine.status,
        whisperModelManager?.modelState ?: flowOf(WhisperModelState()),
        _whisperLanguage,
        fullWhisperEngine?.lastResult ?: flowOf(null),
        combine(
            fullWhisperEngine?.lastError ?: flowOf(null),
            fullWhisperEngine?.isTranscribing ?: flowOf(false),
            fullWhisperEngine?.nativeSystemInfo ?: flowOf("")
        ) { err, transcribing, sysInfo -> Triple(err, transcribing, sysInfo) }
    ) { status, modelState, lang, lastResult, errTriple ->
        WhisperSnapshot(
            status = status,
            modelState = modelState,
            language = lang,
            lastResult = lastResult,
            error = errTriple.first,
            isTranscribing = errTriple.second,
            systemInfo = errTriple.third
        )
    }

    val uiState: StateFlow<SpeechDiagnosticsUiState> = combine(
        combine(recognitionEnvFlow, recognitionResultFlow, recognitionDebugFlow) { env, res, dbg ->
            Triple(env, res, dbg)
        },
        pcmFlow,
        ttsFlow,
        combine(routerFlow, whisperDetailFlow, _whisperInterfaceTestOutput) { router, whisper, out ->
            Triple(router, whisper, out)
        }
    ) { recTriple, pcm, tts, stage2fTriple ->
        val (recEnv, recRes, recDbg) = recTriple
        val (router, whisper, whisperOutput) = stage2fTriple
        SpeechDiagnosticsUiState(
            isRecognitionServiceAvailable = recEnv.serviceAvail,
            isOnDeviceRecognitionAvailable = recEnv.onDeviceAvail,
            microphonePermissionGranted = recEnv.micGranted,
            recognitionPhase = recEnv.phase,
            localeChecks = recEnv.locales,
            isListeningOffline = recRes.listening,
            activeListeningLocale = recRes.activeLocale,
            lastTranscript = recRes.transcript,
            lastRecognitionLatencyMs = recRes.latencyMs,
            lastRecognitionErrorCode = recRes.errCode,
            lastRecognitionErrorMessage = recDbg.first,
            callbackSequence = recDbg.second,
            pcmRecorderState = pcm.state,
            lastPcmRecording = pcm.lastRec,
            pcmError = pcm.err,
            isPcmAudioFocusHeld = pcm.focusHeld,
            isPlayingBackPcm = pcm.playingBack,
            whisperEngineName = whisperEngine.engineName,
            whisperStatus = whisper.status,
            whisperStatusDescription = whisperEngine.statusDescription,
            isTtsReady = tts.ttsReady,
            totalVoiceCount = tts.voices.size,
            offlineVoiceCount = tts.voices.count { !it.requiresNetwork && it.isInstalled },
            installedTtsVoices = tts.voices,
            ttsLocaleResults = tts.ttsLocales,
            ttsPreferences = tts.prefs,
            bluetoothAudio = tts.btInfo,
            whisperInterfaceTestOutput = whisperOutput,
            speechEngineSelection = router.selection,
            activeMicOwner = router.micOwner,
            lastRouteDecision = router.decision,
            isWhisperOperational = router.operational,
            whisperModelState = whisper.modelState,
            whisperLanguage = whisper.language,
            whisperResult = whisper.lastResult,
            whisperError = whisper.error,
            whisperIsTranscribing = whisper.isTranscribing,
            whisperNativeSystemInfo = whisper.systemInfo
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SpeechDiagnosticsUiState(
            whisperEngineName = whisperEngine.engineName,
            whisperStatus = whisperEngine.status.value,
            whisperStatusDescription = whisperEngine.statusDescription,
            ttsPreferences = ttsPreferencesRepository.preferences.value,
            whisperModelState = whisperModelManager?.modelState?.value ?: WhisperModelState()
        )
    )

    fun refreshDiagnostics() {
        diagnosticsRepository.refreshEnvironmentStatus()
        diagnosticsRepository.refreshTtsVoices()
        whisperModelManager?.refreshInstalledModels()
    }

    fun checkAllOnDeviceRecognitionLocales() {
        diagnosticsRepository.checkAllOnDeviceLocaleSupport()
    }

    fun setSpeechEngineSelection(selection: SpeechEngineSelection) {
        speechRecognitionManager?.setEngineSelection(selection)
        evaluateRouteForLanguage(_whisperLanguage.value.localeTag)
    }

    fun evaluateRouteForLanguage(localeTag: String): SpeechRouteDecision? {
        val nativeVerified = diagnosticsRepository.localeChecks.value[localeTag]?.isOnDeviceSupported == true
        return speechRecognitionManager?.evaluateRoute(localeTag, nativeVerified)
    }

    fun startOfflineRecognitionTest(localeTag: String) {
        if (localPcmRecorder.state.value == PcmRecorderState.RECORDING) {
            localPcmRecorder.stopRecording()
            speechRecognitionManager?.releasePcmRecorder()
        }
        localPcmRecorder.stopPlayback()
        diagnosticsRepository.stopTts()
        speechRecognitionManager?.notifyTtsSpeaking(false)
        speechRecognitionManager?.acquireMicForNativeStt()
        evaluateRouteForLanguage(localeTag)
        diagnosticsRepository.startOfflineRecognitionTest(localeTag)
    }

    fun stopOfflineRecognitionTest() {
        diagnosticsRepository.stopOfflineRecognitionTest()
        speechRecognitionManager?.releaseNativeStt()
    }

    fun startPcmRecording() {
        diagnosticsRepository.stopOfflineRecognitionTest()
        speechRecognitionManager?.releaseNativeStt()
        diagnosticsRepository.stopTts()
        speechRecognitionManager?.notifyTtsSpeaking(false)
        diagnosticsRepository.refreshEnvironmentStatus()

        val acquired = speechRecognitionManager?.acquireMicForPcmRecorder()
        if (acquired != null && acquired.isFailure) {
            _whisperInterfaceTestOutput.value = acquired.exceptionOrNull()?.message
            return
        }

        val wavFile = File(cacheDirProvider(), "whisper_diag_pcm16.wav")
        fullWhisperEngine?.clearLastResult()
        _whisperInterfaceTestOutput.value = null
        val started = localPcmRecorder.startRecording(wavFile)
        if (started.isFailure) {
            speechRecognitionManager?.releasePcmRecorder()
        }
    }

    fun stopPcmRecording() {
        localPcmRecorder.stopRecording()
        speechRecognitionManager?.releasePcmRecorder()
    }

    fun playLastPcmRecording() {
        diagnosticsRepository.stopTts()
        speechRecognitionManager?.notifyTtsSpeaking(false)
        localPcmRecorder.playLastRecording()
    }

    fun stopPcmPlayback() {
        localPcmRecorder.stopPlayback()
    }

    fun selectWhisperModelVariant(variant: WhisperModelVariant) {
        if (fullWhisperEngine?.loadedVariant?.value != null &&
            fullWhisperEngine.loadedVariant.value != variant
        ) {
            fullWhisperEngine.unloadModel()
        }
        whisperModelManager?.selectVariant(variant)
    }

    fun downloadSelectedWhisperModel() {
        viewModelScope.launch {
            whisperModelManager?.downloadSelectedModel()
        }
    }

    fun cancelWhisperModelDownload() {
        whisperModelManager?.cancelDownload()
    }

    fun deleteSelectedWhisperModel() {
        val selected = whisperModelManager?.modelState?.value?.selectedVariant ?: return
        if (fullWhisperEngine?.loadedVariant?.value == selected) {
            fullWhisperEngine.unloadModel()
        }
        whisperModelManager.deleteModel(selected)
    }

    fun loadSelectedWhisperModel() {
        viewModelScope.launch {
            val res = fullWhisperEngine?.loadSelectedModel()
            _whisperInterfaceTestOutput.value = res?.fold(
                onSuccess = { ms -> "Loaded ${whisperModelManager?.modelState?.value?.selectedVariant?.displayName} in $ms ms." },
                onFailure = { err -> err.message ?: "Model load failed" }
            )
            evaluateRouteForLanguage(_whisperLanguage.value.localeTag)
        }
    }

    fun unloadWhisperModel() {
        fullWhisperEngine?.unloadModel()
        evaluateRouteForLanguage(_whisperLanguage.value.localeTag)
    }

    fun selectWhisperLanguage(language: WhisperSpeechLanguage) {
        _whisperLanguage.value = language
        evaluateRouteForLanguage(language.localeTag)
    }

    fun transcribeLastWavWithWhisper() {
        val lastRec = localPcmRecorder.lastRecording.value
        if (lastRec == null) {
            _whisperInterfaceTestOutput.value = "Record 16 kHz PCM audio first before running Whisper."
            return
        }
        if (localPcmRecorder.state.value == PcmRecorderState.RECORDING) {
            localPcmRecorder.stopRecording()
            speechRecognitionManager?.releasePcmRecorder()
        }
        diagnosticsRepository.stopTts()
        speechRecognitionManager?.notifyTtsSpeaking(false)

        val engine = fullWhisperEngine
        if (engine == null) {
            verifyWhisperPlaceholderBoundary()
            return
        }
        val lang = _whisperLanguage.value
        viewModelScope.launch {
            val res = engine.transcribeWavFile(File(lastRec.filePath), lang)
            _whisperInterfaceTestOutput.value = res.fold(
                onSuccess = { result ->
                    "Whisper (${result.languageCode}) in ${result.inferenceLatencyMs} ms [RTF=${"%.2f".format(result.realTimeFactor)}]: ${result.transcript}"
                },
                onFailure = { err ->
                    err.message ?: "Whisper transcription failed"
                }
            )
            evaluateRouteForLanguage(lang.localeTag)
        }
    }

    fun cancelWhisperTranscription() {
        fullWhisperEngine?.cancelTranscription()
    }

    fun verifyWhisperPlaceholderBoundary() {
        viewModelScope.launch {
            val result = whisperEngine.transcribePcm16(ShortArray(160), 16_000)
            _whisperInterfaceTestOutput.value = result.fold(
                onSuccess = { it },
                onFailure = { it.message ?: "Whisper not integrated" }
            )
        }
    }

    fun setPreferredLocale(locale: SupportedTtsLocale) {
        ttsPreferencesRepository.setPreferredLocale(locale)
    }

    fun setAutoDetectLanguage(enabled: Boolean) {
        ttsPreferencesRepository.setAutoDetectLanguage(enabled)
    }

    fun setSpeechRate(rate: Float) {
        ttsPreferencesRepository.setSpeechRate(rate)
    }

    fun setPitch(pitch: Float) {
        ttsPreferencesRepository.setPitch(pitch)
    }

    fun testOfflineTts(localeTag: String) {
        localPcmRecorder.stopPlayback()
        if (localPcmRecorder.state.value == PcmRecorderState.RECORDING) {
            localPcmRecorder.stopRecording()
            speechRecognitionManager?.releasePcmRecorder()
        }
        diagnosticsRepository.stopOfflineRecognitionTest()
        speechRecognitionManager?.releaseNativeStt()
        speechRecognitionManager?.notifyTtsSpeaking(true)
        diagnosticsRepository.testOfflineTtsSynthesis(localeTag)
    }

    fun testArbitraryOfflineTts(localeTag: String, sentence: String) {
        localPcmRecorder.stopPlayback()
        if (localPcmRecorder.state.value == PcmRecorderState.RECORDING) {
            localPcmRecorder.stopRecording()
            speechRecognitionManager?.releasePcmRecorder()
        }
        diagnosticsRepository.stopOfflineRecognitionTest()
        speechRecognitionManager?.releaseNativeStt()
        speechRecognitionManager?.notifyTtsSpeaking(true)
        diagnosticsRepository.testOfflineTtsSynthesis(localeTag, sentence)
    }

    fun speakWarningTemplateOffline(key: WarningTemplateKey = WarningTemplateKey.OBSTACLE_AHEAD) {
        localPcmRecorder.stopPlayback()
        if (localPcmRecorder.state.value == PcmRecorderState.RECORDING) {
            localPcmRecorder.stopRecording()
            speechRecognitionManager?.releasePcmRecorder()
        }
        diagnosticsRepository.stopOfflineRecognitionTest()
        speechRecognitionManager?.releaseNativeStt()
        speechRecognitionManager?.notifyTtsSpeaking(true)
        val locale = ttsPreferencesRepository.preferences.value.preferredLocale
        val phrase = WarningTemplates.get(key, locale)
        diagnosticsRepository.testOfflineTtsSynthesis(locale.tag, phrase)
    }

    fun stopTts() {
        diagnosticsRepository.stopTts()
        speechRecognitionManager?.notifyTtsSpeaking(false)
    }

    fun onForegroundLifecycleStop() {
        localPcmRecorder.stopPlayback()
        if (localPcmRecorder.state.value == PcmRecorderState.RECORDING) {
            localPcmRecorder.stopRecording()
        }
        speechRecognitionManager?.releasePcmRecorder()
        diagnosticsRepository.stopOfflineRecognitionTest()
        speechRecognitionManager?.releaseNativeStt()
        diagnosticsRepository.stopTts()
        speechRecognitionManager?.notifyTtsSpeaking(false)
        fullWhisperEngine?.cancelTranscription()
    }

    override fun onCleared() {
        onForegroundLifecycleStop()
        super.onCleared()
    }

    private data class RecognitionEnvSnapshot(
        val serviceAvail: Boolean,
        val onDeviceAvail: Boolean,
        val micGranted: Boolean,
        val phase: RecognitionPhase,
        val locales: List<LocaleSpeechCheck>
    )

    private data class RecognitionResultSnapshot(
        val listening: Boolean,
        val activeLocale: String?,
        val transcript: String?,
        val latencyMs: Long?,
        val errCode: Int?
    )

    private data class PcmSnapshot(
        val state: PcmRecorderState,
        val lastRec: PcmRecordingResult?,
        val err: String?,
        val focusHeld: Boolean,
        val playingBack: Boolean
    )

    private data class TtsSnapshot(
        val ttsReady: Boolean,
        val voices: List<TtsVoiceInfo>,
        val ttsLocales: List<TtsLocaleTestResult>,
        val prefs: TtsPreferences,
        val btInfo: BluetoothAudioInspection
    )

    private data class RouterSnapshot(
        val selection: SpeechEngineSelection,
        val micOwner: ActiveMicOwner,
        val decision: SpeechRouteDecision?,
        val operational: Boolean
    )

    private data class WhisperSnapshot(
        val status: SpeechEngineStatus,
        val modelState: WhisperModelState,
        val language: WhisperSpeechLanguage,
        val lastResult: WhisperTranscriptionResult?,
        val error: String?,
        val isTranscribing: Boolean,
        val systemInfo: String
    )
}
