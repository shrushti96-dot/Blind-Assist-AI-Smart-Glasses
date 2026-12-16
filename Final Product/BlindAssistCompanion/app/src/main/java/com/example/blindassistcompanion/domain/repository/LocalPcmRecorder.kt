package com.example.blindassistcompanion.domain.repository

import com.example.blindassistcompanion.domain.speech.PcmRecorderState
import com.example.blindassistcompanion.domain.speech.PcmRecordingResult
import kotlinx.coroutines.flow.StateFlow
import java.io.File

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
        maxDurationMs: Long = 10_000L,
        silenceTimeoutMs: Long = 1_300L,
        noSpeechTimeoutMs: Long = 4_500L
    ): Result<PcmRecordingResult> {
        val started = startRecording(outputWavFile)
        if (started.isFailure) return Result.failure(started.exceptionOrNull()!!)
        return stopRecording()
    }
    fun playLastRecording(): Result<Unit>
    fun stopPlayback()
    fun release()
}
