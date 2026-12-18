package com.example.blindassistcompanion.data.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.Log
import android.util.Size
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.model.CameraFrame
import com.example.blindassistcompanion.domain.model.CameraSourceType
import com.example.blindassistcompanion.domain.repository.CameraSource
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.lang.ref.WeakReference
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.math.max

@Singleton
class ForegroundCameraLifecycleHolder @Inject constructor() {
    @Volatile
    private var ownerRef: WeakReference<LifecycleOwner>? = null

    fun attach(owner: LifecycleOwner) {
        ownerRef = WeakReference(owner)
    }

    fun get(): LifecycleOwner? = ownerRef?.get()
}

/**
 * Pure frame freshness/boundedness evaluator reusable by both PhoneCameraSource and future Esp32CameraSource.
 */
object CameraFrameFreshnessGuard {
    const val DEFAULT_MAX_AGE_MS = 1_500L

    fun isFresh(
        frame: CameraFrame,
        requestEpochMs: Long,
        nowEpochMs: Long,
        maxAgeMs: Long = DEFAULT_MAX_AGE_MS
    ): Boolean {
        val capturedAt = frame.capturedAtEpochMs ?: frame.receivedAtEpochMs
        if (nowEpochMs - capturedAt > maxAgeMs) return false
        return capturedAt >= (requestEpochMs - 200L)
    }
}

/**
 * Lifecycle-aware Android CameraX rear camera source for Stage 3 Redmi testing.
 * Implements bounded queue (capacity = 1, DROP_OLDEST), rotation normalization,
 * explicit permission checks, and stale-frame rejection.
 */
