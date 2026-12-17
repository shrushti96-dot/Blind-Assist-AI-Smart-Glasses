package com.example.blindassistcompanion.data.speech

import java.nio.charset.StandardCharsets

enum class NativeTranscribeStatus(val code: Byte) {
    OK(0),
    CANCELLED(1),
    BUSY(2),
    ERROR(3);

    companion object {
        fun fromByte(value: Byte): NativeTranscribeStatus {
            return entries.firstOrNull { it.code == value } ?: ERROR
        }
    }
}

sealed interface NativeTranscribeOutcome {
    data class Success(
        val text: String,
        val detectedLanguageCode: String? = null
    ) : NativeTranscribeOutcome
    data class Cancelled(val reason: String) : NativeTranscribeOutcome
    data class Busy(val reason: String) : NativeTranscribeOutcome
    data class Failure(val reason: String) : NativeTranscribeOutcome
}

interface WhisperNativeApi {
    fun ensureLoaded(): Result<Unit>
    fun initFromFile(modelPath: String): Long
    fun free(handlePtr: Long)
    fun cancel(handlePtr: Long)
    fun transcribePcm(
        handlePtr: Long,
        pcmSamples: FloatArray,
        languageCode: String,
        numThreads: Int
    ): NativeTranscribeOutcome
    fun getSystemInfo(): String
}

object WhisperNativeBridge : WhisperNativeApi {
    private val loadLock = Any()
    @Volatile
    private var loadAttempted = false
    @Volatile
    private var loadError: Throwable? = null

    override fun ensureLoaded(): Result<Unit> {
        if (loadAttempted) {
            return loadError?.let { Result.failure(it) } ?: Result.success(Unit)
        }
        synchronized(loadLock) {
            if (!loadAttempted) {
                try {
                    System.loadLibrary("neuroedge_whisper")
                    loadError = null
                } catch (t: Throwable) {
                    loadError = t
                } finally {
                    loadAttempted = true
                }
            }
        }
        return loadError?.let { Result.failure(it) } ?: Result.success(Unit)
    }

    override fun initFromFile(modelPath: String): Long {
        if (ensureLoaded().isFailure) return 0L
        return nativeInitFromFile(modelPath)
    }

    override fun free(handlePtr: Long) {
        if (handlePtr == 0L || ensureLoaded().isFailure) return
        nativeFree(handlePtr)
    }

    override fun cancel(handlePtr: Long) {
        if (handlePtr == 0L || ensureLoaded().isFailure) return
        nativeCancel(handlePtr)
    }

    override fun transcribePcm(
        handlePtr: Long,
        pcmSamples: FloatArray,
        languageCode: String,
        numThreads: Int
    ): NativeTranscribeOutcome {
        val loaded = ensureLoaded()
        if (loaded.isFailure) {
            return NativeTranscribeOutcome.Failure(
                loaded.exceptionOrNull()?.message ?: "libneuroedge_whisper.so failed to load"
            )
        }
        val raw = nativeTranscribePcmWithMeta(handlePtr, pcmSamples, languageCode, numThreads)
        return decodeMetaOutcome(raw)
    }

    override fun getSystemInfo(): String {
        if (ensureLoaded().isFailure) {
            return "Native library unavailable: ${loadError?.message ?: "not loaded"}"
        }
        val bytes = nativeGetSystemInfo()
        return if (bytes.isEmpty()) "" else String(bytes, StandardCharsets.UTF_8).trim()
    }

    fun decodeOutcome(raw: ByteArray): NativeTranscribeOutcome {
        if (raw.isEmpty()) {
            return NativeTranscribeOutcome.Failure("Empty response from Whisper JNI bridge")
        }
        val status = NativeTranscribeStatus.fromByte(raw[0])
        val payload = if (raw.size > 1) {
            String(raw, 1, raw.size - 1, StandardCharsets.UTF_8).trim()
        } else {
            ""
        }
        return when (status) {
            NativeTranscribeStatus.OK -> NativeTranscribeOutcome.Success(payload)
            NativeTranscribeStatus.CANCELLED -> NativeTranscribeOutcome.Cancelled(
                payload.ifBlank { "Whisper transcription cancelled" }
            )
            NativeTranscribeStatus.BUSY -> NativeTranscribeOutcome.Busy(
                payload.ifBlank { "Whisper engine is busy" }
            )
            NativeTranscribeStatus.ERROR -> NativeTranscribeOutcome.Failure(
                payload.ifBlank { "Unknown native Whisper error" }
            )
        }
    }

    fun decodeMetaOutcome(raw: ByteArray): NativeTranscribeOutcome {
        if (raw.size < 2) {
            return decodeOutcome(raw)
        }
        val status = NativeTranscribeStatus.fromByte(raw[0])
        val langLen = (raw[1].toInt() and 0xFF).coerceAtMost(raw.size - 2)
        val langCode = if (langLen > 0) {
            String(raw, 2, langLen, StandardCharsets.UTF_8).trim().ifBlank { null }
        } else {
            null
        }
        val textOffset = 2 + langLen
        val payload = if (raw.size > textOffset) {
            String(raw, textOffset, raw.size - textOffset, StandardCharsets.UTF_8).trim()
        } else {
            ""
        }
        return when (status) {
            NativeTranscribeStatus.OK -> NativeTranscribeOutcome.Success(payload, detectedLanguageCode = langCode)
            NativeTranscribeStatus.CANCELLED -> NativeTranscribeOutcome.Cancelled(
                payload.ifBlank { "Whisper transcription cancelled" }
            )
            NativeTranscribeStatus.BUSY -> NativeTranscribeOutcome.Busy(
                payload.ifBlank { "Whisper engine is busy" }
            )
            NativeTranscribeStatus.ERROR -> NativeTranscribeOutcome.Failure(
                payload.ifBlank { "Unknown native Whisper error" }
            )
        }
    }

    private external fun nativeInitFromFile(modelPath: String): Long
    private external fun nativeFree(handlePtr: Long)
    private external fun nativeCancel(handlePtr: Long)
    private external fun nativeTranscribePcm(
        handlePtr: Long,
        pcmSamples: FloatArray,
        languageCode: String,
        numThreads: Int
    ): ByteArray
    private external fun nativeTranscribePcmWithMeta(
        handlePtr: Long,
        pcmSamples: FloatArray,
        languageCode: String,
        numThreads: Int
    ): ByteArray
    private external fun nativeGetSystemInfo(): ByteArray
}
