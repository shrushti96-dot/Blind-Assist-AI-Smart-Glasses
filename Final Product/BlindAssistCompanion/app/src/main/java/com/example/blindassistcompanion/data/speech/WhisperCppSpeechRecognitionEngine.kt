package com.example.blindassistcompanion.data.speech

import android.os.Debug
import com.example.blindassistcompanion.domain.repository.WhisperModelManager
import com.example.blindassistcompanion.domain.speech.SpeechEngineStatus
import com.example.blindassistcompanion.domain.speech.WhisperModelLifecycleState
import com.example.blindassistcompanion.domain.speech.WhisperModelVariant
import com.example.blindassistcompanion.domain.speech.WhisperSpeechLanguage
import com.example.blindassistcompanion.domain.speech.WhisperSpeechRecognitionEngine
import com.example.blindassistcompanion.domain.speech.WhisperTranscriptionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

data class ProcessMemorySnapshot(
    val pssKb: Long?,
    val rssKb: Long?
)

fun interface MemorySampler {
    fun sample(): ProcessMemorySnapshot
}

object AndroidProcessMemorySampler : MemorySampler {
    override fun sample(): ProcessMemorySnapshot {
        val pss = runCatching { Debug.getPss() }.getOrNull()?.takeIf { it > 0L }
        val rss = runCatching {
            File("/proc/self/status")
                .takeIf { it.exists() }
                ?.useLines { lines ->
                    lines.firstOrNull { it.startsWith("VmRSS:") }
                        ?.substringAfter("VmRSS:")
                        ?.trim()
                        ?.substringBefore(" ")
                        ?.toLongOrNull()
                }
        }.getOrNull()
        return ProcessMemorySnapshot(pssKb = pss, rssKb = rss)
    }
}

object WavPcmReader {
    data class DecodedWav(
        val samples: ShortArray,
        val sampleRateHz: Int,
        val channelCount: Int,
        val bitsPerSample: Int
    )

    fun readPcm16MonoWav(file: File): Result<DecodedWav> {
        if (!file.exists() || !file.isFile) {
            return Result.failure(IOException("WAV file not found: ${file.absolutePath}"))
        }
        val bytes = runCatching { file.readBytes() }.getOrElse {
            return Result.failure(it)
        }
        if (bytes.size < 44) {
            return Result.failure(IOException("Invalid WAV file (${bytes.size} bytes < 44 byte header)"))
        }
        val riff = String(bytes, 0, 4, Charsets.US_ASCII)
        val wave = String(bytes, 8, 4, Charsets.US_ASCII)
        if (riff != "RIFF" || wave != "WAVE") {
            return Result.failure(IOException("File is not a RIFF/WAVE recording ($riff/$wave)"))
        }

        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12
        var channels = 0
        var sampleRate = 0
        var bitsPerSample = 0
        var dataStart = -1
        var dataSize = 0

        while (offset + 8 <= bytes.size) {
            val chunkId = String(bytes, offset, 4, Charsets.US_ASCII)
            val chunkSize = buffer.getInt(offset + 4).coerceAtLeast(0)
            val payloadOffset = offset + 8
            if (chunkId == "fmt " && payloadOffset + 16 <= bytes.size) {
                val audioFormat = buffer.getShort(payloadOffset).toInt() and 0xFFFF
                if (audioFormat != 1) {
                    return Result.failure(IOException("Unsupported WAV audio format $audioFormat (expected PCM=1)"))
                }
                channels = buffer.getShort(payloadOffset + 2).toInt() and 0xFFFF
                sampleRate = buffer.getInt(payloadOffset + 4)
                bitsPerSample = buffer.getShort(payloadOffset + 14).toInt() and 0xFFFF
            } else if (chunkId == "data") {
                dataStart = payloadOffset
                dataSize = min(chunkSize, bytes.size - payloadOffset)
                break
            }
            val paddedSize = if (chunkSize % 2 == 1) chunkSize + 1 else chunkSize
            val nextOffset = payloadOffset + paddedSize
            if (nextOffset <= offset) break
            offset = nextOffset
        }

        if (dataStart < 0 || dataSize <= 0) {
            return Result.failure(IOException("WAV file does not contain audio samples"))
        }
        if (channels != 1 || bitsPerSample != 16 || sampleRate != 16_000) {
            return Result.failure(
                IOException("Expected 16 kHz mono 16-bit PCM WAV, got ${sampleRate} Hz, ${channels}ch, ${bitsPerSample}-bit")
            )
        }

        val sampleCount = dataSize / 2
        val shorts = ShortArray(sampleCount)
        buffer.position(dataStart)
        buffer.asShortBuffer().get(shorts)
        return Result.success(
            DecodedWav(
                samples = shorts,
                sampleRateHz = sampleRate,
                channelCount = channels,
                bitsPerSample = bitsPerSample
            )
        )
    }
}

