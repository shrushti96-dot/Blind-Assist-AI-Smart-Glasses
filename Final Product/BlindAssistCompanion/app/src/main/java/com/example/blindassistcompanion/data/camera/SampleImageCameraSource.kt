package com.example.blindassistcompanion.data.camera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.model.CameraFrame
import com.example.blindassistcompanion.domain.model.CameraSourceType
import com.example.blindassistcompanion.domain.repository.CameraSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import javax.inject.Inject

data class SampleFramePayload(
    val bytes: ByteArray,
    val width: Int,
    val height: Int
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as SampleFramePayload
        return bytes.contentEquals(other.bytes) && width == other.width && height == other.height
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + width
        result = 31 * result + height
        return result
    }
}

fun interface SampleFrameProvider {
    fun loadSampleFrame(): SampleFramePayload
}

class AndroidSampleFrameProvider @Inject constructor() : SampleFrameProvider {
    override fun loadSampleFrame(): SampleFramePayload {
        val width = 320
        val height = 240
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(24, 24, 36))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 20f
        }
        canvas.drawText("DEV TEST SAMPLE", 48f, 110f, paint)
        canvas.drawText("NOT LIVE CAMERA", 48f, 140f, paint)
        val output = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, output)
        bitmap.recycle()
        return SampleFramePayload(bytes = output.toByteArray(), width = width, height = height)
    }
}

/**
 * Explicit development-only CameraSource that yields synthetic sample frames.
 * Frames are always marked isTestSample = true and hardware telemetry remains null (unavailable).
 */
class SampleImageCameraSource(
    private val sampleFrameProvider: SampleFrameProvider,
    private val timeProviderMs: () -> Long = { System.currentTimeMillis() }
) : CameraSource {

    @Inject
    constructor(sampleFrameProvider: SampleFrameProvider) : this(
        sampleFrameProvider = sampleFrameProvider,
        timeProviderMs = { System.currentTimeMillis() }
    )

    override val sourceType: CameraSourceType = CameraSourceType.SAMPLE_IMAGE

    private val _connectionState = MutableStateFlow<CameraConnectionState>(CameraConnectionState.Disconnected)
    override val connectionState: StateFlow<CameraConnectionState> = _connectionState.asStateFlow()

    private val _latestFrame = MutableStateFlow<CameraFrame?>(null)
    override val latestFrame: StateFlow<CameraFrame?> = _latestFrame.asStateFlow()

    // Sample test mode does not fabricate physical camera FPS or transport latency.
    private val _measuredFps = MutableStateFlow<Float?>(null)
    override val measuredFps: StateFlow<Float?> = _measuredFps.asStateFlow()

    private val _measuredLatencyMs = MutableStateFlow<Long?>(null)
    override val measuredLatencyMs: StateFlow<Long?> = _measuredLatencyMs.asStateFlow()

    override suspend fun connect(): Result<Unit> {
        _connectionState.value = CameraConnectionState.Connecting
        return try {
            val payload = sampleFrameProvider.loadSampleFrame()
            require(payload.bytes.isNotEmpty()) { "Sample frame payload is empty." }
            val now = timeProviderMs()
            _latestFrame.value = CameraFrame(
                imageBytes = payload.bytes,
                width = payload.width,
                height = payload.height,
                capturedAtEpochMs = null,
                receivedAtEpochMs = now,
                sourceType = CameraSourceType.SAMPLE_IMAGE,
                isTestSample = true
            )
            _connectionState.value = CameraConnectionState.Connected
            Result.success(Unit)
        } catch (e: Exception) {
            val msg = e.message ?: "Failed to initialize sample image source."
            _connectionState.value = CameraConnectionState.Error(msg)
            Result.failure(e)
        }
    }

    override suspend fun disconnect(): Result<Unit> {
        _latestFrame.value = null
        _connectionState.value = CameraConnectionState.Disconnected
        return Result.success(Unit)
    }

    override suspend fun captureFrame(): Result<CameraFrame> {
        if (_connectionState.value !is CameraConnectionState.Connected) {
            return Result.failure(IllegalStateException("Sample image source is not connected."))
        }
        return try {
            val payload = sampleFrameProvider.loadSampleFrame()
            require(payload.bytes.isNotEmpty()) { "Sample frame payload is empty." }
            val frame = CameraFrame(
                imageBytes = payload.bytes,
                width = payload.width,
                height = payload.height,
                capturedAtEpochMs = null,
                receivedAtEpochMs = timeProviderMs(),
                sourceType = CameraSourceType.SAMPLE_IMAGE,
                isTestSample = true
            )
            _latestFrame.value = frame
            Result.success(frame)
        } catch (e: Exception) {
            val msg = e.message ?: "Failed to load sample frame."
            _connectionState.value = CameraConnectionState.Error(msg)
            Result.failure(e)
        }
    }
}
