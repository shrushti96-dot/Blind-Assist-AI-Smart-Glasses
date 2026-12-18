package com.example.blindassistcompanion.domain.speech

import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class VadAnalysisResult(
    val hasSpeech: Boolean,
    val totalDurationMs: Long,
    val speechDurationMs: Long,
    val trimmedDurationMs: Long,
    val activeFrameRatio: Float,
    val peakAmplitude: Int,
    val noiseFloorRms: Double,
    val trimmedWavFile: File? = null,
    val reason: String
)

/**
 * Pure-Kotlin 16 kHz mono 16-bit PCM Voice Activity Detector & silence trimmer.
 * Prevents uploading pure silence or steady background noise to paid cloud STT APIs
 * and trims leading/trailing silence to minimize billable audio duration.
 */
object LocalVoiceActivityDetector {

    private const val EXPECTED_SAMPLE_RATE = 16_000
    private const val FRAME_SAMPLES = 320 // 20 ms at 16 kHz
    private const val FRAME_MS = 20L
    private const val MIN_SPEECH_RMS = 320.0
    private const val MIN_PEAK_AMPLITUDE = 600
    private const val MIN_ACTIVE_FRAMES = 6 // 120 ms of voiced activity
    private const val PRE_SPEECH_MARGIN_SAMPLES = 2_880 // 180 ms
    private const val POST_SPEECH_MARGIN_SAMPLES = 3_520 // 220 ms

    fun analyzeSamples(
        samples: ShortArray,
        sampleRateHz: Int = EXPECTED_SAMPLE_RATE,
        maxTrimmedDurationMs: Long = 12_000L
    ): Pair<VadAnalysisResult, ShortArray> {
        if (samples.isEmpty() || sampleRateHz <= 0) {
            return VadAnalysisResult(
                hasSpeech = false,
                totalDurationMs = 0L,
                speechDurationMs = 0L,
                trimmedDurationMs = 0L,
                activeFrameRatio = 0f,
                peakAmplitude = 0,
                noiseFloorRms = 0.0,
                reason = "Empty audio buffer."
            ) to ShortArray(0)
        }

        val totalDurationMs = ((samples.size.toDouble() / sampleRateHz) * 1000.0).toLong()
        val numFrames = samples.size / FRAME_SAMPLES
        if (numFrames <= 0) {
            return VadAnalysisResult(
                hasSpeech = false,
                totalDurationMs = totalDurationMs,
                speechDurationMs = 0L,
                trimmedDurationMs = 0L,
                activeFrameRatio = 0f,
                peakAmplitude = 0,
                noiseFloorRms = 0.0,
                reason = "Recording shorter than 20 ms frame."
            ) to ShortArray(0)
        }

        val frameRms = DoubleArray(numFrames)
        var peakAmp = 0
        for (f in 0 until numFrames) {
            val base = f * FRAME_SAMPLES
            var sumSq = 0.0
            for (i in 0 until FRAME_SAMPLES) {
                val s = samples[base + i].toInt()
                val a = abs(s)
                if (a > peakAmp) peakAmp = a
                sumSq += s.toDouble() * s.toDouble()
            }
            frameRms[f] = sqrt(sumSq / FRAME_SAMPLES.toDouble())
        }

        val sortedRms = frameRms.sortedArray()
        val floorSampleCount = max(1, numFrames / 4)
        var floorSum = 0.0
        for (i in 0 until floorSampleCount) {
            floorSum += sortedRms[i]
        }
        val noiseFloor = floorSum / floorSampleCount.toDouble()
        val speechThreshold = max(MIN_SPEECH_RMS, min(noiseFloor * 2.0, 900.0))

        var activeFrames = 0
        var firstActiveFrame = -1
        var lastActiveFrame = -1
        for (f in 0 until numFrames) {
            if (frameRms[f] >= speechThreshold) {
                activeFrames++
                if (firstActiveFrame < 0) firstActiveFrame = f
                lastActiveFrame = f
            }
        }

        val speechDurationMs = activeFrames * FRAME_MS
        val activeRatio = activeFrames.toFloat() / numFrames.toFloat()

        val hasSpeech = peakAmp >= MIN_PEAK_AMPLITUDE &&
            activeFrames >= MIN_ACTIVE_FRAMES &&
            (activeRatio >= 0.08f || speechDurationMs >= 240L)

        if (!hasSpeech) {
            return VadAnalysisResult(
                hasSpeech = false,
                totalDurationMs = totalDurationMs,
                speechDurationMs = speechDurationMs,
                trimmedDurationMs = 0L,
                activeFrameRatio = activeRatio,
                peakAmplitude = peakAmp,
                noiseFloorRms = noiseFloor,
                reason = "Only silence or steady background noise detected (peak=$peakAmp, speechMs=$speechDurationMs)."
            ) to ShortArray(0)
        }

        val startSample = max(0, firstActiveFrame * FRAME_SAMPLES - PRE_SPEECH_MARGIN_SAMPLES)
        val rawEndSample = min(samples.size, (lastActiveFrame + 1) * FRAME_SAMPLES + POST_SPEECH_MARGIN_SAMPLES)
        val maxCapSamples = ((maxTrimmedDurationMs.coerceAtLeast(1_000L) * sampleRateHz) / 1000L).toInt()
        val endSample = min(rawEndSample, startSample + maxCapSamples)
        val trimmed = if (endSample > startSample) {
            samples.copyOfRange(startSample, endSample)
        } else {
            samples
        }
        val trimmedDurationMs = ((trimmed.size.toDouble() / sampleRateHz) * 1000.0).toLong()

        return VadAnalysisResult(
            hasSpeech = true,
            totalDurationMs = totalDurationMs,
            speechDurationMs = speechDurationMs,
            trimmedDurationMs = trimmedDurationMs,
            activeFrameRatio = activeRatio,
            peakAmplitude = peakAmp,
            noiseFloorRms = noiseFloor,
            reason = "Speech detected (${speechDurationMs}ms voiced, trimmed to ${trimmedDurationMs}ms)."
        ) to trimmed
    }

