package com.example.blindassistcompanion.domain.repository

import com.example.blindassistcompanion.domain.speech.PcmRecorderState
import com.example.blindassistcompanion.domain.speech.PcmRecordingResult
import kotlinx.coroutines.flow.StateFlow
import java.io.File

class NoSpeechTimeoutException(message: String) : IllegalStateException(message)

interface LocalPcmRecorder {
    val state: StateFlow<PcmRecorderState>
    val lastRecording: StateFlow<PcmRecordingResult?>
    val lastError: StateFlow<String?>
    val isAudioFocusHeld: StateFlow<Boolean>
    val isPlayingBack: StateFlow<Boolean>

    fun startRecording(outputWavFile: File): Result<Unit>
    fun stopRecording(): Result<PcmRecordingResult>
    suspend fun recordUtteranceAutoStop(
        outputWavFile: File,
        maxDurationMs: Long = 14_000L,
        silenceTimeoutMs: Long = 1_350L,
        noSpeechTimeoutMs: Long = 6_000L
    ): Result<PcmRecordingResult> {
        val started = startRecording(outputWavFile)
        if (started.isFailure) return Result.failure(started.exceptionOrNull()!!)
        return stopRecording()
    }
    suspend fun recordUtteranceAutoStopWithCallback(
        outputWavFile: File,
        maxDurationMs: Long = 14_000L,
        silenceTimeoutMs: Long = 1_350L,
        noSpeechTimeoutMs: Long = 6_000L,
        onCaptureStarted: () -> Unit = {}
    ): Result<PcmRecordingResult> {
        onCaptureStarted()
        return recordUtteranceAutoStop(outputWavFile, maxDurationMs, silenceTimeoutMs, noSpeechTimeoutMs)
    }

    /**
     * Monitors a single AudioRecord with a circular pre-roll ring buffer while TTS is playing.
     * Returns null if TTS finishes normally without interruption, or a PcmRecordingResult if
     * user speech triggers barge-in and completes an utterance seamlessly.
     */
    suspend fun awaitBargeInOrCaptureWithRingBuffer(
        outputWavFile: File,
        isTtsStillSpeaking: () -> Boolean,
        isBluetoothAudioConnected: Boolean,
        maxDurationMs: Long = 14_000L,
        silenceTimeoutMs: Long = 1_350L,
        onBargeInDetected: () -> Unit
    ): Result<PcmRecordingResult?> = Result.success(null)

    fun lastBargeInLatencyMs(): Long? = null
    fun playLastRecording(): Result<Unit>
    fun stopPlayback()
    fun release()
}
