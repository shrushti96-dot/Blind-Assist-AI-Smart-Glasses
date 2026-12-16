package com.example.blindassistcompanion.presentation.speech

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.blindassistcompanion.domain.repository.LocalPcmRecorder
import com.example.blindassistcompanion.domain.repository.SpeechDiagnosticsRepository
import com.example.blindassistcompanion.domain.speech.BluetoothAudioInspection
import com.example.blindassistcompanion.domain.speech.LocaleSpeechCheck
import com.example.blindassistcompanion.domain.speech.OfflineSpeechToTextEngine
import com.example.blindassistcompanion.domain.speech.PcmRecorderState
import com.example.blindassistcompanion.domain.speech.PcmRecordingResult
import com.example.blindassistcompanion.domain.speech.SpeechEngineStatus
import com.example.blindassistcompanion.domain.speech.TtsLocaleTestResult
import com.example.blindassistcompanion.domain.speech.TtsVoiceInfo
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
    val localeChecks: List<LocaleSpeechCheck> = emptyList(),
    val isListeningOffline: Boolean = false,
    val activeListeningLocale: String? = null,
    val lastTranscript: String? = null,
    val lastRecognitionErrorCode: Int? = null,
    val lastRecognitionErrorMessage: String? = null,
    val pcmRecorderState: PcmRecorderState = PcmRecorderState.IDLE,
    val lastPcmRecording: PcmRecordingResult? = null,
    val pcmError: String? = null,
    val isPcmAudioFocusHeld: Boolean = false,
    val whisperEngineName: String = "",
    val whisperStatus: SpeechEngineStatus = SpeechEngineStatus.NOT_INTEGRATED,
    val whisperStatusDescription: String = "",
    val isTtsReady: Boolean = false,
    val totalVoiceCount: Int = 0,
    val offlineVoiceCount: Int = 0,
    val installedTtsVoices: List<TtsVoiceInfo> = emptyList(),
    val ttsLocaleResults: List<TtsLocaleTestResult> = emptyList(),
    val bluetoothAudio: BluetoothAudioInspection = BluetoothAudioInspection(),
    val whisperInterfaceTestOutput: String? = null
)

