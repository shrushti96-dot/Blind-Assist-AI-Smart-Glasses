package com.example.blindassistcompanion.data.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.blindassistcompanion.domain.repository.LocalPcmRecorder
import com.example.blindassistcompanion.domain.repository.NoSpeechTimeoutException
import com.example.blindassistcompanion.domain.speech.PcmRecorderState
import com.example.blindassistcompanion.domain.speech.PcmRecordingResult
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.sqrt

object WavHeaderUtil {
    const val HEADER_SIZE = 44

    fun buildWavHeader(
        pcmDataSizeBytes: Long,
        sampleRateHz: Int = 16_000,
        channelCount: Int = 1,
        bitsPerSample: Int = 16
    ): ByteArray {
        val totalDataLen = pcmDataSizeBytes + 36L
        val byteRate = sampleRateHz.toLong() * channelCount * bitsPerSample / 8L
        val blockAlign = (channelCount * bitsPerSample / 8).toShort()

        val buffer = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
        buffer.putInt(totalDataLen.toInt())
        buffer.put("WAVE".toByteArray(Charsets.US_ASCII))
        buffer.put("fmt ".toByteArray(Charsets.US_ASCII))
        buffer.putInt(16) // Subchunk1Size for PCM
        buffer.putShort(1.toShort()) // AudioFormat = 1 (PCM)
        buffer.putShort(channelCount.toShort())
        buffer.putInt(sampleRateHz)
        buffer.putInt(byteRate.toInt())
        buffer.putShort(blockAlign)
        buffer.putShort(bitsPerSample.toShort())
        buffer.put("data".toByteArray(Charsets.US_ASCII))
        buffer.putInt(pcmDataSizeBytes.toInt())
        return buffer.array()
    }
}

/**
 * Foreground-scoped 16 kHz mono 16-bit PCM recorder using Android AudioRecord.
 * Captures raw PCM audio into a WAV file without relying on Google Speech Services.
 * Enforces explicit RECORD_AUDIO permission checks, transient AudioFocus, and lifecycle cleanup.
 */
