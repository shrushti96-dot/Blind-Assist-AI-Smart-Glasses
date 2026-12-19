package com.example.blindassistcompanion.data.repository

import com.example.blindassistcompanion.data.camera.Esp32CameraSourcePlaceholder
import com.example.blindassistcompanion.data.camera.Esp32HttpCameraSource
import com.example.blindassistcompanion.data.camera.PhoneCameraSource
import com.example.blindassistcompanion.data.camera.SampleImageCameraSource
import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.model.CameraFrame
import com.example.blindassistcompanion.domain.model.CameraSourceType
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
        if (current != sourceType) {
            sourceFor(current).disconnect()
            _activeSourceType.value = sourceType
            _isSampleMode.value = (sourceType == CameraSourceType.SAMPLE_IMAGE)
            attachToActiveSource(sourceFor(sourceType))
        }
        return Result.success(Unit)
    }

    override suspend fun connect(): Result<Unit> {
        val source = sourceFor(_activeSourceType.value)
        val result = source.connect()
        syncSnapshotFrom(source)
        return result
    }

    override suspend fun disconnect(): Result<Unit> {
        val source = sourceFor(_activeSourceType.value)
        val result = source.disconnect()
        syncSnapshotFrom(source)
        return result
    }

    override suspend fun captureLatestFrame(): Result<CameraFrame> {
        val activeType = _activeSourceType.value
        val activeSource = sourceFor(activeType)
        if (activeType == CameraSourceType.ESP32_WIFI &&
            activeSource.connectionState.value !is CameraConnectionState.Connected &&
            phoneCameraSource != null
        ) {
            // Ensure disconnected optional ESP32 hardware never blocks local phone-camera vision.
            selectSource(CameraSourceType.PHONE_CAMERAX)
            if (phoneCameraSource.connectionState.value !is CameraConnectionState.Connected) {
                phoneCameraSource.connect()
            }
            val result = phoneCameraSource.captureFrame()
            syncSnapshotFrom(phoneCameraSource)
            return result
        }
        if (activeType == CameraSourceType.PHONE_CAMERAX &&
            activeSource.connectionState.value !is CameraConnectionState.Connected
        ) {
            activeSource.connect()
        }
        val result = activeSource.captureFrame()
        syncSnapshotFrom(activeSource)
        return result
    }

    override suspend fun captureHighResStill(): Result<CameraFrame> {
        val activeType = _activeSourceType.value
        val activeSource = sourceFor(activeType)
        if (activeType == CameraSourceType.ESP32_WIFI &&
            activeSource.connectionState.value !is CameraConnectionState.Connected &&
            phoneCameraSource != null
        ) {
            selectSource(CameraSourceType.PHONE_CAMERAX)
            if (phoneCameraSource.connectionState.value !is CameraConnectionState.Connected) {
                phoneCameraSource.connect()
            }
            val result = phoneCameraSource.captureHighResStill()
            syncSnapshotFrom(phoneCameraSource)
            return result
        }
        if (activeType == CameraSourceType.PHONE_CAMERAX &&
            activeSource.connectionState.value !is CameraConnectionState.Connected
        ) {
            activeSource.connect()
        }
        val result = activeSource.captureHighResStill()
        syncSnapshotFrom(activeSource)
        return result
    }
}