@Singleton
class PhoneCameraSource @Inject constructor(
    @ApplicationContext private val context: Context,
    private val lifecycleHolder: ForegroundCameraLifecycleHolder
) : CameraSource {

    companion object {
        private const val TAG = "NeuroEdgeCameraX"
        private const val CAPTURE_WAIT_MS = 2_800L
        private const val STILL_CAPTURE_WAIT_MS = 5_000L
        private const val JPEG_QUALITY = 86
        private const val STILL_JPEG_QUALITY = 92
        private const val MAX_STILL_LONG_EDGE_PX = 2_048
    }

    override val sourceType: CameraSourceType = CameraSourceType.PHONE_CAMERAX

    private val _connectionState = MutableStateFlow<CameraConnectionState>(CameraConnectionState.Disconnected)
    override val connectionState: StateFlow<CameraConnectionState> = _connectionState.asStateFlow()

    private val _latestFrame = MutableStateFlow<CameraFrame?>(null)
    override val latestFrame: StateFlow<CameraFrame?> = _latestFrame.asStateFlow()

    private val _measuredFps = MutableStateFlow<Float?>(null)
    override val measuredFps: StateFlow<Float?> = _measuredFps.asStateFlow()

    private val _measuredLatencyMs = MutableStateFlow<Long?>(null)
    override val measuredLatencyMs: StateFlow<Long?> = _measuredLatencyMs.asStateFlow()

    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val boundedFrameChannel = Channel<CameraFrame>(
        capacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    @Volatile
    private var cameraProvider: ProcessCameraProvider? = null
    @Volatile
    private var boundCamera: Camera? = null
    @Volatile
    private var imageCaptureUseCase: ImageCapture? = null
    @Volatile
    private var lastFrameEpochMs: Long = 0L

    private val lifecycleObserver = object : DefaultLifecycleObserver {
        override fun onStop(owner: LifecycleOwner) {
            releaseCameraBinding()
        }
    }

    override suspend fun connect(): Result<Unit> {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            val err = "Camera permission is required to capture scenes on the phone camera."
            _connectionState.value = CameraConnectionState.Error(err)
            return Result.failure(SecurityException(err))
        }

        val owner = lifecycleHolder.get()
        if (owner == null) {
            val err = "Foreground lifecycle unavailable for CameraX."
            _connectionState.value = CameraConnectionState.Error(err)
            return Result.failure(IllegalStateException(err))
        }

        if (_connectionState.value == CameraConnectionState.Connected && cameraProvider != null) {
            return Result.success(Unit)
        }

        _connectionState.value = CameraConnectionState.Connecting
        return withContext(Dispatchers.Main) {
            try {
                val provider = awaitCameraProvider()
                cameraProvider = provider
                owner.lifecycle.removeObserver(lifecycleObserver)
                owner.lifecycle.addObserver(lifecycleObserver)

                @Suppress("DEPRECATION")
                val analysis = ImageAnalysis.Builder()
                    .setTargetResolution(Size(640, 480))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()

                analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                    processImageProxy(imageProxy)
                }

                val stillSelector = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(1920, 1080),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()
                val stillCapture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .setResolutionSelector(stillSelector)
                    .setJpegQuality(STILL_JPEG_QUALITY)
                    .build()

                provider.unbindAll()
                val camera = provider.bindToLifecycle(
                    owner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    analysis,
                    stillCapture
                )
                boundCamera = camera
                imageCaptureUseCase = stillCapture
                _connectionState.value = CameraConnectionState.Connected
                Log.d(TAG, "CameraX rear camera bound (640x480 ImageAnalysis + High-Res ImageCapture)")
                Result.success(Unit)
            } catch (t: Throwable) {
                val msg = t.localizedMessage ?: "Failed starting CameraX rear camera."
                Log.e(TAG, "CameraX bind failed: $msg", t)
                _connectionState.value = CameraConnectionState.Error(msg)
                Result.failure(t)
            }
        }
    }

    override suspend fun disconnect(): Result<Unit> {
        return withContext(Dispatchers.Main) {
            releaseCameraBinding()
            _connectionState.value = CameraConnectionState.Disconnected
            Result.success(Unit)
        }
    }

    override suspend fun captureFrame(): Result<CameraFrame> {
        val requestStartMs = System.currentTimeMillis()
        if (_connectionState.value != CameraConnectionState.Connected || cameraProvider == null) {
            val connRes = connect()
            if (connRes.isFailure) {
                return Result.failure(
                    connRes.exceptionOrNull() ?: IllegalStateException("Phone camera unavailable.")
                )
            }
        }

        // Drain any stale queued frame before waiting for a freshly captured frame.
        while (true) {
            val stale = boundedFrameChannel.tryReceive().getOrNull() ?: break
            if (CameraFrameFreshnessGuard.isFresh(stale, requestStartMs, System.currentTimeMillis())) {
                val latency = (System.currentTimeMillis() - requestStartMs).coerceAtLeast(1L)
                _measuredLatencyMs.value = latency
                return Result.success(stale)
            }
        }

        val fresh = withTimeoutOrNull(CAPTURE_WAIT_MS) {
            while (true) {
                val candidate = boundedFrameChannel.receive()
                val now = System.currentTimeMillis()
                if (CameraFrameFreshnessGuard.isFresh(candidate, requestStartMs, now)) {
                    return@withTimeoutOrNull candidate
                }
            }
            @Suppress("UNREACHABLE_CODE")
            null
        } ?: return Result.failure(IllegalStateException("Timed out waiting for a fresh camera frame."))

        val latency = (System.currentTimeMillis() - requestStartMs).coerceAtLeast(1L)
        _measuredLatencyMs.value = latency
        Log.d(TAG, "Fresh CameraX frame captured ${fresh.width}x${fresh.height} rot=${fresh.rotationDegrees} latency=${latency}ms")
        return Result.success(fresh)
    }

    override suspend fun captureHighResStill(): Result<CameraFrame> {
        val requestStartMs = System.currentTimeMillis()
        if (_connectionState.value != CameraConnectionState.Connected || cameraProvider == null || imageCaptureUseCase == null) {
            val connRes = connect()
            if (connRes.isFailure) {
                return Result.failure(
                    connRes.exceptionOrNull() ?: IllegalStateException("Phone camera unavailable for text reading.")
                )
            }
        }

        val capture = imageCaptureUseCase ?: return captureFrame()
        triggerCenterAutofocus()

        val stillResult = withTimeoutOrNull(STILL_CAPTURE_WAIT_MS) {
            suspendCancellableCoroutine<Result<CameraFrame>> { cont ->
                capture.takePicture(
                    analysisExecutor,
                    object : ImageCapture.OnImageCapturedCallback() {
                        override fun onCaptureSuccess(image: ImageProxy) {
                            val res = decodeStillImageProxy(image)
                            image.close()
                            if (cont.isActive) cont.resume(res)
                        }

                        override fun onError(exception: ImageCaptureException) {
                            Log.w(TAG, "High-res still capture error (${exception.imageCaptureError}): ${exception.message}")
                            if (cont.isActive) cont.resume(Result.failure(exception))
                        }
                    }
                )
            }
        }

        if (stillResult != null && stillResult.isSuccess) {
            val frame = stillResult.getOrThrow()
            val latency = (System.currentTimeMillis() - requestStartMs).coerceAtLeast(1L)
            _measuredLatencyMs.value = latency
            Log.d(TAG, "High-res OCR still captured ${frame.width}x${frame.height} latency=${latency}ms")
            return Result.success(frame)
        }

        Log.w(TAG, "Still capture fallback to live ImageAnalysis frame")
        return captureFrame()
    }

    private suspend fun triggerCenterAutofocus() {
        val camera = boundCamera ?: return
        withTimeoutOrNull(900L) {
            suspendCancellableCoroutine<Unit> { cont ->
                try {
                    val factory = SurfaceOrientedMeteringPointFactory(1.0f, 1.0f)
                    val point = factory.createPoint(0.5f, 0.5f)
                    val action = FocusMeteringAction.Builder(
                        point,
                        FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
                    )
                        .setAutoCancelDuration(3, TimeUnit.SECONDS)
                        .build()
                    val future = camera.cameraControl.startFocusAndMetering(action)
                    future.addListener(
                        { if (cont.isActive) cont.resume(Unit) },
                        ContextCompat.getMainExecutor(context)
                    )
                } catch (_: Exception) {
                    if (cont.isActive) cont.resume(Unit)
                }
            }
        }
    }

    private fun decodeStillImageProxy(image: ImageProxy): Result<CameraFrame> {
        return try {
            val now = System.currentTimeMillis()
            val buffer = image.planes.firstOrNull()?.buffer
                ?: return Result.failure(IllegalStateException("Still capture buffer empty."))
            val jpegBytes = ByteArray(buffer.remaining())
            buffer.get(jpegBytes)

            val raw = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
                ?: return Result.failure(IllegalStateException("Unable to decode still JPEG."))

            val rot = image.imageInfo.rotationDegrees
            val upright = if (rot != 0) {
                val matrix = Matrix().apply { postRotate(rot.toFloat()) }
                Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true).also { raw.recycle() }
            } else {
                raw
            }

            val longEdge = max(upright.width, upright.height)
            val normalizedBitmap = if (longEdge > MAX_STILL_LONG_EDGE_PX) {
                val scale = MAX_STILL_LONG_EDGE_PX.toFloat() / longEdge.toFloat()
                val dstW = (upright.width * scale).toInt().coerceAtLeast(1)
                val dstH = (upright.height * scale).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(upright, dstW, dstH, true).also { upright.recycle() }
            } else {
                upright
            }

            val outStream = ByteArrayOutputStream()
            normalizedBitmap.compress(Bitmap.CompressFormat.JPEG, STILL_JPEG_QUALITY, outStream)
            val frame = CameraFrame(
                imageBytes = outStream.toByteArray(),
                width = normalizedBitmap.width,
                height = normalizedBitmap.height,
                capturedAtEpochMs = now,
                receivedAtEpochMs = now,
                sourceType = CameraSourceType.PHONE_CAMERAX,
                isTestSample = false,
                rotationDegrees = 0
            )
            normalizedBitmap.recycle()
            Result.success(frame)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun releaseCameraBinding() {
        runCatching { cameraProvider?.unbindAll() }
        boundCamera = null
        imageCaptureUseCase = null
        _measuredFps.value = null
        _measuredLatencyMs.value = null
    }

    private suspend fun awaitCameraProvider(): ProcessCameraProvider =
        suspendCancellableCoroutine { cont ->
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener(
                {
                    try {
                        if (cont.isActive) cont.resume(future.get())
                    } catch (e: Exception) {
                        if (cont.isActive) throw e
                    }
                },
                ContextCompat.getMainExecutor(context)
            )
        }

    private fun processImageProxy(imageProxy: ImageProxy) {
        try {
            val now = System.currentTimeMillis()
            if (lastFrameEpochMs > 0L) {
                val delta = (now - lastFrameEpochMs).coerceAtLeast(1L)
                _measuredFps.value = (1000f / delta.toFloat()).coerceIn(0f, 60f)
            }
            lastFrameEpochMs = now

            val plane = imageProxy.planes.firstOrNull() ?: return
            val width = imageProxy.width
            val height = imageProxy.height
            val buffer = plane.buffer
            buffer.rewind()

            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * width
            val rawBitmap = Bitmap.createBitmap(
                width + rowPadding / pixelStride,
                height,
                Bitmap.Config.ARGB_8888
            )
            rawBitmap.copyPixelsFromBuffer(buffer)
            val cropped = if (rowPadding > 0) {
                Bitmap.createBitmap(rawBitmap, 0, 0, width, height).also { rawBitmap.recycle() }
            } else {
                rawBitmap
            }

            val rot = imageProxy.imageInfo.rotationDegrees
            val upright = if (rot != 0) {
                val matrix = Matrix().apply { postRotate(rot.toFloat()) }
                Bitmap.createBitmap(cropped, 0, 0, cropped.width, cropped.height, matrix, true)
                    .also { cropped.recycle() }
            } else {
                cropped
            }

            val jpegStream = ByteArrayOutputStream()
            upright.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, jpegStream)
            val frame = CameraFrame(
                imageBytes = jpegStream.toByteArray(),
                width = upright.width,
                height = upright.height,
                capturedAtEpochMs = now,
                receivedAtEpochMs = now,
                sourceType = CameraSourceType.PHONE_CAMERAX,
                isTestSample = false,
                rotationDegrees = rot
            )
            upright.recycle()

            _latestFrame.value = frame
            boundedFrameChannel.trySend(frame)
        } catch (t: Throwable) {
            Log.w(TAG, "Frame processing skipped: ${t.localizedMessage}")
        } finally {
            imageProxy.close()
        }
    }
}
