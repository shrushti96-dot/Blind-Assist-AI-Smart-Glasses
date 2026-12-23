package com.example.blindassistcompanion.data.speech

import android.util.Log
import com.example.blindassistcompanion.BuildConfig
import com.example.blindassistcompanion.data.sarvam.SarvamApiService
import com.example.blindassistcompanion.domain.cloud.CloudGateDecision
import com.example.blindassistcompanion.domain.cloud.CloudGovernancePolicy
import com.example.blindassistcompanion.domain.cloud.CloudOperatingMode
import com.example.blindassistcompanion.domain.cloud.CloudUsageRepository
import com.example.blindassistcompanion.domain.performance.StandaloneDiagnosticLog
import com.example.blindassistcompanion.domain.repository.LocalPcmRecorder
import com.example.blindassistcompanion.domain.repository.NoSpeechTimeoutException
import com.example.blindassistcompanion.domain.repository.WhisperModelManager
import com.example.blindassistcompanion.domain.speech.ActiveMicOwner
import com.example.blindassistcompanion.domain.speech.HybridSpeechResult
import com.example.blindassistcompanion.domain.speech.LanguageDetectionResolver
import com.example.blindassistcompanion.domain.speech.LocalVoiceActivityDetector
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
import retrofit2.HttpException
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
    private val sarvamApiKeyProvider: () -> String,
    private val sarvamProxyConfiguredProvider: () -> Boolean = { false },
    private val cloudUsageRepository: CloudUsageRepository? = null
) : SpeechRecognitionManager {

    @Inject
    constructor(
        whisperEngine: WhisperSpeechRecognitionEngine,
        whisperModelManager: WhisperModelManager,
        localPcmRecorder: LocalPcmRecorder,
        sarvamApi: SarvamApiService,
        networkChecker: NetworkConnectivityChecker,
        nativeEnglishRecognizer: NativeEnglishRecognizer,
        cloudUsageRepository: CloudUsageRepository
    ) : this(
        whisperEngine = whisperEngine,
        whisperModelManager = whisperModelManager,
        localPcmRecorder = localPcmRecorder,
        sarvamApi = sarvamApi,
        networkChecker = networkChecker,
        nativeEnglishRecognizer = nativeEnglishRecognizer,
        sarvamApiKeyProvider = { BuildConfig.SARVAM_API_KEY },
        sarvamProxyConfiguredProvider = {
            BuildConfig.SARVAM_PROXY_URL.isNotBlank() && BuildConfig.SARVAM_PROXY_TOKEN.isNotBlank()
        },
        cloudUsageRepository = cloudUsageRepository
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

    private fun preferredOfflineWhisperVariant(): WhisperModelVariant? {
        if (whisperModelManager?.hasVerifiedModel(WhisperModelVariant.BASE_Q5_1) == true ||
            whisperEngine.loadedVariant.value == WhisperModelVariant.BASE_Q5_1
        ) {
            return WhisperModelVariant.BASE_Q5_1
        }
        if (whisperModelManager?.hasVerifiedModel(WhisperModelVariant.TINY_Q5_1) == true ||
            whisperEngine.loadedVariant.value == WhisperModelVariant.TINY_Q5_1
        ) {
            return WhisperModelVariant.TINY_Q5_1
        }
        return whisperEngine.loadedVariant.value
    }

    override fun evaluateRoute(
        localeTag: String,
        isNativeVerifiedOffline: Boolean
    ): SpeechRouteDecision {
        val lifecycle = whisperEngine.lifecycleState.value
        val whisperReady = lifecycle == WhisperModelLifecycleState.READY ||
            lifecycle == WhisperModelLifecycleState.TRANSCRIBING ||
            preferredOfflineWhisperVariant() != null
        val decision = SpeechEngineRouter.resolveRoute(
            selection = _engineSelection.value,
            localeTag = localeTag,
            isNativeOnDeviceVerifiedForLocale = isNativeVerifiedOffline,
            isWhisperModelReady = whisperReady
        )
        _lastRouteDecision.value = decision
        return decision
    }

    override fun isSpeechProviderReady(locale: SupportedTtsLocale, autoDetectLanguage: Boolean): Boolean {
        val isOnline = refreshConnectivity()
        val operatingMode = cloudUsageRepository?.limits?.value?.operatingMode ?: CloudOperatingMode.LOCAL_FIRST_HYBRID
        val hasSarvamConfigured = (sarvamApiKeyProvider().isNotBlank() || sarvamProxyConfiguredProvider()) && sarvamApi != null
        val canTryOnlineSarvam = isOnline &&
            operatingMode != CloudOperatingMode.LOCAL_ONLY_FREE &&
            hasSarvamConfigured &&
            _engineSelection.value != SpeechEngineSelection.WHISPER_OFFLINE_ONLY
        val hasWhisperModel = preferredOfflineWhisperVariant() != null
        val canTryNativeEnOffline = (locale == SupportedTtsLocale.EN_IN || autoDetectLanguage) &&
            nativeEnglishRecognizer?.isOnDeviceAvailable() == true &&
            _engineSelection.value != SpeechEngineSelection.WHISPER_OFFLINE_ONLY
        return canTryOnlineSarvam || hasWhisperModel || canTryNativeEnOffline
    }

    override suspend fun recognizeSingleUtterance(
        locale: SupportedTtsLocale,
        outputWavFile: File,
        onCaptureStarted: () -> Unit,
        onProcessingStarted: () -> Unit,
        autoDetectLanguage: Boolean
    ): Result<HybridSpeechResult> = withContext(Dispatchers.IO) {
        val recorder = localPcmRecorder
            ?: return@withContext Result.failure(IllegalStateException("Local PCM recorder is unavailable."))

        val isOnline = refreshConnectivity()
        val cloudLimits = cloudUsageRepository?.limits?.value
        val operatingMode = cloudLimits?.operatingMode ?: CloudOperatingMode.LOCAL_FIRST_HYBRID
        val hasSarvamConfigured = (sarvamApiKeyProvider().isNotBlank() || sarvamProxyConfiguredProvider()) && sarvamApi != null
        val canTryOnlineSarvam = isOnline &&
            operatingMode != CloudOperatingMode.LOCAL_ONLY_FREE &&
            hasSarvamConfigured &&
            _engineSelection.value != SpeechEngineSelection.WHISPER_OFFLINE_ONLY

        val hasWhisperModel = preferredOfflineWhisperVariant() != null
        val nativeEnAvailable = nativeEnglishRecognizer?.isOnDeviceAvailable() == true &&
            _engineSelection.value != SpeechEngineSelection.WHISPER_OFFLINE_ONLY
        // Local-first policy: in explicit English mode, always prefer zero-cost Android On-Device EN STT even when online.
        val shouldTryNativeEnFirst = !autoDetectLanguage && locale == SupportedTtsLocale.EN_IN && nativeEnAvailable

        runCatching {
            Log.d(
                TAG,
                "recognizeSingleUtterance auto=$autoDetectLanguage fallback=${locale.tag} online=$isOnline sarvam=$canTryOnlineSarvam nativeEn=$nativeEnAvailable whisper=$hasWhisperModel"
            )
        }

        if (!canTryOnlineSarvam && !hasWhisperModel && !nativeEnAvailable) {
            return@withContext Result.failure(
                OfflineSetupRequiredException(
                    "One-time offline speech setup required. Connect once to download the offline speech model."
                )
            )
        }

        if (shouldTryNativeEnFirst) {
            val nativeLock = acquireMicForNativeStt()
            if (nativeLock.isFailure) {
                return@withContext Result.failure(
                    nativeLock.exceptionOrNull() ?: IllegalStateException("Microphone busy.")
                )
            }
            val nativeResult = try {
                nativeEnglishRecognizer!!.recognizeOnceEnInDetailed(onReadyForSpeech = onCaptureStarted)
            } finally {
                releaseNativeStt()
            }
            if (nativeResult.isSuccess) {
                val res = nativeResult.getOrThrow()
                return@withContext Result.success(
                    HybridSpeechResult(
                        transcript = res.transcript,
                        localeTag = SupportedTtsLocale.EN_IN.tag,
                        engineType = SpeechEngineType.ANDROID_ON_DEVICE,
                        providerLabel = "Android On-Device (EN)",
                        isOnline = false,
                        detectedLanguageCode = "en-IN",
                        detectionConfidence = res.confidence,
                        recognitionLatencyMs = res.latencyMs
                    )
                )
            }
            val nativeErr = nativeResult.exceptionOrNull()
            if (nativeErr is NoSpeechTimeoutException) {
                return@withContext Result.failure(nativeErr)
            }
            runCatching {
                Log.w(TAG, "Android offline EN STT failed; falling back to Whisper/Hybrid: ${nativeErr?.message}")
            }
            if (!hasWhisperModel && !canTryOnlineSarvam) {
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

        val recordingRes = try {
            recorder.recordUtteranceAutoStopWithCallback(
                outputWavFile = outputWavFile,
                onCaptureStarted = onCaptureStarted
            )
        } finally {
            releasePcmRecorder()
        }

        if (recordingRes.isFailure) {
            return@withContext Result.failure(
                recordingRes.exceptionOrNull() ?: IllegalStateException("Failed recording speech.")
            )
        }
        val recording = recordingRes.getOrThrow()
        processRecordedWav(
            outputWavFile = outputWavFile,
            recordingDurationMs = recording.durationMs,
            sampleCount = recording.sampleCount,
            locale = locale,
            autoDetectLanguage = autoDetectLanguage,
            onProcessingStarted = onProcessingStarted
        )
    }

    override suspend fun captureAndRecognizeDuringPlayback(
        locale: SupportedTtsLocale,
        outputWavFile: File,
        isTtsStillSpeaking: () -> Boolean,
        isBluetoothAudioConnected: Boolean,
        onBargeInDetected: () -> Unit,
        onProcessingStarted: () -> Unit,
        autoDetectLanguage: Boolean
    ): Result<HybridSpeechResult?> = withContext(Dispatchers.IO) {
        val recorder = localPcmRecorder ?: return@withContext Result.success(null)
        val lock = acquireMicForBargeInDuringTts()
        if (lock.isFailure) {
            runCatching {
                Log.w("NeuroEdgeBargeTrace", "BARGE_IN_SKIPPED_LOCK owner=${_activeMicOwner.value.label} reason=${lock.exceptionOrNull()?.message}")
            }
            return@withContext Result.success(null)
        }

        val captureRes = try {
            recorder.awaitBargeInOrCaptureWithRingBuffer(
                outputWavFile = outputWavFile,
                isTtsStillSpeaking = isTtsStillSpeaking,
                isBluetoothAudioConnected = isBluetoothAudioConnected,
                onBargeInDetected = onBargeInDetected
            )
        } finally {
            releasePcmRecorder()
        }

        if (captureRes.isFailure) {
            return@withContext Result.failure(captureRes.exceptionOrNull() ?: IllegalStateException("Barge-in capture error"))
        }
        val recording = captureRes.getOrNull() ?: return@withContext Result.success(null)
        val sttStartMonoMs = System.nanoTime() / 1_000_000L
        val recognized = processRecordedWav(
            outputWavFile = outputWavFile,
            recordingDurationMs = recording.durationMs,
            sampleCount = recording.sampleCount,
            locale = locale,
            autoDetectLanguage = autoDetectLanguage,
            onProcessingStarted = onProcessingStarted
        )
        recognized.onSuccess { res ->
            val nowMono = System.nanoTime() / 1_000_000L
            runCatching {
                Log.d(
                    "NeuroEdgeBargeTrace",
                    "STT_COMPLETED t=$nowMono dt=${nowMono - sttStartMonoMs}ms provider=${res.providerLabel} LANGUAGE_DETECTED=${res.localeTag}"
                )
            }
        }
        recognized.map { it }
    }

    private suspend fun processRecordedWav(
        outputWavFile: File,
        recordingDurationMs: Long,
        sampleCount: Int,
        locale: SupportedTtsLocale,
        autoDetectLanguage: Boolean,
        onProcessingStarted: () -> Unit
    ): Result<HybridSpeechResult> = withContext(Dispatchers.IO) {
        val isOnline = refreshConnectivity()
        val cloudLimits = cloudUsageRepository?.limits?.value
        val operatingMode = cloudLimits?.operatingMode ?: CloudOperatingMode.LOCAL_FIRST_HYBRID
        val hasSarvamConfigured = (sarvamApiKeyProvider().isNotBlank() || sarvamProxyConfiguredProvider()) && sarvamApi != null
        val canTryOnlineSarvam = isOnline &&
            operatingMode != CloudOperatingMode.LOCAL_ONLY_FREE &&
            hasSarvamConfigured &&
            _engineSelection.value != SpeechEngineSelection.WHISPER_OFFLINE_ONLY
        val preferredVariant = preferredOfflineWhisperVariant()
        val hasWhisperModel = preferredVariant != null
        val nativeEnAvailable = nativeEnglishRecognizer?.isOnDeviceAvailable() == true &&
            _engineSelection.value != SpeechEngineSelection.WHISPER_OFFLINE_ONLY

        if (sampleCount <= 0 || recordingDurationMs < 250L) {
            cloudUsageRepository?.recordVadSilenceBlocked()
            return@withContext Result.failure(NoSpeechTimeoutException("No speech detected during listening window."))
        }

        // Notify UI/state machine immediately when audio capture ends so PROCESSING state starts right away.
        onProcessingStarted()

        // Local Voice Activity Detection + silence trimming BEFORE Sarvam upload or Whisper decode
        val trimmedWavFile = File(outputWavFile.parentFile ?: outputWavFile.absoluteFile.parentFile, "vad_${outputWavFile.name}")
        val maxUploadMs = (cloudLimits?.maxSingleAudioUploadSeconds ?: 12) * 1000L
        val vadAnalysis = LocalVoiceActivityDetector.analyzeAndTrimWav(
            sourceWavFile = outputWavFile,
            trimmedOutputFile = trimmedWavFile,
            maxTrimmedDurationMs = maxUploadMs
        ).getOrNull()

        if (vadAnalysis != null && !vadAnalysis.hasSpeech) {
            trimmedWavFile.delete()
            cloudUsageRepository?.recordVadSilenceBlocked()
            runCatching { Log.d(TAG, "VAD blocked silent/noisy recording: ${vadAnalysis.reason}") }
            return@withContext Result.failure(NoSpeechTimeoutException("No speech detected during listening window."))
        }

        val cloudAudioFile = vadAnalysis?.trimmedWavFile?.takeIf { it.exists() } ?: outputWavFile
        val billableAudioMs = vadAnalysis?.trimmedDurationMs?.takeIf { it > 0L } ?: recordingDurationMs

        // Step 1 (if online + Sarvam/Proxy configured + budget & dedup allow): try Sarvam STT once (no auto-retry)
        if (canTryOnlineSarvam) {
            val payloadHash = runCatching {
                CloudGovernancePolicy.fingerprintBytes(cloudAudioFile.readBytes(), locale.tag)
            }.getOrDefault("")
            val gateDecision = cloudUsageRepository?.tryBeginSarvamStt(billableAudioMs, payloadHash)
                ?: CloudGateDecision.Allowed

            if (gateDecision is CloudGateDecision.Allowed) {
                val sarvamStart = System.currentTimeMillis()
                val sarvamRes = trySarvamTranscribeDetailed(cloudAudioFile, locale, autoDetectLanguage)
                if (sarvamRes.isSuccess) {
                    trimmedWavFile.delete()
                    cloudUsageRepository?.recordSarvamSuccess(billableAudioMs)
                    val stt = sarvamRes.getOrThrow()
                    val latency = (System.currentTimeMillis() - sarvamStart).coerceAtLeast(1L)
                    val (resolvedLocale, detectedCode) = if (autoDetectLanguage) {
                        LanguageDetectionResolver.resolveUtteranceLocale(
                            transcript = stt.transcript,
                            providerDetectedLanguage = stt.languageCode,
                            previousLocale = locale,
                            providerConfidence = stt.languageProbability
                        )
                    } else {
                        locale to (stt.languageCode ?: locale.tag)
                    }
                    return@withContext Result.success(
                        HybridSpeechResult(
                            transcript = stt.transcript,
                            localeTag = resolvedLocale.tag,
                            engineType = SpeechEngineType.SARVAM_ONLINE,
                            providerLabel = "Sarvam Online (saaras:v4)",
                            isOnline = true,
                            detectedLanguageCode = detectedCode,
                            detectionConfidence = stt.languageProbability,
                            recognitionLatencyMs = latency
                        )
                    )
                } else {
                    val err = sarvamRes.exceptionOrNull()
                    val httpCode = (err as? HttpException)?.code()
                    cloudUsageRepository?.recordSarvamFailure(httpCode, err?.message)
                    runCatching {
                        Log.w(TAG, "Sarvam online STT failed (code=$httpCode); falling back locally.")
                    }
                }
            } else if (gateDecision is CloudGateDecision.Denied) {
                runCatching {
                    Log.i(TAG, "Sarvam skipped by local-first governance: ${gateDecision.reason}")
                }
            }
        }

        // Step 2: Offline Whisper / fallback if Whisper unavailable
        if (!hasWhisperModel) {
            trimmedWavFile.delete()
            if (nativeEnAvailable && autoDetectLanguage) {
                val nativeLock = acquireMicForNativeStt()
                if (nativeLock.isSuccess) {
                    val nativeResult = try {
                        nativeEnglishRecognizer!!.recognizeOnceEnInDetailed()
                    } finally {
                        releaseNativeStt()
                    }
                    if (nativeResult.isSuccess) {
                        val res = nativeResult.getOrThrow()
                        return@withContext Result.success(
                            HybridSpeechResult(
                                transcript = res.transcript,
                                localeTag = SupportedTtsLocale.EN_IN.tag,
                                engineType = SpeechEngineType.ANDROID_ON_DEVICE,
                                providerLabel = "Android On-Device Fallback (EN)",
                                isOnline = false,
                                detectedLanguageCode = "en-IN",
                                detectionConfidence = res.confidence,
                                recognitionLatencyMs = res.latencyMs
                            )
                        )
                    }
                }
            }
            return@withContext Result.failure(
                OfflineSetupRequiredException(
                    "One-time offline speech setup required."
                )
            )
        }

        val ensureRes = whisperEngine.ensureLoaded(preferredVariant ?: WhisperModelVariant.TINY_Q5_1)
        if (ensureRes.isFailure) {
            trimmedWavFile.delete()
            return@withContext Result.failure(
                ensureRes.exceptionOrNull() ?: IllegalStateException("Failed initializing offline Whisper model.")
            )
        }

        val whisperLang = if (autoDetectLanguage) {
            WhisperSpeechLanguage.AUTO
        } else {
            WhisperSpeechLanguage.fromLocaleTag(locale.tag)
        }
        val whisperInputWav = cloudAudioFile.takeIf { it.exists() && it.length() > 44L } ?: outputWavFile
        val whisperRes = try {
            whisperEngine.transcribeWavFile(whisperInputWav, whisperLang)
        } finally {
            trimmedWavFile.delete()
        }
        whisperRes.fold(
            onSuccess = { transcription ->
                val rawDetected = transcription.detectedLanguageCode ?: whisperLang.whisperCode
                if (autoDetectLanguage) {
                    val autoValidated = SpeechTranscriptValidator.validateAutomaticTranscript(transcription.transcript)
                    autoValidated.fold(
                        onSuccess = { cleaned ->
                            val (resolvedLocale, detectedCode) = LanguageDetectionResolver.resolveUtteranceLocale(
                                transcript = cleaned,
                                providerDetectedLanguage = rawDetected,
                                previousLocale = locale
                            )
                            StandaloneDiagnosticLog.log(
                                "STT",
                                "Whisper(${transcription.modelVariant.id}) raw=$rawDetected resolved=${resolvedLocale.tag} latency=${transcription.inferenceLatencyMs}ms len=${cleaned.length}"
                            )
                            runCatching {
                                Log.d(
                                    TAG,
                                    "Whisper Auto [${transcription.modelVariant.id}]: rawLang=$rawDetected -> resolved=${resolvedLocale.tag} latency=${transcription.inferenceLatencyMs}ms len=${cleaned.length}"
                                )
                            }
                            Result.success(
                                HybridSpeechResult(
                                    transcript = cleaned,
                                    localeTag = resolvedLocale.tag,
                                    engineType = SpeechEngineType.WHISPER_OFFLINE,
                                    providerLabel = "Whisper Offline (${transcription.modelVariant.id} -> ${resolvedLocale.tag})",
                                    isOnline = false,
                                    detectedLanguageCode = detectedCode,
                                    detectionConfidence = transcription.detectionConfidence,
                                    recognitionLatencyMs = transcription.inferenceLatencyMs
                                )
                            )
                        },
                        onFailure = { uncertain ->
                            Result.failure(uncertain)
                        }
                    )
                } else {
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
                                    isOnline = false,
                                    detectedLanguageCode = rawDetected,
                                    detectionConfidence = transcription.detectionConfidence,
                                    recognitionLatencyMs = transcription.inferenceLatencyMs
                                )
                            )
                        },
                        onFailure = { uncertain ->
                            val suffix = if (isOnline && !hasSarvamConfigured) {
                                " Sarvam online STT key or proxy URL is not configured."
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
                }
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

    private suspend fun trySarvamTranscribeDetailed(
        wavFile: File,
        locale: SupportedTtsLocale,
        autoDetectLanguage: Boolean
    ): Result<com.example.blindassistcompanion.data.sarvam.SarvamSttResponse> {
        val service = sarvamApi
            ?: return Result.failure(IllegalStateException("Sarvam service unavailable."))
        return try {
            val requestFile = wavFile.asRequestBody("audio/wav".toMediaType())
            val body = MultipartBody.Part.createFormData("file", wavFile.name, requestFile)
            val model = "saaras:v4".toRequestBody("text/plain".toMediaType())
            val targetLangCode = if (autoDetectLanguage) "unknown" else locale.tag
            val languageCode = targetLangCode.toRequestBody("text/plain".toMediaType())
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
                Result.success(response.copy(transcript = text))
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

    private fun acquireMicForBargeInDuringTts(): Result<Unit> = synchronized(micLock) {
        val current = _activeMicOwner.value
        if (current == ActiveMicOwner.NONE ||
            current == ActiveMicOwner.TTS_SPEAKING ||
            current == ActiveMicOwner.LOCAL_PCM_RECORDER
        ) {
            _activeMicOwner.value = ActiveMicOwner.LOCAL_PCM_RECORDER
            Result.success(Unit)
        } else {
            Result.failure(
                IllegalStateException("Microphone busy (${current.label}); cannot start barge-in monitor.")
            )
        }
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