    fun analyzeAndTrimWav(
        sourceWavFile: File,
        trimmedOutputFile: File,
        maxTrimmedDurationMs: Long = 12_000L
    ): Result<VadAnalysisResult> {
        val decoded = decodePcm16MonoWav(sourceWavFile)
            .getOrElse { return Result.failure(it) }
        val (result, trimmedSamples) = analyzeSamples(
            samples = decoded.first,
            sampleRateHz = decoded.second,
            maxTrimmedDurationMs = maxTrimmedDurationMs
        )
        if (!result.hasSpeech || trimmedSamples.isEmpty()) {
            return Result.success(result.copy(trimmedWavFile = null))
        }
        return runCatching {
            writePcm16MonoWav(trimmedOutputFile, trimmedSamples, decoded.second)
            result.copy(trimmedWavFile = trimmedOutputFile)
        }
    }

    private fun decodePcm16MonoWav(file: File): Result<Pair<ShortArray, Int>> {
        if (!file.exists() || !file.isFile) {
            return Result.failure(IllegalArgumentException("WAV file missing: ${file.absolutePath}"))
        }
        val bytes = file.readBytes()
        if (bytes.size < 44) {
            return Result.failure(IllegalArgumentException("WAV file too small (${bytes.size} bytes)."))
        }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12
        var sampleRate = EXPECTED_SAMPLE_RATE
        var channels = 1
        var bits = 16
        var dataStart = -1
        var dataSize = 0
        while (offset + 8 <= bytes.size) {
            val id = String(bytes, offset, 4, Charsets.US_ASCII)
            val sz = buf.getInt(offset + 4).coerceAtLeast(0)
            val payload = offset + 8
            if (id == "fmt " && payload + 16 <= bytes.size) {
                channels = buf.getShort(payload + 2).toInt() and 0xFFFF
                sampleRate = buf.getInt(payload + 4)
                bits = buf.getShort(payload + 14).toInt() and 0xFFFF
            } else if (id == "data") {
                dataStart = payload
                dataSize = min(sz, bytes.size - payload)
                break
            }
            val next = payload + if (sz % 2 == 1) sz + 1 else sz
            if (next <= offset) break
            offset = next
        }
        if (dataStart < 0 || dataSize <= 0 || channels != 1 || bits != 16) {
            return Result.failure(IllegalArgumentException("Expected 16-bit mono PCM WAV."))
        }
        val count = dataSize / 2
        val shorts = ShortArray(count)
        buf.position(dataStart)
        buf.asShortBuffer().get(shorts)
        return Result.success(shorts to sampleRate)
    }

    fun writePcm16MonoWav(file: File, samples: ShortArray, sampleRateHz: Int = EXPECTED_SAMPLE_RATE) {
        file.parentFile?.mkdirs()
        val dataBytes = samples.size * 2L
        val totalLen = dataBytes + 36L
        val byteRate = sampleRateHz.toLong() * 2L
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(totalLen.toInt())
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1.toShort())
            putShort(1.toShort())
            putInt(sampleRateHz)
            putInt(byteRate.toInt())
            putShort(2.toShort())
            putShort(16.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataBytes.toInt())
        }.array()

        val pcmBuf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        pcmBuf.asShortBuffer().put(samples)

        FileOutputStream(file).use { fos ->
            fos.write(header)
            fos.write(pcmBuf.array())
            fos.flush()
        }
    }
}
