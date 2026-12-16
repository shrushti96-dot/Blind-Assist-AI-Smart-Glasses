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
import androidx.core.content.ContextCompat
import com.example.blindassistcompanion.domain.repository.LocalPcmRecorder
import com.example.blindassistcompanion.domain.speech.PcmRecorderState
import com.example.blindassistcompanion.domain.speech.PcmRecordingResult
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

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
    private var mediaPlayer: MediaPlayer? = null
    private var recordingJob: Job? = null
    private var activeOutputFile: File? = null
    private var activeFocusRequest: AudioFocusRequest? = null
    private var bytesWritten: Long = 0L
    private var peakAmplitude: Int = 0
    private var startTimeMs: Long = 0L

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
            val msg = "Unable to acquire audio focus for local microphone recording."
            _lastError.value = msg
            _state.value = PcmRecorderState.ERROR
            return Result.failure(IllegalStateException(msg))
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
            startTimeMs = System.currentTimeMillis()
            activeOutputFile = outputWavFile
            audioRecord = recorder
            _lastError.value = null

            recorder.startRecording()
            _state.value = PcmRecorderState.RECORDING

            recordingJob = ioScope.launch {
                val shortBuf = ShortArray(bufferSizeBytes / 2)
                val byteBuf = ByteArray(shortBuf.size * 2)
                FileOutputStream(outputWavFile, true).use { fos ->
                    while (isActive && _state.value == PcmRecorderState.RECORDING) {
                        val readSamples = recorder.read(shortBuf, 0, shortBuf.size)
                        if (readSamples > 0) {
                            var outIdx = 0
                            for (i in 0 until readSamples) {
                                val sample = shortBuf[i]
                                val amp = abs(sample.toInt())
                                if (amp > peakAmplitude) {
                                    peakAmplitude = amp
                                }
                                byteBuf[outIdx++] = (sample.toInt() and 0xFF).toByte()
                                byteBuf[outIdx++] = ((sample.toInt() shr 8) and 0xFF).toByte()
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

        val result = audioManager.requestAudioFocus(focusRequest)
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