@HiltViewModel
class SpeechDiagnosticsViewModel(
    private val cacheDirProvider: () -> File,
    private val diagnosticsRepository: SpeechDiagnosticsRepository,
    private val localPcmRecorder: LocalPcmRecorder,
    private val whisperEngine: OfflineSpeechToTextEngine
) : ViewModel() {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        diagnosticsRepository: SpeechDiagnosticsRepository,
        localPcmRecorder: LocalPcmRecorder,
        whisperEngine: OfflineSpeechToTextEngine
    ) : this(
        cacheDirProvider = { context.cacheDir },
        diagnosticsRepository = diagnosticsRepository,
        localPcmRecorder = localPcmRecorder,
        whisperEngine = whisperEngine
    )

    private val _whisperInterfaceTestOutput = MutableStateFlow<String?>(null)

    private val recognitionFlow = combine(
        diagnosticsRepository.isRecognitionServiceAvailable,
        diagnosticsRepository.isOnDeviceRecognitionAvailable,
        diagnosticsRepository.microphonePermissionGranted,
        diagnosticsRepository.localeChecks,
        diagnosticsRepository.isListeningOffline
    ) { serviceAvail, onDeviceAvail, micGranted, locales, listening ->
        RecognitionEnvSnapshot(serviceAvail, onDeviceAvail, micGranted, locales.values.toList(), listening)
    }

    private val recognitionResultFlow = combine(
        diagnosticsRepository.activeListeningLocale,
        diagnosticsRepository.lastTranscript,
        diagnosticsRepository.lastRecognitionErrorCode,
        diagnosticsRepository.lastRecognitionErrorMessage
    ) { activeLocale, transcript, errCode, errMsg ->
        RecognitionResultSnapshot(activeLocale, transcript, errCode, errMsg)
    }

    private val pcmFlow = combine(
        localPcmRecorder.state,
        localPcmRecorder.lastRecording,
        localPcmRecorder.lastError,
        localPcmRecorder.isAudioFocusHeld,
        whisperEngine.status
    ) { recState, lastRec, recErr, focusHeld, whisperStat ->
        PcmSnapshot(recState, lastRec, recErr, focusHeld, whisperStat)
    }

    private val ttsFlow = combine(
        diagnosticsRepository.isTtsReady,
        diagnosticsRepository.installedTtsVoices,
        diagnosticsRepository.ttsLocaleResults,
        diagnosticsRepository.bluetoothAudioInspection,
        _whisperInterfaceTestOutput
    ) { ttsReady, voices, ttsLocales, btInfo, whisperOutput ->
        TtsSnapshot(ttsReady, voices, ttsLocales.values.toList(), btInfo, whisperOutput)
    }

    val uiState: StateFlow<SpeechDiagnosticsUiState> = combine(
        recognitionFlow,
        recognitionResultFlow,
        pcmFlow,
        ttsFlow
    ) { recEnv, recRes, pcm, tts ->
        SpeechDiagnosticsUiState(
            isRecognitionServiceAvailable = recEnv.serviceAvail,
            isOnDeviceRecognitionAvailable = recEnv.onDeviceAvail,
            microphonePermissionGranted = recEnv.micGranted,
            localeChecks = recEnv.locales,
            isListeningOffline = recEnv.listening,
            activeListeningLocale = recRes.activeLocale,
            lastTranscript = recRes.transcript,
            lastRecognitionErrorCode = recRes.errCode,
            lastRecognitionErrorMessage = recRes.errMsg,
            pcmRecorderState = pcm.state,
            lastPcmRecording = pcm.lastRec,
            pcmError = pcm.err,
            isPcmAudioFocusHeld = pcm.focusHeld,
            whisperEngineName = whisperEngine.engineName,
            whisperStatus = pcm.whisperStatus,
            whisperStatusDescription = whisperEngine.statusDescription,
            isTtsReady = tts.ttsReady,
            totalVoiceCount = tts.voices.size,
            offlineVoiceCount = tts.voices.count { !it.requiresNetwork && it.isInstalled },
            installedTtsVoices = tts.voices,
            ttsLocaleResults = tts.ttsLocales,
            bluetoothAudio = tts.btInfo,
            whisperInterfaceTestOutput = tts.whisperOutput
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SpeechDiagnosticsUiState(
            whisperEngineName = whisperEngine.engineName,
            whisperStatus = whisperEngine.status.value,
            whisperStatusDescription = whisperEngine.statusDescription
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
        diagnosticsRepository.startOfflineRecognitionTest(localeTag)
    }

    fun stopOfflineRecognitionTest() {
        diagnosticsRepository.stopOfflineRecognitionTest()
    }

    fun startPcmRecording() {
        diagnosticsRepository.refreshEnvironmentStatus()
        val wavFile = File(cacheDirProvider(), "whisper_diag_pcm16.wav")
        localPcmRecorder.startRecording(wavFile)
    }

    fun stopPcmRecording() {
        localPcmRecorder.stopRecording()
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

    fun testOfflineTts(localeTag: String) {
        diagnosticsRepository.testOfflineTtsSynthesis(localeTag)
    }

    fun stopTts() {
        diagnosticsRepository.stopTts()
    }

    fun onForegroundLifecycleStop() {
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
        val locales: List<LocaleSpeechCheck>,
        val listening: Boolean
    )

    private data class RecognitionResultSnapshot(
        val activeLocale: String?,
        val transcript: String?,
        val errCode: Int?,
        val errMsg: String?
    )

    private data class PcmSnapshot(
        val state: PcmRecorderState,
        val lastRec: PcmRecordingResult?,
        val err: String?,
        val focusHeld: Boolean,
        val whisperStatus: SpeechEngineStatus
    )

    private data class TtsSnapshot(
        val ttsReady: Boolean,
        val voices: List<TtsVoiceInfo>,
        val ttsLocales: List<TtsLocaleTestResult>,
        val btInfo: BluetoothAudioInspection,
        val whisperOutput: String?
    )
}
