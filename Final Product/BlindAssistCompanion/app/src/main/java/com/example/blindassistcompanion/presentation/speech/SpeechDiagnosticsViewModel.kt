package com.example.blindassistcompanion.presentation.speech

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.blindassistcompanion.domain.repository.LocalPcmRecorder
import com.example.blindassistcompanion.domain.repository.SpeechDiagnosticsRepository
import com.example.blindassistcompanion.domain.repository.TtsPreferencesRepository
import com.example.blindassistcompanion.domain.speech.BluetoothAudioInspection
import com.example.blindassistcompanion.domain.speech.LocaleSpeechCheck
import com.example.blindassistcompanion.domain.speech.OfflineSpeechToTextEngine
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
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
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
    val whisperInterfaceTestOutput: String? = null
)

@HiltViewModel
class SpeechDiagnosticsViewModel(
    private val cacheDirProvider: () -> File,
    private val diagnosticsRepository: SpeechDiagnosticsRepository,
    private val localPcmRecorder: LocalPcmRecorder,
    private val whisperEngine: OfflineSpeechToTextEngine,
    private val ttsPreferencesRepository: TtsPreferencesRepository
) : ViewModel() {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        diagnosticsRepository: SpeechDiagnosticsRepository,
        localPcmRecorder: LocalPcmRecorder,
        whisperEngine: OfflineSpeechToTextEngine,
        ttsPreferencesRepository: TtsPreferencesRepository
    ) : this(
        cacheDirProvider = { context.cacheDir },
        diagnosticsRepository = diagnosticsRepository,
        localPcmRecorder = localPcmRecorder,
        whisperEngine = whisperEngine,
        ttsPreferencesRepository = ttsPreferencesRepository
    )

    private val _whisperInterfaceTestOutput = MutableStateFlow<String?>(null)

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

    val uiState: StateFlow<SpeechDiagnosticsUiState> = combine(
        combine(recognitionEnvFlow, recognitionResultFlow, recognitionDebugFlow) { env, res, dbg ->
            Triple(env, res, dbg)
        },
        pcmFlow,
        ttsFlow,
        whisperEngine.status,
        _whisperInterfaceTestOutput
    ) { recTriple, pcm, tts, whisperStat, whisperOutput ->
        val (recEnv, recRes, recDbg) = recTriple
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
            whisperStatus = whisperStat,
            whisperStatusDescription = whisperEngine.statusDescription,
            isTtsReady = tts.ttsReady,
            totalVoiceCount = tts.voices.size,
            offlineVoiceCount = tts.voices.count { !it.requiresNetwork && it.isInstalled },
            installedTtsVoices = tts.voices,
            ttsLocaleResults = tts.ttsLocales,
            ttsPreferences = tts.prefs,
            bluetoothAudio = tts.btInfo,
            whisperInterfaceTestOutput = whisperOutput
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SpeechDiagnosticsUiState(
            whisperEngineName = whisperEngine.engineName,
            whisperStatus = whisperEngine.status.value,
            whisperStatusDescription = whisperEngine.statusDescription,
            ttsPreferences = ttsPreferencesRepository.preferences.value
        )
    )

    fun refreshDiagnostics() {
        diagnosticsRepository.refreshEnvironmentStatus()
        diagnosticsRepository.refreshTtsVoices()
    }

    fun checkAllOnDeviceRecognitionLocales() {
        diagnosticsRepository.checkAllOnDeviceLocaleSupport()
    }

    fun startOfflineRecognitionTest(localeTag: String) {
        if (localPcmRecorder.state.value == PcmRecorderState.RECORDING) {
            localPcmRecorder.stopRecording()
        }
        localPcmRecorder.stopPlayback()
        diagnosticsRepository.startOfflineRecognitionTest(localeTag)
    }

    fun stopOfflineRecognitionTest() {
        diagnosticsRepository.stopOfflineRecognitionTest()
    }

    fun startPcmRecording() {
        diagnosticsRepository.stopOfflineRecognitionTest()
        diagnosticsRepository.stopTts()
        diagnosticsRepository.refreshEnvironmentStatus()
        val wavFile = File(cacheDirProvider(), "whisper_diag_pcm16.wav")
        localPcmRecorder.startRecording(wavFile)
    }

    fun stopPcmRecording() {
        localPcmRecorder.stopRecording()
    }

    fun playLastPcmRecording() {
        diagnosticsRepository.stopTts()
        localPcmRecorder.playLastRecording()
    }

    fun stopPcmPlayback() {
        localPcmRecorder.stopPlayback()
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

    fun setSpeechRate(rate: Float) {
        ttsPreferencesRepository.setSpeechRate(rate)
    }

    fun setPitch(pitch: Float) {
        ttsPreferencesRepository.setPitch(pitch)
    }

    fun testOfflineTts(localeTag: String) {
        localPcmRecorder.stopPlayback()
        diagnosticsRepository.testOfflineTtsSynthesis(localeTag)
    }

    fun testArbitraryOfflineTts(localeTag: String, sentence: String) {
        localPcmRecorder.stopPlayback()
        diagnosticsRepository.testOfflineTtsSynthesis(localeTag, sentence)
    }

    fun speakWarningTemplateOffline(key: WarningTemplateKey = WarningTemplateKey.OBSTACLE_AHEAD) {
        localPcmRecorder.stopPlayback()
        val locale = ttsPreferencesRepository.preferences.value.preferredLocale
        val phrase = WarningTemplates.get(key, locale)
        diagnosticsRepository.testOfflineTtsSynthesis(locale.tag, phrase)
    }

    fun stopTts() {
        diagnosticsRepository.stopTts()
    }

    fun onForegroundLifecycleStop() {
        localPcmRecorder.stopPlayback()
        if (localPcmRecorder.state.value == PcmRecorderState.RECORDING) {
            localPcmRecorder.stopRecording()
        }
        diagnosticsRepository.stopOfflineRecognitionTest()
        diagnosticsRepository.stopTts()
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
}