@Singleton
class AndroidLocalPcmRecorder @Inject constructor(
    @ApplicationContext private val context: Context
) : LocalPcmRecorder {

    companion object {
        const val SAMPLE_RATE_HZ = 16_000
        const val CHANNEL_COUNT = 1
        const val BITS_PER_SAMPLE = 16
        private const val FRAME_SHORTS = 320 // 20 ms per AudioRecord read for crisp endpointing
        private const val SPEECH_ONSET_RMS = 200.0
        private const val SILENCE_THRESHOLD_RMS = 135.0
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(PcmRecorderState.IDLE)
    override val state: StateFlow<PcmRecorderState> = _state.asStateFlow()

    private val _lastRecording = MutableStateFlow<PcmRecordingResult?>(null)
    override val lastRecording: StateFlow<PcmRecordingResult?> = _lastRecording.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    override val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _isAudioFocusHeld = MutableStateFlow(false)
    override val isAudioFocusHeld: StateFlow<Boolean> = _isAudioFocusHeld.asStateFlow()

    private val _isPlayingBack = MutableStateFlow(false)
    override val isPlayingBack: StateFlow<Boolean> = _isPlayingBack.asStateFlow()

    private var audioRecord: AudioRecord? = null
    private var acousticEchoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var mediaPlayer: MediaPlayer? = null
    private var recordingJob: Job? = null
    private var activeOutputFile: File? = null
    private var activeFocusRequest: AudioFocusRequest? = null
    private var bytesWritten: Long = 0L
    private var peakAmplitude: Int = 0
    private var startTimeMs: Long = 0L
    @Volatile
    private var lastBargeInLatencyMs: Long? = null

    override fun lastBargeInLatencyMs(): Long? = lastBargeInLatencyMs
    @Volatile
    private var latestChunkRms: Double = 0.0
    @Volatile
    private var latestChunkPeak: Int = 0
    @Volatile
    private var speechDetectedInSession: Boolean = false
    @Volatile
    private var speechStartedEpochMs: Long = 0L
    @Volatile
    private var lastVoiceEpochMs: Long = 0L
    @Volatile
    private var firstAudioFrameRead: Boolean = false

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        if (focusChange == AudioManager.AUDIOFOCUS_LOSS ||
            focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
        ) {
            if (_state.value == PcmRecorderState.RECORDING) {
                _lastError.value = "Audio focus lost (code=$focusChange); stopped PCM capture."
                stopRecording()
            }
        }
    }

    override fun startRecording(outputWavFile: File): Result<Unit> {
        stopPlayback()
        if (_state.value == PcmRecorderState.RECORDING) {
            return Result.failure(IllegalStateException("PCM recording is already in progress."))
        }

        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) {
            val msg = "RECORD_AUDIO permission denied."
            _lastError.value = msg
            _state.value = PcmRecorderState.ERROR
            return Result.failure(SecurityException(msg))
        }

        val minBufferBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBufferBytes <= 0) {
            val msg = "AudioRecord unavailable for 16kHz mono PCM (size=$minBufferBytes)."
            _lastError.value = msg
            _state.value = PcmRecorderState.ERROR
            return Result.failure(IllegalStateException(msg))
        }

        if (!requestTransientAudioFocus()) {
            Log.w("NeuroEdgePcm", "AudioFocus not immediately granted; continuing foreground VOICE_RECOGNITION capture.")
        }

        val bufferSizeBytes = maxOf(minBufferBytes * 2, SAMPLE_RATE_HZ * 2 / 5) // >= 200ms buffer
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSizeBytes
            )
        } catch (e: SecurityException) {
            abandonAudioFocus()
            val msg = "SecurityException creating AudioRecord: ${e.localizedMessage}"
            _lastError.value = msg
            _state.value = PcmRecorderState.ERROR
            return Result.failure(e)
        } catch (e: Exception) {
            abandonAudioFocus()
            val msg = "Failed to initialize AudioRecord: ${e.localizedMessage}"
            _lastError.value = msg
            _state.value = PcmRecorderState.ERROR
            return Result.failure(e)
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            abandonAudioFocus()
            val msg = "AudioRecord failed to initialize."
            _lastError.value = msg
            _state.value = PcmRecorderState.ERROR
            return Result.failure(IllegalStateException(msg))
        }

        return try {
            outputWavFile.parentFile?.mkdirs()
            FileOutputStream(outputWavFile).use { fos ->
                fos.write(WavHeaderUtil.buildWavHeader(0L, SAMPLE_RATE_HZ, CHANNEL_COUNT, BITS_PER_SAMPLE))
            }

            bytesWritten = 0L
            peakAmplitude = 0
            latestChunkRms = 0.0
            latestChunkPeak = 0
            speechDetectedInSession = false
            speechStartedEpochMs = 0L
            lastVoiceEpochMs = 0L
            firstAudioFrameRead = false
            startTimeMs = System.currentTimeMillis()
            activeOutputFile = outputWavFile
            audioRecord = recorder
            _lastError.value = null

            recorder.startRecording()
            attachAudioEffects(recorder.audioSessionId)
            _state.value = PcmRecorderState.RECORDING

            recordingJob = ioScope.launch {
                val shortBuf = ShortArray(FRAME_SHORTS)
                val byteBuf = ByteArray(FRAME_SHORTS * 2)
                var noiseFloorSum = 0.0
                var noiseSamples = 0
                var boundedNoiseFloor = 100.0
                var consecutiveVoiceFrames = 0

                FileOutputStream(outputWavFile, true).use { fos ->
                    while (isActive && _state.value == PcmRecorderState.RECORDING) {
                        val readSamples = recorder.read(shortBuf, 0, shortBuf.size)
                        if (readSamples > 0) {
                            firstAudioFrameRead = true
                            val now = System.currentTimeMillis()
                            var outIdx = 0
                            var sumSq = 0.0
                            var framePeak = 0
                            for (i in 0 until readSamples) {
                                val sample = shortBuf[i]
                                val sInt = sample.toInt()
                                val amp = abs(sInt)
                                if (amp > framePeak) framePeak = amp
                                if (amp > peakAmplitude) {
                                    peakAmplitude = amp
                                }
                                sumSq += sInt.toDouble() * sInt.toDouble()
                                byteBuf[outIdx++] = (sInt and 0xFF).toByte()
                                byteBuf[outIdx++] = ((sInt shr 8) and 0xFF).toByte()
                            }
                            val frameRms = sqrt(sumSq / readSamples.toDouble())
                            latestChunkRms = frameRms
                            latestChunkPeak = framePeak

                            // Calibrate bounded room floor during first 140 ms (excluding speech spikes).
                            val elapsedSinceStart = now - startTimeMs
                            if (elapsedSinceStart <= 140L && frameRms > 0.0 && frameRms < 450.0) {
                                noiseFloorSum += frameRms
                                noiseSamples++
                                boundedNoiseFloor = (noiseFloorSum / noiseSamples.toDouble()).coerceIn(55.0, 260.0)
                            }
                            val onsetRms = maxOf(SPEECH_ONSET_RMS, boundedNoiseFloor * 2.1)
                            val activeVoice = frameRms >= onsetRms || framePeak >= 750
                            if (activeVoice) {
                                consecutiveVoiceFrames++
                                val strongVoice = frameRms >= maxOf(onsetRms * 1.6, 380.0)
                                if (consecutiveVoiceFrames >= 4 || (consecutiveVoiceFrames >= 2 && strongVoice)) {
                                    if (!speechDetectedInSession) {
                                        speechDetectedInSession = true
                                        speechStartedEpochMs = now
                                        Log.d(
                                            "NeuroEdgePcm",
                                            "Voice onset detected at ${elapsedSinceStart}ms (rms=${frameRms.toInt()}, peak=$framePeak, thr=${onsetRms.toInt()})"
                                        )
                                    }
                                    lastVoiceEpochMs = now
                                }
                            } else {
                                consecutiveVoiceFrames = 0
                            }

                            fos.write(byteBuf, 0, readSamples * 2)
                            bytesWritten += (readSamples * 2).toLong()
                        } else if (readSamples < 0) {
                            _lastError.value = "AudioRecord read error: $readSamples"
                            break
                        }
                    }
                    fos.flush()
                }
            }
            Result.success(Unit)
        } catch (e: Exception) {
            recorder.release()
            audioRecord = null
            abandonAudioFocus()
            val msg = "Failed starting PCM recording: ${e.localizedMessage}"
            _lastError.value = msg
            _state.value = PcmRecorderState.ERROR
            Result.failure(e)
        }
    }

    override fun stopRecording(): Result<PcmRecordingResult> {
        val currentRecorder = audioRecord
        val file = activeOutputFile
        if (currentRecorder == null || file == null) {
            abandonAudioFocus()
            return Result.failure(IllegalStateException("No active PCM recording to stop."))
        }

        _state.value = PcmRecorderState.IDLE
        try {
            currentRecorder.stop()
        } catch (_: Exception) {
        }
        try {
            recordingJob?.cancel()
        } catch (_: Exception) {
        }
        recordingJob = null
        releaseAudioEffects()
        currentRecorder.release()
        audioRecord = null
        abandonAudioFocus()

        return try {
            val actualPcmBytes = maxOf(0L, file.length() - WavHeaderUtil.HEADER_SIZE)
            RandomAccessFile(file, "rw").use { raf ->
                raf.seek(0L)
                raf.write(WavHeaderUtil.buildWavHeader(actualPcmBytes, SAMPLE_RATE_HZ, CHANNEL_COUNT, BITS_PER_SAMPLE))
            }
            val sampleCount = (actualPcmBytes / 2L).toInt()
            val durationMs = ((sampleCount.toDouble() / SAMPLE_RATE_HZ) * 1000.0).toLong()
            val result = PcmRecordingResult(
                filePath = file.absolutePath,
                sampleRateHz = SAMPLE_RATE_HZ,
                channelCount = CHANNEL_COUNT,
                bitsPerSample = BITS_PER_SAMPLE,
                durationMs = durationMs,
                sampleCount = sampleCount,
                peakAmplitude = peakAmplitude
            )
            _lastRecording.value = result
            _state.value = PcmRecorderState.SAVED
            Result.success(result)
        } catch (e: Exception) {
            val msg = "Failed finalizing WAV file: ${e.localizedMessage}"
            _lastError.value = msg
            _state.value = PcmRecorderState.ERROR
            Result.failure(e)
        }
    }

    override suspend fun recordUtteranceAutoStop(
        outputWavFile: File,
        maxDurationMs: Long,
        silenceTimeoutMs: Long,
        noSpeechTimeoutMs: Long
    ): Result<PcmRecordingResult> = recordUtteranceAutoStopWithCallback(
        outputWavFile = outputWavFile,
        maxDurationMs = maxDurationMs,
        silenceTimeoutMs = silenceTimeoutMs,
        noSpeechTimeoutMs = noSpeechTimeoutMs,
        onCaptureStarted = {}
    )

    override suspend fun recordUtteranceAutoStopWithCallback(
        outputWavFile: File,
        maxDurationMs: Long,
        silenceTimeoutMs: Long,
        noSpeechTimeoutMs: Long,
        onCaptureStarted: () -> Unit
    ): Result<PcmRecordingResult> = withContext(Dispatchers.IO) {
        val started = startRecording(outputWavFile)
        if (started.isFailure) {
            return@withContext Result.failure(
                started.exceptionOrNull() ?: IllegalStateException("Failed to start PCM capture")
            )
        }

        // Wait briefly (up to 300ms) for first live AudioRecord frame before announcing LISTENING.
        var confirmWaitMs = 0L
        while (!firstAudioFrameRead && _state.value == PcmRecorderState.RECORDING && confirmWaitMs < 300L) {
            delay(20L)
            confirmWaitMs += 20L
        }
        onCaptureStarted()

        try {
            val pollMs = 40L
            var elapsedMs = 0L

            while (_state.value == PcmRecorderState.RECORDING && elapsedMs < maxDurationMs) {
                delay(pollMs)
                elapsedMs += pollMs
                val now = System.currentTimeMillis()

                if (speechDetectedInSession) {
                    val spokenDurationMs = (now - speechStartedEpochMs).coerceAtLeast(0L)
                    // Give slow speakers slightly longer trailing margin (1.15s vs 0.95s) on longer turns.
                    val adaptiveTrailingSilenceMs = if (spokenDurationMs >= 2_500L) {
                        maxOf(silenceTimeoutMs, 1_150L)
                    } else {
                        silenceTimeoutMs
                    }
                    val silenceElapsedMs = (now - lastVoiceEpochMs).coerceAtLeast(0L)
                    if (silenceElapsedMs >= adaptiveTrailingSilenceMs) {
                        Log.d(
                            "NeuroEdgePcm",
                            "Auto-stopped on ${silenceElapsedMs}ms trailing silence (spoken=${spokenDurationMs}ms, peak=$peakAmplitude)"
                        )
                        break
                    }
                } else if (elapsedMs >= noSpeechTimeoutMs) {
                    Log.d("NeuroEdgePcm", "No speech onset after ${elapsedMs}ms (peak=$peakAmplitude)")
                    if (_state.value == PcmRecorderState.RECORDING) {
                        stopRecording()
                    }
                    return@withContext Result.failure(
                        NoSpeechTimeoutException("No speech detected during listening window.")
                    )
                }
            }

            if (_state.value == PcmRecorderState.RECORDING) {
                val res = stopRecording()
                if (res.isSuccess && !speechDetectedInSession) {
                    return@withContext Result.failure(
                        NoSpeechTimeoutException("No speech detected during listening window.")
                    )
                }
                res
            } else {
                _lastRecording.value?.let { Result.success(it) }
                    ?: Result.failure(IllegalStateException("Recording stopped before audio was captured."))
            }
        } catch (t: Throwable) {
            if (_state.value == PcmRecorderState.RECORDING) {
                stopRecording()
            }
            Result.failure(t)
        }
    }

    override suspend fun awaitBargeInOrCaptureWithRingBuffer(
        outputWavFile: File,
        isTtsStillSpeaking: () -> Boolean,
        isBluetoothAudioConnected: Boolean,
        maxDurationMs: Long,
        silenceTimeoutMs: Long,
        onBargeInDetected: () -> Unit
    ): Result<PcmRecordingResult?> = withContext(Dispatchers.IO) {
        if (_state.value == PcmRecorderState.RECORDING) {
            return@withContext Result.success(null)
        }
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) {
            return@withContext Result.success(null)
        }

        val minBufferBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBufferBytes <= 0) {
            return@withContext Result.success(null)
        }

        val bufferSizeBytes = maxOf(minBufferBytes * 2, SAMPLE_RATE_HZ * 2 / 5)
        val recorder = try {
            val source = if (AcousticEchoCanceler.isAvailable()) {
                MediaRecorder.AudioSource.VOICE_COMMUNICATION
            } else {
                MediaRecorder.AudioSource.VOICE_RECOGNITION
            }
            AudioRecord(
                source,
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSizeBytes
            )
        } catch (_: Throwable) {
            return@withContext Result.success(null)
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return@withContext Result.success(null)
        }

        var localAec: AcousticEchoCanceler? = null
        var localNs: NoiseSuppressor? = null
        var localFocus: Boolean = false
        try {
            if (AcousticEchoCanceler.isAvailable()) {
                localAec = runCatching { AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true } }.getOrNull()
            }
            if (NoiseSuppressor.isAvailable()) {
                localNs = runCatching { NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true } }.getOrNull()
            }
            recorder.startRecording()

            val ringCap = SAMPLE_RATE_HZ * 14 / 25 // 560 ms circular pre-roll ring buffer to capture first syllable cleanly without long stale echo
            val ringBuffer = ShortArray(ringCap)
            var ringWritePos = 0
            var ringFilled = 0

            val shortBuf = ShortArray(FRAME_SHORTS)
            val byteBuf = ByteArray(FRAME_SHORTS * 2)
            val monitorStartMs = System.nanoTime() / 1_000_000L
            val hasHwAec = localAec?.enabled == true
            val hasHwNs = localNs?.enabled == true
            var echoFloorSum = 0.0
            var echoFloorCount = 0
            var echoFloorRms = if (isBluetoothAudioConnected) 110.0 else if (hasHwAec) 160.0 else 320.0
            var maxObservedRms = 0.0
            var sustainedBargeFrames = 0
            var onsetFirstMs = 0L
            var bargeTriggered = false
            var ttsFinishedAtMs: Long? = null

            Log.d(
                "NeuroEdgeBargeTrace",
                "MIC_MONITOR_ACTIVE t=$monitorStartMs bt=$isBluetoothAudioConnected aec=$hasHwAec ns=$hasHwNs"
            )

            // Phase 1: Monitor for genuine sustained human speech during TTS without running Whisper
            while (isActive && !bargeTriggered) {
                val readSamples = recorder.read(shortBuf, 0, shortBuf.size)
                if (readSamples <= 0) break

                val now = System.nanoTime() / 1_000_000L
                var sumSq = 0.0
                var framePeak = 0
                for (i in 0 until readSamples) {
                    val s = shortBuf[i]
                    val absS = abs(s.toInt())
                    if (absS > framePeak) framePeak = absS
                    ringBuffer[ringWritePos] = s
                    ringWritePos = (ringWritePos + 1) % ringCap
                    if (ringFilled < ringCap) ringFilled++
                    val sDouble = s.toDouble()
                    sumSq += sDouble * sDouble
                }
                val rms = sqrt(sumSq / readSamples.toDouble())
                if (rms > maxObservedRms) maxObservedRms = rms
                val elapsed = now - monitorStartMs

                // Calibrate speaker bleed baseline over first 400ms (220ms on BT) + slow EMA drift tracking
                val calibrationWindowMs = if (isBluetoothAudioConnected) 220L else 400L
                if (elapsed <= calibrationWindowMs && rms > 0.0 && rms < 1_100.0) {
                    echoFloorSum += rms
                    echoFloorCount++
                    echoFloorRms = (echoFloorSum / echoFloorCount.toDouble()).coerceIn(60.0, 520.0)
                }

                val bargeThreshold = when {
                    isBluetoothAudioConnected -> maxOf(320.0, echoFloorRms * 2.0)
                    hasHwAec -> maxOf(420.0, echoFloorRms * 2.05)
                    else -> maxOf(720.0, echoFloorRms * 2.35)
                }
                val peakFloor = when {
                    isBluetoothAudioConnected -> 750
                    hasHwAec -> 950
                    else -> 1_350
                }
                val requiredFrames = when {
                    isBluetoothAudioConnected -> 5 // 100 ms
                    hasHwAec -> 6                  // 120 ms
                    else -> 8                      // 160 ms
                }
                val strongFrames = (requiredFrames - 2).coerceAtLeast(3)

                if (rms >= bargeThreshold && framePeak >= peakFloor) {
                    if (sustainedBargeFrames == 0) {
                        onsetFirstMs = now
                        Log.d(
                            "NeuroEdgeBargeTrace",
                            "USER_SPEECH_ONSET t=$onsetFirstMs rms=${rms.toInt()} peak=$framePeak thr=${bargeThreshold.toInt()} floor=${echoFloorRms.toInt()}"
                        )
                    }
                    sustainedBargeFrames++
                    val strongBarge = rms >= bargeThreshold * 1.55
                    if (sustainedBargeFrames >= requiredFrames || (sustainedBargeFrames >= strongFrames && strongBarge)) {
                        bargeTriggered = true
                        lastBargeInLatencyMs = (now - onsetFirstMs).coerceAtLeast(20L)
                        Log.d(
                            "NeuroEdgeBargeTrace",
                            "BARGE_IN_DETECTED t=$now onset_to_detect=${lastBargeInLatencyMs}ms rms=${rms.toInt()} peak=$framePeak thr=${bargeThreshold.toInt()} floor=${echoFloorRms.toInt()} bt=$isBluetoothAudioConnected aec=$hasHwAec ns=$hasHwNs"
                        )
                        break
                    }
                } else {
                    if (elapsed > calibrationWindowMs && rms > 0.0 && rms < bargeThreshold * 0.8) {
                        echoFloorRms = (echoFloorRms * 0.94 + rms * 0.06).coerceIn(60.0, 520.0)
                    }
                    sustainedBargeFrames = 0
                }

                if (!isTtsStillSpeaking()) {
                    if (ttsFinishedAtMs == null) {
                        ttsFinishedAtMs = now
                    } else if (now - ttsFinishedAtMs >= 90L) {
                        break
                    }
                } else {
                    ttsFinishedAtMs = null
                }
            }

            if (!bargeTriggered) {
                val endNow = System.nanoTime() / 1_000_000L
                Log.d(
                    "NeuroEdgeBargeTrace",
                    "BARGE_MONITOR_ENDED no_barge_in elapsed=${endNow - monitorStartMs}ms maxRms=${maxObservedRms.toInt()} floor=${echoFloorRms.toInt()} aec=$hasHwAec"
                )
                return@withContext Result.success(null)
            }

            // Immediately stop obsolete TTS and capture seamlessly on THIS AudioRecord
            onBargeInDetected()
            localFocus = requestTransientAudioFocus()
            outputWavFile.parentFile?.mkdirs()

            var capturedBytes = 0L
            var localPeak = 0
            val captureStartMs = System.currentTimeMillis()
            var lastActiveSpeechMs = captureStartMs

            FileOutputStream(outputWavFile).use { fos ->
                fos.write(WavHeaderUtil.buildWavHeader(0L, SAMPLE_RATE_HZ, CHANNEL_COUNT, BITS_PER_SAMPLE))
                // Flush ring buffer chronologically so start of user's interruption word isn't cut off
                val ringStartIdx = if (ringFilled < ringCap) 0 else ringWritePos
                for (i in 0 until ringFilled) {
                    val sample = ringBuffer[(ringStartIdx + i) % ringCap].toInt()
                    val amp = abs(sample)
                    if (amp > localPeak) localPeak = amp
                    fos.write(sample and 0xFF)
                    fos.write((sample shr 8) and 0xFF)
                    capturedBytes += 2L
                }

                while (isActive) {
                    val readSamples = recorder.read(shortBuf, 0, shortBuf.size)
                    if (readSamples <= 0) break
                    val now = System.currentTimeMillis()
                    var outIdx = 0
                    var sumSq = 0.0
                    for (i in 0 until readSamples) {
                        val sInt = shortBuf[i].toInt()
                        val amp = abs(sInt)
                        if (amp > localPeak) localPeak = amp
                        sumSq += sInt.toDouble() * sInt.toDouble()
                        byteBuf[outIdx++] = (sInt and 0xFF).toByte()
                        byteBuf[outIdx++] = ((sInt shr 8) and 0xFF).toByte()
                    }
                    fos.write(byteBuf, 0, readSamples * 2)
                    capturedBytes += (readSamples * 2).toLong()

                    val rms = sqrt(sumSq / readSamples.toDouble())
                    if (rms >= SPEECH_ONSET_RMS) {
                        lastActiveSpeechMs = now
                    }
                    if ((now - lastActiveSpeechMs) >= silenceTimeoutMs) {
                        break
                    }
                    if ((now - captureStartMs) >= maxDurationMs) {
                        break
                    }
                }
                fos.flush()
            }

            RandomAccessFile(outputWavFile, "rw").use { raf ->
                raf.seek(0L)
                raf.write(WavHeaderUtil.buildWavHeader(capturedBytes, SAMPLE_RATE_HZ, CHANNEL_COUNT, BITS_PER_SAMPLE))
            }
            val sampleCount = (capturedBytes / 2L).toInt()
            val durationMs = ((sampleCount.toDouble() / SAMPLE_RATE_HZ) * 1000.0).toLong()
            Log.d(
                "NeuroEdgeBargeTrace",
                "USER_CAPTURE_COMPLETED t=${System.nanoTime() / 1_000_000L} dur=${durationMs}ms peak=$localPeak"
            )
            val result = PcmRecordingResult(
                filePath = outputWavFile.absolutePath,
                sampleRateHz = SAMPLE_RATE_HZ,
                channelCount = CHANNEL_COUNT,
                bitsPerSample = BITS_PER_SAMPLE,
                durationMs = durationMs,
                sampleCount = sampleCount,
                peakAmplitude = localPeak
            )
            _lastRecording.value = result
            Result.success(result)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            runCatching { localAec?.release() }
            runCatching { localNs?.release() }
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
            if (localFocus) abandonAudioFocus()
        }
    }

    private fun attachAudioEffects(audioSessionId: Int) {
        releaseAudioEffects()
        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                acousticEchoCanceler = AcousticEchoCanceler.create(audioSessionId)?.apply { enabled = true }
            }
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(audioSessionId)?.apply { enabled = true }
            }
            Log.d(
                "NeuroEdgePcm",
                "Attached audio effects aec=${acousticEchoCanceler?.enabled == true} ns=${noiseSuppressor?.enabled == true}"
            )
        }
    }

    private fun releaseAudioEffects() {
        runCatching { acousticEchoCanceler?.release() }
        runCatching { noiseSuppressor?.release() }
        acousticEchoCanceler = null
        noiseSuppressor = null
    }

    override fun playLastRecording(): Result<Unit> {
        if (_state.value == PcmRecorderState.RECORDING) {
            return Result.failure(IllegalStateException("Stop recording before playing back WAV audio."))
        }
        val recording = _lastRecording.value
            ?: return Result.failure(IllegalStateException("No saved WAV recording found."))
        val wavFile = File(recording.filePath)
        if (!wavFile.exists() || wavFile.length() <= WavHeaderUtil.HEADER_SIZE) {
            return Result.failure(IllegalStateException("Recorded WAV file is empty or missing."))
        }

        stopPlayback()
        if (!requestTransientAudioFocus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)) {
            val msg = "Unable to acquire audio focus for WAV playback."
            _lastError.value = msg
            return Result.failure(IllegalStateException(msg))
        }

        return try {
            val player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(wavFile.absolutePath)
                setOnCompletionListener {
                    stopPlayback()
                }
                setOnErrorListener { _, what, extra ->
                    _lastError.value = "WAV playback error (what=$what, extra=$extra)"
                    stopPlayback()
                    true
                }
                prepare()
                start()
            }
            mediaPlayer = player
            _isPlayingBack.value = true
            _lastError.value = null
            Result.success(Unit)
        } catch (e: Exception) {
            stopPlayback()
            val msg = "Failed playing WAV recording: ${e.localizedMessage}"
            _lastError.value = msg
            Result.failure(e)
        }
    }

    override fun stopPlayback() {
        try {
            mediaPlayer?.let { player ->
                if (player.isPlaying) {
                    player.stop()
                }
                player.release()
            }
        } catch (_: Exception) {
        }
        mediaPlayer = null
        _isPlayingBack.value = false
        if (_state.value != PcmRecorderState.RECORDING) {
            abandonAudioFocus()
        }
    }

    override fun release() {
        stopPlayback()
        if (_state.value == PcmRecorderState.RECORDING) {
            stopRecording()
        } else {
            recordingJob?.cancel()
            recordingJob = null
            audioRecord?.release()
            audioRecord = null
            abandonAudioFocus()
        }
    }

    private fun requestTransientAudioFocus(
        focusGain: Int = AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE
    ): Boolean {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val focusRequest = AudioFocusRequest.Builder(focusGain)
            .setAudioAttributes(attrs)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener(focusChangeListener)
            .build()

        var result = audioManager.requestAudioFocus(focusRequest)
        if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED && focusGain == AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE) {
            val duckRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener(focusChangeListener)
                .build()
            result = audioManager.requestAudioFocus(duckRequest)
            if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                activeFocusRequest = duckRequest
                _isAudioFocusHeld.value = true
                return true
            }
        }
        val granted = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (granted) {
            activeFocusRequest = focusRequest
            _isAudioFocusHeld.value = true
        }
        return granted
    }

    private fun abandonAudioFocus() {
        activeFocusRequest?.let { req ->
            audioManager.abandonAudioFocusRequest(req)
        }
        activeFocusRequest = null
        _isAudioFocusHeld.value = false
    }
}
