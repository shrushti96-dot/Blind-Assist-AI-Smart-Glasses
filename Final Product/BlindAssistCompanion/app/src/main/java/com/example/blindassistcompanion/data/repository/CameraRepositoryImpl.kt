package com.example.blindassistcompanion.data.repository

import com.example.blindassistcompanion.data.camera.Esp32CameraSourcePlaceholder
import com.example.blindassistcompanion.data.camera.Esp32HttpCameraSource
import com.example.blindassistcompanion.data.camera.PhoneCameraSource
import com.example.blindassistcompanion.data.camera.SampleImageCameraSource
import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.model.CameraFrame
import com.example.blindassistcompanion.domain.model.CameraQualityProfile
import com.example.blindassistcompanion.domain.model.CameraSourceType
import com.example.blindassistcompanion.domain.model.Esp32LifecycleState
import com.example.blindassistcompanion.domain.performance.StandaloneDiagnosticLog
import com.example.blindassistcompanion.domain.repository.CameraRepository
import com.example.blindassistcompanion.domain.repository.CameraSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CameraRepositoryImpl(
    private val esp32Source: CameraSource,
    private val sampleSource: CameraSource,
    private val scope: CoroutineScope,
    private val phoneCameraSource: CameraSource? = null,
    initialSourceType: CameraSourceType = CameraSourceType.ESP32_WIFI
) : CameraRepository {

    @Inject
    constructor(
        esp32Source: Esp32HttpCameraSource,
        phoneCameraSource: PhoneCameraSource,
        sampleSource: SampleImageCameraSource
    ) : this(
        esp32Source = esp32Source,
        sampleSource = sampleSource,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        phoneCameraSource = phoneCameraSource,
        initialSourceType = CameraSourceType.PHONE_CAMERAX
    )

    private val _activeSourceType = MutableStateFlow(initialSourceType)
    override val activeSourceType: StateFlow<CameraSourceType> = _activeSourceType.asStateFlow()

    private val _connectionState = MutableStateFlow(sourceFor(initialSourceType).connectionState.value)
    override val connectionState: StateFlow<CameraConnectionState> = _connectionState.asStateFlow()

    private val _latestFrame = MutableStateFlow(sourceFor(initialSourceType).latestFrame.value)
    override val latestFrame: StateFlow<CameraFrame?> = _latestFrame.asStateFlow()

    private val _measuredFps = MutableStateFlow(sourceFor(initialSourceType).measuredFps.value)
    override val measuredFps: StateFlow<Float?> = _measuredFps.asStateFlow()

    private val _measuredLatencyMs = MutableStateFlow(sourceFor(initialSourceType).measuredLatencyMs.value)
    override val measuredLatencyMs: StateFlow<Long?> = _measuredLatencyMs.asStateFlow()

    private val _isSampleMode = MutableStateFlow(initialSourceType == CameraSourceType.SAMPLE_IMAGE)
    override val isSampleMode: StateFlow<Boolean> = _isSampleMode.asStateFlow()

    private val _sourceFallbackEvent = MutableStateFlow<String?>(null)
    override val sourceFallbackEvent: StateFlow<String?> = _sourceFallbackEvent.asStateFlow()

    override val esp32LifecycleState: StateFlow<Esp32LifecycleState> =
        (esp32Source as? Esp32HttpCameraSource)?.lifecycleState
            ?: MutableStateFlow(Esp32LifecycleState.DISCONNECTED).asStateFlow()

    override val consentPromptNotice: StateFlow<String?> =
        (esp32Source as? Esp32HttpCameraSource)?.consentPromptNotice
            ?: MutableStateFlow<String?>(null).asStateFlow()

    @Volatile
    private var userPreferredEsp32: Boolean = (esp32Source as? Esp32HttpCameraSource)?.isPreviouslyPaired() ?: false

    private var observerJobs: List<Job> = emptyList()

    init {
        attachToActiveSource(sourceFor(initialSourceType))
    }

    private fun sourceFor(type: CameraSourceType): CameraSource = when (type) {
        CameraSourceType.PHONE_CAMERAX -> phoneCameraSource ?: esp32Source
        CameraSourceType.ESP32_WIFI -> esp32Source
        CameraSourceType.SAMPLE_IMAGE -> sampleSource
    }

    private fun syncSnapshotFrom(source: CameraSource) {
        _connectionState.value = source.connectionState.value
        _latestFrame.value = source.latestFrame.value
        _measuredFps.value = source.measuredFps.value
        _measuredLatencyMs.value = source.measuredLatencyMs.value
    }

    private fun attachToActiveSource(source: CameraSource) {
        observerJobs.forEach { it.cancel() }
        syncSnapshotFrom(source)
        observerJobs = listOf(
            scope.launch { source.connectionState.collect { _connectionState.value = it } },
            scope.launch { source.latestFrame.collect { _latestFrame.value = it } },
            scope.launch { source.measuredFps.collect { _measuredFps.value = it } },
            scope.launch { source.measuredLatencyMs.collect { _measuredLatencyMs.value = it } }
        )
    }

    override suspend fun selectSource(sourceType: CameraSourceType): Result<Unit> {
        val current = _activeSourceType.value
        userPreferredEsp32 = (sourceType == CameraSourceType.ESP32_WIFI)
        if (current != sourceType) {
            sourceFor(current).disconnect()
            _activeSourceType.value = sourceType
            _isSampleMode.value = (sourceType == CameraSourceType.SAMPLE_IMAGE)
            attachToActiveSource(sourceFor(sourceType))
        }
        return Result.success(Unit)
    }

    override suspend fun connect(): Result<Unit> {
        val active = sourceFor(_activeSourceType.value)
        val res = active.connect()
        syncSnapshotFrom(active)
        return res
    }

    override suspend fun disconnect(): Result<Unit> {
        val active = sourceFor(_activeSourceType.value)
        val res = active.disconnect()
        syncSnapshotFrom(active)
        return res
    }

    override suspend fun beginAssistiveCameraSession(): Result<CameraSourceType> {
        if (_activeSourceType.value == CameraSourceType.SAMPLE_IMAGE) {
            return Result.success(CameraSourceType.SAMPLE_IMAGE)
        }
        val espRes = esp32Source.connect()
        if (espRes.isSuccess) {
            userPreferredEsp32 = true
            _sourceFallbackEvent.value = null
            StandaloneDiagnosticLog.log("CAM_REPO", "Assistive session bound to ESP32-S3 glasses camera")
            if (_activeSourceType.value != CameraSourceType.ESP32_WIFI) {
                _activeSourceType.value = CameraSourceType.ESP32_WIFI
                _isSampleMode.value = false
                attachToActiveSource(esp32Source)
            } else {
                syncSnapshotFrom(esp32Source)
            }
            return Result.success(CameraSourceType.ESP32_WIFI)
        }

        // Honest explicit announcement if user expected external glasses camera
        if (userPreferredEsp32) {
            val detail = espRes.exceptionOrNull()?.message
            _sourceFallbackEvent.value = if (detail?.contains("Wi-Fi is off", ignoreCase = true) == true) {
                "Phone Wi-Fi is off. Turn on Wi-Fi to connect your glasses camera."
            } else {
                "Glasses camera disconnected. Switching to phone camera fallback."
            }
            StandaloneDiagnosticLog.log("CAM_REPO", "ESP32 session fallback to Phone Camera: $detail")
        }
        if (phoneCameraSource != null) {
            if (_activeSourceType.value != CameraSourceType.PHONE_CAMERAX) {
                _activeSourceType.value = CameraSourceType.PHONE_CAMERAX
                _isSampleMode.value = false
                attachToActiveSource(phoneCameraSource)
            }
            phoneCameraSource.connect()
            syncSnapshotFrom(phoneCameraSource)
            return Result.success(CameraSourceType.PHONE_CAMERAX)
        }
        return Result.failure(espRes.exceptionOrNull() ?: IllegalStateException("Camera unavailable"))
    }

    override suspend fun endAssistiveCameraSession(): Result<Unit> {
        if (_activeSourceType.value == CameraSourceType.ESP32_WIFI ||
            esp32LifecycleState.value != Esp32LifecycleState.DISCONNECTED
        ) {
            esp32Source.disconnect()
        }
        if (_activeSourceType.value == CameraSourceType.PHONE_CAMERAX) {
            phoneCameraSource?.disconnect()
        }
        return Result.success(Unit)
    }

    override suspend fun configureEsp32LowLight(enabled: Boolean): Result<Unit> {
        val http = esp32Source as? Esp32HttpCameraSource ?: return Result.success(Unit)
        if (_activeSourceType.value != CameraSourceType.ESP32_WIFI) return Result.success(Unit)
        return http.configureLowLight(enabled)
    }

    override suspend fun autoDiscoverAndConnectIfNearby(): Result<CameraSourceType> {
        val http = esp32Source as? Esp32HttpCameraSource ?: return Result.success(_activeSourceType.value)
        val shouldAttempt = http.isEsp32ApNearby() ||
            http.isPreviouslyPaired() ||
            http.connectionState.value is CameraConnectionState.Connected
        if (!shouldAttempt) {
            return Result.success(_activeSourceType.value)
        }
        userPreferredEsp32 = true
        val res = http.connect()
        if (res.isSuccess) {
            if (_activeSourceType.value != CameraSourceType.ESP32_WIFI) {
                _activeSourceType.value = CameraSourceType.ESP32_WIFI
                _isSampleMode.value = false
                attachToActiveSource(esp32Source)
            } else {
                syncSnapshotFrom(esp32Source)
            }
            return Result.success(CameraSourceType.ESP32_WIFI)
        }
        return Result.failure(res.exceptionOrNull() ?: IllegalStateException("ESP32 auto-discovery failed"))
    }

    override fun setContinuousMonitorStreaming(enabled: Boolean) {
        val http = esp32Source as? Esp32HttpCameraSource ?: return
        if (_activeSourceType.value == CameraSourceType.ESP32_WIFI) {
            http.setContinuousMonitorStreaming(enabled)
        } else {
            http.setContinuousMonitorStreaming(false)
        }
    }

    override suspend fun captureLatestMonitorFrame(): Result<CameraFrame> {
        if (_activeSourceType.value == CameraSourceType.ESP32_WIFI) {
            val http = esp32Source as? Esp32HttpCameraSource
            if (http != null) {
                val res = http.captureLatestMonitorFrame()
                if (res.isSuccess) {
                    syncSnapshotFrom(http)
                    return res
                }
            }
        }
        return captureFrameForProfile(CameraQualityProfile.PERFORMANCE)
    }

    override suspend fun runEsp32FourProfileDiagnostic(): String {
        val http = esp32Source as? Esp32HttpCameraSource
            ?: return "ESP32 HTTP source unavailable."
        selectSource(CameraSourceType.ESP32_WIFI)
        val connRes = http.connect()
        if (connRes.isFailure) {
            return "ESP32 connect failed: ${connRes.exceptionOrNull()?.localizedMessage}"
        }
        syncSnapshotFrom(http)
        val unauthCode = http.verifyUnauthorizedRejected()
        val sb = StringBuilder()
        sb.appendLine("ESP32 Connected | uniqueAuth=${http.isUniqueTokenActive.value} | unauthCode=${unauthCode ?: "N/A"}")
        for (profile in com.example.blindassistcompanion.domain.model.CameraQualityProfile.entries) {
            val t0 = System.nanoTime()
            val frameRes = http.captureFrameForProfile(profile)
            val totalMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
            if (frameRes.isSuccess) {
                val f = frameRes.getOrThrow()
                val qa = com.example.blindassistcompanion.domain.vision.ImageQualityAnalyzer.analyzeJpegOrBitmapBytes(f.imageBytes)
                sb.appendLine("${profile.wireName} (${f.width}x${f.height}): ${f.imageBytes.size}B, total=${totalMs}ms, seq=${f.sequenceNumber}, luma=${qa?.meanLuminance?.let { "%.1f".format(it) } ?: "N/A"}, class=${qa?.lightingClass}")
            } else {
                sb.appendLine("${profile.wireName}: FAILED (${frameRes.exceptionOrNull()?.localizedMessage})")
            }
        }
        val status = http.fetchRawStatusJson()
        if (status != null) {
            sb.append("Status: $status")
        }
        syncSnapshotFrom(http)
        val resultStr = sb.toString().trim()
        android.util.Log.d("NeuroEdgeEsp32Diag", resultStr)
        return resultStr
    }

    override fun consumeSourceFallbackEvent(): String? {
        val msg = _sourceFallbackEvent.value
        _sourceFallbackEvent.value = null
        return msg
    }

    override fun consumeConsentPromptNotice(): String? {
        return (esp32Source as? Esp32HttpCameraSource)?.consumeConsentPromptNotice()
    }

    override suspend fun captureLatestFrame(): Result<CameraFrame> =
        captureFrameForProfile(CameraQualityProfile.BALANCED)

    override suspend fun captureHighResStill(): Result<CameraFrame> =
        captureFrameForProfile(CameraQualityProfile.READING)

    override suspend fun captureFrameForProfile(profile: CameraQualityProfile): Result<CameraFrame> {
        val activeType = _activeSourceType.value
        val activeSource = sourceFor(activeType)
        if (activeType == CameraSourceType.ESP32_WIFI) {
            if (activeSource.connectionState.value !is CameraConnectionState.Connected) {
                val reconn = activeSource.connect()
                if (reconn.isFailure && phoneCameraSource != null) {
                    _sourceFallbackEvent.value = "Glasses camera disconnected. Switching to phone camera fallback."
                    _activeSourceType.value = CameraSourceType.PHONE_CAMERAX
                    _isSampleMode.value = false
                    attachToActiveSource(phoneCameraSource)
                    if (phoneCameraSource.connectionState.value !is CameraConnectionState.Connected) {
                        phoneCameraSource.connect()
                    }
                    val fbRes = phoneCameraSource.captureFrameForProfile(profile)
                    syncSnapshotFrom(phoneCameraSource)
                    return fbRes
                }
            }
            val espCapture = activeSource.captureFrameForProfile(profile)
            if (espCapture.isSuccess) {
                syncSnapshotFrom(activeSource)
                return espCapture
            }
            if (phoneCameraSource != null) {
                _sourceFallbackEvent.value = "Glasses camera connection lost. Switching to phone camera fallback."
                _activeSourceType.value = CameraSourceType.PHONE_CAMERAX
                _isSampleMode.value = false
                attachToActiveSource(phoneCameraSource)
                if (phoneCameraSource.connectionState.value !is CameraConnectionState.Connected) {
                    phoneCameraSource.connect()
                }
                val fbRes = phoneCameraSource.captureFrameForProfile(profile)
                syncSnapshotFrom(phoneCameraSource)
                return fbRes
            }
            syncSnapshotFrom(activeSource)
            return espCapture
        }

        if (activeType == CameraSourceType.PHONE_CAMERAX) {
            val http = esp32Source as? Esp32HttpCameraSource
            if (userPreferredEsp32 && http != null && http.isEsp32ApNearby()) {
                val recoverRes = http.connect()
                if (recoverRes.isSuccess) {
                    _activeSourceType.value = CameraSourceType.ESP32_WIFI
                    _isSampleMode.value = false
                    _sourceFallbackEvent.value = null
                    attachToActiveSource(esp32Source)
                    val espFrame = esp32Source.captureFrameForProfile(profile)
                    if (espFrame.isSuccess) {
                        StandaloneDiagnosticLog.log("CAM_REPO", "Auto-recovered ESP32-S3 during frame capture")
                        syncSnapshotFrom(esp32Source)
                        return espFrame
                    }
                }
            }
            if (activeSource.connectionState.value !is CameraConnectionState.Connected) {
                activeSource.connect()
            }
        }
        val result = activeSource.captureFrameForProfile(profile)
        syncSnapshotFrom(activeSource)
        return result
    }
}