@Singleton
class WhisperCppSpeechRecognitionEngine constructor(
    private val modelManager: WhisperModelManager,
    private val nativeApi: WhisperNativeApi = WhisperNativeBridge,
    private val memorySampler: MemorySampler = AndroidProcessMemorySampler,
    private val threadCount: Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
) : WhisperSpeechRecognitionEngine {

    @Inject
    constructor(modelManager: WhisperModelManager) : this(
        modelManager = modelManager,
        nativeApi = WhisperNativeBridge,
        memorySampler = AndroidProcessMemorySampler,
        threadCount = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
    )

    override val engineName: String = "whisper.cpp v1.9.6 (Offline)"

    private val engineMutex = Mutex()
    @Volatile
    private var nativeHandle: Long = 0L
    @Volatile
    private var hasSucceededInferenceForLoadedContext: Boolean = false

    private val _status = MutableStateFlow(SpeechEngineStatus.INITIALIZING)
    override val status: StateFlow<SpeechEngineStatus> = _status.asStateFlow()

    override val statusDescription: String
        get() = when {
            nativeHandle == 0L -> "Whisper model not loaded yet."
            !hasSucceededInferenceForLoadedContext ->
                "Model loaded (${loadedVariant.value?.displayName ?: "unknown"}); run real transcription to verify."
            else ->
                "Operational (${loadedVariant.value?.displayName ?: "unknown"} verified offline)."
        }

    private val _lifecycleState = MutableStateFlow(WhisperModelLifecycleState.NOT_DOWNLOADED)
    override val lifecycleState: StateFlow<WhisperModelLifecycleState> = _lifecycleState.asStateFlow()

    private val _loadedVariant = MutableStateFlow<WhisperModelVariant?>(null)
    override val loadedVariant: StateFlow<WhisperModelVariant?> = _loadedVariant.asStateFlow()

    private val _lastResult = MutableStateFlow<WhisperTranscriptionResult?>(null)
    override val lastResult: StateFlow<WhisperTranscriptionResult?> = _lastResult.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    override val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _isTranscribing = MutableStateFlow(false)
    override val isTranscribing: StateFlow<Boolean> = _isTranscribing.asStateFlow()

    private val _nativeSystemInfo = MutableStateFlow("")
    override val nativeSystemInfo: StateFlow<String> = _nativeSystemInfo.asStateFlow()

    override suspend fun ensureLoaded(variant: WhisperModelVariant): Result<Long> {
        if (nativeHandle != 0L && _loadedVariant.value == variant) {
            val cachedInit = modelManager.modelState.value.initLatencyMs ?: 0L
            return Result.success(cachedInit)
        }
        if (modelManager.modelState.value.selectedVariant != variant) {
            modelManager.selectVariant(variant)
        }
        return loadSelectedModel()
    }

    override suspend fun loadSelectedModel(): Result<Long> = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            val selected = modelManager.modelState.value.selectedVariant
            if (nativeHandle != 0L && _loadedVariant.value == selected) {
                val existingLatency = modelManager.modelState.value.initLatencyMs ?: 0L
                return@withContext Result.success(existingLatency)
            }

            val verifyResult = modelManager.verifyModelFile(selected)
            if (verifyResult.isFailure) {
                val err = verifyResult.exceptionOrNull()
                    ?: IOException("Selected Whisper model failed verification")
                _lastError.value = err.message
                _status.value = SpeechEngineStatus.ERROR
                _lifecycleState.value = WhisperModelLifecycleState.ERROR
                modelManager.reportModelError(err.message ?: "Model verification failed")
                return@withContext Result.failure(err)
            }

            val modelFile = verifyResult.getOrThrow()

            // Unload previous context before allocating a new model to protect 8 GB RAM budget.
            releaseNativeHandleInternal()

            modelManager.reportModelLoading(selected)
            _lifecycleState.value = WhisperModelLifecycleState.LOADING
            _status.value = SpeechEngineStatus.INITIALIZING
            _lastError.value = null

            val ensureNative = nativeApi.ensureLoaded()
            if (ensureNative.isFailure) {
                val err = ensureNative.exceptionOrNull()
                    ?: IllegalStateException("Failed to load libneuroedge_whisper.so")
                _lastError.value = err.message
                _status.value = SpeechEngineStatus.ERROR
                _lifecycleState.value = WhisperModelLifecycleState.ERROR
                modelManager.reportModelError(err.message ?: "Native library load failed")
                return@withContext Result.failure(err)
            }

            _nativeSystemInfo.value = nativeApi.getSystemInfo()

            val startNs = System.nanoTime()
            val handle = nativeApi.initFromFile(modelFile.absolutePath)
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)

            if (handle == 0L) {
                val err = IllegalStateException(
                    "whisper_init_from_file failed for ${modelFile.name}"
                )
                _lastError.value = err.message
                _status.value = SpeechEngineStatus.ERROR
                _lifecycleState.value = WhisperModelLifecycleState.ERROR
                modelManager.reportModelError(err.message ?: "Model init failed")
                return@withContext Result.failure(err)
            }

            nativeHandle = handle
            hasSucceededInferenceForLoadedContext = false
            _loadedVariant.value = selected
            _lifecycleState.value = WhisperModelLifecycleState.READY
            // Keep SpeechEngineStatus as INITIALIZING until first real inference succeeds.
            _status.value = SpeechEngineStatus.INITIALIZING
            modelManager.reportModelReady(selected, elapsedMs)
            Result.success(elapsedMs)
        }
    }

    override fun unloadModel() {
        val handle = nativeHandle
        if (handle != 0L) {
            nativeApi.cancel(handle)
        }
        releaseNativeHandleInternal()
        hasSucceededInferenceForLoadedContext = false
        _loadedVariant.value = null
        _isTranscribing.value = false
        _lastResult.value = null
        _lastError.value = null
        _status.value = SpeechEngineStatus.INITIALIZING
        _lifecycleState.value = modelManager.modelState.value.lifecycleState
        modelManager.reportModelUnloaded()
    }

    override fun clearLastResult() {
        _lastResult.value = null
        _lastError.value = null
    }

    override fun cancelTranscription() {
        val handle = nativeHandle
        if (handle != 0L) {
            nativeApi.cancel(handle)
        }
    }

    override suspend fun transcribeWavFile(
        wavFile: File,
        language: WhisperSpeechLanguage
    ): Result<WhisperTranscriptionResult> = withContext(Dispatchers.IO) {
        val decoded = WavPcmReader.readPcm16MonoWav(wavFile)
        if (decoded.isFailure) {
            val err = decoded.exceptionOrNull() ?: IOException("Failed to read WAV file")
            _lastError.value = err.message
            return@withContext Result.failure(err)
        }
        val wav = decoded.getOrThrow()
        transcribePcm16(wav.samples, wav.sampleRateHz, language)
    }

    override suspend fun transcribePcm16(samples: ShortArray, sampleRateHz: Int): Result<String> {
        return transcribePcm16(samples, sampleRateHz, WhisperSpeechLanguage.EN)
            .map { it.transcript }
    }

    override suspend fun transcribePcm16(
        samples: ShortArray,
        sampleRateHz: Int,
        language: WhisperSpeechLanguage
    ): Result<WhisperTranscriptionResult> = withContext(Dispatchers.IO) {
        if (sampleRateHz != 16_000) {
            val err = IllegalArgumentException("Whisper expects 16000 Hz PCM input, got $sampleRateHz Hz")
            _lastError.value = err.message
            return@withContext Result.failure(err)
        }
        if (samples.isEmpty()) {
            val err = IllegalArgumentException("Audio recording is empty")
            _lastError.value = err.message
            return@withContext Result.failure(err)
        }

        engineMutex.withLock {
            val handle = nativeHandle
            val variant = _loadedVariant.value
            if (handle == 0L || variant == null) {
                val err = IllegalStateException("Whisper model is not loaded. Download and load a model first.")
                _lastError.value = err.message
                _lifecycleState.value = modelManager.modelState.value.lifecycleState
                return@withContext Result.failure(err)
            }

            val floatSamples = FloatArray(samples.size) { idx ->
                (samples[idx] / 32768.0f).coerceIn(-1.0f, 1.0f)
            }
            val audioDurationMs = ((samples.size * 1000L) / sampleRateHz).coerceAtLeast(1L)
            val isCold = !hasSucceededInferenceForLoadedContext

            _isTranscribing.value = true
            _lastResult.value = null
            _lastError.value = null
            _lifecycleState.value = WhisperModelLifecycleState.TRANSCRIBING
            modelManager.reportModelTranscribing(variant)

            val startNs = System.nanoTime()
            val outcome = nativeApi.transcribePcm(
                handlePtr = handle,
                pcmSamples = floatSamples,
                languageCode = language.whisperCode,
                numThreads = threadCount
            )
            val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            val mem = memorySampler.sample()

            _isTranscribing.value = false

            when (outcome) {
                is NativeTranscribeOutcome.Success -> {
                    val rtf = latencyMs.toDouble() / audioDurationMs.toDouble()
                    val result = WhisperTranscriptionResult(
                        transcript = outcome.text,
                        languageCode = outcome.detectedLanguageCode ?: language.whisperCode,
                        modelVariant = variant,
                        audioDurationMs = audioDurationMs,
                        inferenceLatencyMs = latencyMs,
                        realTimeFactor = rtf,
                        isColdRun = isCold,
                        processPssKb = mem.pssKb,
                        processRssKb = mem.rssKb,
                        detectedLanguageCode = outcome.detectedLanguageCode ?: language.whisperCode,
                        detectionConfidence = null
                    )
                    hasSucceededInferenceForLoadedContext = true
                    _lastResult.value = result
                    _status.value = SpeechEngineStatus.READY
                    _lifecycleState.value = WhisperModelLifecycleState.READY
                    val initLatency = modelManager.modelState.value.initLatencyMs ?: 0L
                    modelManager.reportModelReady(variant, initLatency)
                    Result.success(result)
                }

                is NativeTranscribeOutcome.Cancelled -> {
                    _lastError.value = outcome.reason
                    _lifecycleState.value = WhisperModelLifecycleState.READY
                    val initLatency = modelManager.modelState.value.initLatencyMs ?: 0L
                    modelManager.reportModelReady(variant, initLatency)
                    Result.failure(InterruptedException(outcome.reason))
                }

                is NativeTranscribeOutcome.Busy -> {
                    _lastError.value = outcome.reason
                    _lifecycleState.value = WhisperModelLifecycleState.READY
                    val initLatency = modelManager.modelState.value.initLatencyMs ?: 0L
                    modelManager.reportModelReady(variant, initLatency)
                    Result.failure(IllegalStateException(outcome.reason))
                }

                is NativeTranscribeOutcome.Failure -> {
                    _lastError.value = outcome.reason
                    _status.value = SpeechEngineStatus.ERROR
                    _lifecycleState.value = WhisperModelLifecycleState.ERROR
                    modelManager.reportModelError(outcome.reason)
                    Result.failure(RuntimeException(outcome.reason))
                }
            }
        }
    }

    private fun releaseNativeHandleInternal() {
        val current = nativeHandle
        nativeHandle = 0L
        if (current != 0L) {
            nativeApi.free(current)
        }
    }
}
