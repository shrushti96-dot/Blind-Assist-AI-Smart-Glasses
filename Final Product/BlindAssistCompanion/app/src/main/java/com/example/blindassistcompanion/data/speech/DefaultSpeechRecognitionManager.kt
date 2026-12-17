package com.example.blindassistcompanion.data.speech

import android.util.Log
import com.example.blindassistcompanion.BuildConfig
import com.example.blindassistcompanion.data.sarvam.SarvamApiService
import com.example.blindassistcompanion.domain.repository.LocalPcmRecorder
import com.example.blindassistcompanion.domain.repository.WhisperModelManager
import com.example.blindassistcompanion.domain.speech.ActiveMicOwner
import com.example.blindassistcompanion.domain.speech.HybridSpeechResult
import com.example.blindassistcompanion.domain.speech.OfflineSetupRequiredException
import com.example.blindassistcompanion.domain.speech.PcmRecorderState
import com.example.blindassistcompanion.domain.speech.SpeechEngineRouter
import com.example.blindassistcompanion.domain.speech.SpeechEngineSelection
import com.example.blindassistcompanion.domain.speech.SpeechEngineStatus
import com.example.blindassistcompanion.domain.speech.SpeechEngineType
import com.example.blindassistcompanion.domain.speech.SpeechRecognitionManager
import com.example.blindassistcompanion.domain.speech.SpeechRouteDecision
import com.example.blindassistcompanion.domain.speech.SpeechTranscriptValidator
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.UncertainRecognitionException
import com.example.blindassistcompanion.domain.speech.WhisperModelLifecycleState
import com.example.blindassistcompanion.domain.speech.WhisperModelVariant
import com.example.blindassistcompanion.domain.speech.WhisperSpeechLanguage
import com.example.blindassistcompanion.domain.speech.WhisperSpeechRecognitionEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultSpeechRecognitionManager(
    private val whisperEngine: WhisperSpeechRecognitionEngine,
    private val whisperModelManager: WhisperModelManager?,
    private val localPcmRecorder: LocalPcmRecorder?,
    private val sarvamApi: SarvamApiService?,
    private val networkChecker: NetworkConnectivityChecker,
    private val nativeEnglishRecognizer: NativeEnglishRecognizer?,
    private val sarvamApiKeyProvider: () -> String
) : SpeechRecognitionManager {

    @Inject
    constructor(
        whisperEngine: WhisperSpeechRecognitionEngine,
        whisperModelManager: WhisperModelManager,
        localPcmRecorder: LocalPcmRecorder,
        sarvamApi: SarvamApiService,
        networkChecker: NetworkConnectivityChecker,
        nativeEnglishRecognizer: NativeEnglishRecognizer
    ) : this(
        whisperEngine = whisperEngine,
        whisperModelManager = whisperModelManager,
        localPcmRecorder = localPcmRecorder,
        sarvamApi = sarvamApi,
        networkChecker = networkChecker,
        nativeEnglishRecognizer = nativeEnglishRecognizer,
        sarvamApiKeyProvider = { BuildConfig.SARVAM_API_KEY }
    )

    // Lightweight constructor preserving Stage 2F unit tests
    constructor(whisperEngine: WhisperSpeechRecognitionEngine) : this(
        whisperEngine = whisperEngine,
        whisperModelManager = null,
        localPcmRecorder = null,
        sarvamApi = null,
        networkChecker = object : NetworkConnectivityChecker {
            override fun isOnline(): Boolean = false
        },
        nativeEnglishRecognizer = null,
        sarvamApiKeyProvider = { "" }
    )

    companion object {
        private const val TAG = "NeuroEdgeSpeechRouter"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val micLock = Any()

    private val _engineSelection = MutableStateFlow(SpeechEngineSelection.AUTO_ROUTED)
    override val engineSelection: StateFlow<SpeechEngineSelection> = _engineSelection.asStateFlow()

    private val _activeMicOwner = MutableStateFlow(ActiveMicOwner.NONE)
    override val activeMicOwner: StateFlow<ActiveMicOwner> = _activeMicOwner.asStateFlow()

    private val _lastRouteDecision = MutableStateFlow(
        SpeechRouteDecision(
            localeTag = "en-IN",
            whisperLanguage = WhisperSpeechLanguage.EN,
            engineType = SpeechEngineType.WHISPER_OFFLINE,
            allowed = false,
            reason = "Not evaluated yet."
        )
    )
    override val lastRouteDecision: StateFlow<SpeechRouteDecision> = _lastRouteDecision.asStateFlow()

    override val isWhisperOperational: StateFlow<Boolean> = whisperEngine.status
        .map { it == SpeechEngineStatus.READY }
        .stateIn(scope, SharingStarted.Eagerly, false)

    private val _isInternetConnected = MutableStateFlow(networkChecker.isOnline())
    override val isInternetConnected: StateFlow<Boolean> = _isInternetConnected.asStateFlow()

    override fun setEngineSelection(selection: SpeechEngineSelection) {
        _engineSelection.value = selection
    }

    override fun refreshConnectivity(): Boolean {
        val online = networkChecker.isOnline()
        _isInternetConnected.value = online
        return online
    }

    override fun evaluateRoute(
        localeTag: String,
        isNativeVerifiedOffline: Boolean
    ): SpeechRouteDecision {
        val lifecycle = whisperEngine.lifecycleState.value
        val whisperReady = lifecycle == WhisperModelLifecycleState.READY ||
            lifecycle == WhisperModelLifecycleState.TRANSCRIBING ||
            (whisperModelManager?.hasVerifiedModel(WhisperModelVariant.TINY_Q5_1) == true)
        val decision = SpeechEngineRouter.resolveRoute(
            selection = _engineSelection.value,
            localeTag = localeTag,
            isNativeOnDeviceVerifiedForLocale = isNativeVerifiedOffline,
            isWhisperModelReady = whisperReady
        )
        _lastRouteDecision.value = decision
        return decision
    }

    override fun isSpeechProviderReady(locale: SupportedTtsLocale): Boolean {
        val isOnline = refreshConnectivity()
        val hasSarvamKey = sarvamApiKeyProvider().isNotBlank() && sarvamApi != null
        val canTryOnlineSarvam = isOnline &&
            hasSarvamKey &&
            _engineSelection.value != SpeechEngineSelection.WHISPER_OFFLINE_ONLY
        val hasWhisperModel = whisperModelManager?.hasVerifiedModel(WhisperModelVariant.TINY_Q5_1) == true ||
            whisperEngine.loadedVariant.value != null
        val canTryNativeEnOffline = locale == SupportedTtsLocale.EN_IN &&
            nativeEnglishRecognizer?.isOnDeviceAvailable() == true &&
            _engineSelection.value != SpeechEngineSelection.WHISPER_OFFLINE_ONLY
        return canTryOnlineSarvam || hasWhisperModel || canTryNativeEnOffline
    }

    override suspend fun recognizeSingleUtterance(
        locale: SupportedTtsLocale,
        outputWavFile: File,
        onCaptureStarted: () -> Unit
    ): Result<HybridSpeechResult> = withContext(Dispatchers.IO) {
        val recorder = localPcmRecorder
            ?: return@withContext Result.failure(IllegalStateException("Local PCM recorder is unavailable."))

        val isOnline = refreshConnectivity()
        val hasSarvamKey = sarvamApiKeyProvider().isNotBlank() && sarvamApi != null
        val canTryOnlineSarvam = isOnline &&
            hasSarvamKey &&
            _engineSelection.value != SpeechEngineSelection.WHISPER_OFFLINE_ONLY

        val hasWhisperModel = whisperModelManager?.hasVerifiedModel(WhisperModelVariant.TINY_Q5_1) == true ||
            whisperEngine.loadedVariant.value != null
        val canTryNativeEnOffline = locale == SupportedTtsLocale.EN_IN &&
            nativeEnglishRecognizer?.isOnDeviceAvailable() == true &&
            _engineSelection.value != SpeechEngineSelection.WHISPER_OFFLINE_ONLY

        runCatching {
            Log.d(
                TAG,
                "recognizeSingleUtterance locale=${locale.tag} online=$isOnline sarvam=$canTryOnlineSarvam nativeEn=$canTryNativeEnOffline whisper=$hasWhisperModel"
            )
        }

        if (!canTryOnlineSarvam && !hasWhisperModel && !canTryNativeEnOffline) {
            return@withContext Result.failure(
                OfflineSetupRequiredException(
                    "One-time offline speech setup required. Connect once to download the offline speech model."
                )
            )
        }

        // Offline English fast-path via verified Android native STT (with Whisper fallback on failure)
        if (!canTryOnlineSarvam && canTryNativeEnOffline) {
            val nativeLock = acquireMicForNativeStt()
            if (nativeLock.isFailure) {
                return@withContext Result.failure(
                    nativeLock.exceptionOrNull() ?: IllegalStateException("Microphone busy.")
                )
            }
            val nativeResult = try {
                nativeEnglishRecognizer.recognizeOnceEnIn(onReadyForSpeech = onCaptureStarted)
            } finally {
                releaseNativeStt()
            }
            if (nativeResult.isSuccess) {
                val transcript = nativeResult.getOrThrow()
                return@withContext Result.success(
                    HybridSpeechResult(
                        transcript = transcript,
                        localeTag = locale.tag,
                        engineType = SpeechEngineType.ANDROID_ON_DEVICE,
                        providerLabel = "Android On-Device (EN)",
                        isOnline = false
                    )
                )
            }
            runCatching {
                Log.w(TAG, "Android offline EN STT failed; falling back to Whisper: ${nativeResult.exceptionOrNull()?.message}")
            }
            if (!hasWhisperModel) {
                return@withContext Result.failure(
                    OfflineSetupRequiredException(
                        "Android English STT failed and offline Whisper model is not downloaded yet."
                    )
                )
            }
        }

        // Capture 16 kHz mono WAV once; usable for both Sarvam Online STT and offline Whisper fallback
        val micLockResult = acquireMicForPcmRecorder()
        if (micLockResult.isFailure) {
            return@withContext Result.failure(
                micLockResult.exceptionOrNull() ?: IllegalStateException("Microphone is currently busy.")
            )
        }

        onCaptureStarted()
        val recordingRes = try {
            recorder.recordUtteranceAutoStop(outputWavFile)
        } finally {
            releasePcmRecorder()
        }

        if (recordingRes.isFailure) {
            return@withContext Result.failure(
                recordingRes.exceptionOrNull() ?: IllegalStateException("Failed recording speech.")
            )
        }
        val recording = recordingRes.getOrThrow()
        if (recording.sampleCount <= 0 || recording.durationMs < 250L) {
            return@withContext Result.failure(IllegalStateException("No speech detected. Please speak clearly."))
        }

        // Step 1 (if online + Sarvam configured): try Sarvam STT first
        if (canTryOnlineSarvam) {
            val sarvamTranscript = trySarvamTranscribe(outputWavFile, locale)
            if (sarvamTranscript.isSuccess) {
                return@withContext Result.success(
                    HybridSpeechResult(
                        transcript = sarvamTranscript.getOrThrow(),
                        localeTag = locale.tag,
                        engineType = SpeechEngineType.SARVAM_ONLINE,
                        providerLabel = "Sarvam Online",
                        isOnline = true
                    )
                )
            }
            runCatching {
                Log.w(TAG, "Sarvam online STT failed; falling back to offline Whisper.")
            }
        }

        // Step 2: Offline Whisper fallback / primary Hindi & Marathi path
        if (!hasWhisperModel) {
            return@withContext Result.failure(
                OfflineSetupRequiredException(
                    "One-time offline speech setup required."
                )
            )
        }

        val ensureRes = whisperEngine.ensureLoaded(WhisperModelVariant.TINY_Q5_1)
        if (ensureRes.isFailure) {
            return@withContext Result.failure(
                ensureRes.exceptionOrNull() ?: IllegalStateException("Failed initializing offline Whisper model.")
            )
        }

        val whisperLang = WhisperSpeechLanguage.fromLocaleTag(locale.tag)
        val whisperRes = whisperEngine.transcribeWavFile(outputWavFile, whisperLang)
        whisperRes.fold(
            onSuccess = { transcription ->
                val validated = SpeechTranscriptValidator.validateForLocale(
                    transcript = transcription.transcript,
                    locale = locale,
                    requireDevanagariScript = true
                )
                validated.fold(
                    onSuccess = { validText ->
                        Result.success(
                            HybridSpeechResult(
                                transcript = validText,
                                localeTag = locale.tag,
                                engineType = SpeechEngineType.WHISPER_OFFLINE,
                                providerLabel = "Whisper Offline (${whisperLang.whisperCode})",
                                isOnline = false
                            )
                        )
                    },
                    onFailure = { uncertain ->
                        val suffix = if (isOnline && !hasSarvamKey) {
                            " Sarvam online STT key (SARVAM_API_KEY) is not configured."
                        } else {
                            ""
                        }
                        Result.failure(
                            UncertainRecognitionException(
                                rawTranscript = (uncertain as? UncertainRecognitionException)?.rawTranscript.orEmpty(),
                                message = (uncertain.message ?: "Uncertain offline recognition.") + suffix
                            )
                        )
                    }
                )
            },
            onFailure = { err ->
                Result.failure(err)
            }
        )
    }

    override fun stopActiveRecognition() {
        nativeEnglishRecognizer?.cancel()
        if (localPcmRecorder?.state?.value == PcmRecorderState.RECORDING) {
            localPcmRecorder.stopRecording()
        }
        whisperEngine.cancelTranscription()
        releaseNativeStt()
        releasePcmRecorder()
    }

    private suspend fun trySarvamTranscribe(
        wavFile: File,
        locale: SupportedTtsLocale
    ): Result<String> {
        val service = sarvamApi
            ?: return Result.failure(IllegalStateException("Sarvam service unavailable."))
        return try {
            val requestFile = wavFile.asRequestBody("audio/wav".toMediaType())
            val body = MultipartBody.Part.createFormData("file", wavFile.name, requestFile)
            val model = "saaras:v4".toRequestBody("text/plain".toMediaType())
            val languageCode = locale.tag.toRequestBody("text/plain".toMediaType())
            val mode = "transcribe".toRequestBody("text/plain".toMediaType())
            val response = service.transcribeSpeech(
                file = body,
                model = model,
                languageCode = languageCode,
                mode = mode
            )
            val text = response.transcript.trim()
            if (text.isBlank()) {
                Result.failure(IllegalStateException("Sarvam returned empty transcript."))
            } else {
                Result.success(text)
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    override fun acquireMicForNativeStt(): Result<Unit> = synchronized(micLock) {
        acquireInternal(ActiveMicOwner.ANDROID_NATIVE_STT)
    }

    override fun releaseNativeStt() = synchronized(micLock) {
        if (_activeMicOwner.value == ActiveMicOwner.ANDROID_NATIVE_STT) {
            _activeMicOwner.value = ActiveMicOwner.NONE
        }
    }

    override fun acquireMicForPcmRecorder(): Result<Unit> = synchronized(micLock) {
        acquireInternal(ActiveMicOwner.LOCAL_PCM_RECORDER)
    }

    override fun releasePcmRecorder() = synchronized(micLock) {
        if (_activeMicOwner.value == ActiveMicOwner.LOCAL_PCM_RECORDER) {
            _activeMicOwner.value = ActiveMicOwner.NONE
        }
    }

    override fun notifyTtsSpeaking(speaking: Boolean) = synchronized(micLock) {
        if (speaking) {
            _activeMicOwner.value = ActiveMicOwner.TTS_SPEAKING
        } else if (_activeMicOwner.value == ActiveMicOwner.TTS_SPEAKING) {
            _activeMicOwner.value = ActiveMicOwner.NONE
        }
    }

    override fun canStartTts(): Boolean = synchronized(micLock) {
        val owner = _activeMicOwner.value
        owner == ActiveMicOwner.NONE || owner == ActiveMicOwner.TTS_SPEAKING
    }

    private fun acquireInternal(target: ActiveMicOwner): Result<Unit> {
        val current = _activeMicOwner.value
        if (current == target) return Result.success(Unit)
        if (current != ActiveMicOwner.NONE) {
            return Result.failure(
                IllegalStateException(
                    "Microphone/audio busy (${current.label}); stop it before starting ${target.label}."
                )
            )
        }
        _activeMicOwner.value = target
        return Result.success(Unit)
    }
}
