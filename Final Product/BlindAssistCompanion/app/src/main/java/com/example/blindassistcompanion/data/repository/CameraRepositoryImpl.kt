package com.example.blindassistcompanion.data.repository

import com.example.blindassistcompanion.data.camera.Esp32CameraSourcePlaceholder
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
    private val scope: CoroutineScope
) : CameraRepository {

    @Inject
    constructor(
        esp32Source: Esp32CameraSourcePlaceholder,
        sampleSource: SampleImageCameraSource
    ) : this(
        esp32Source = esp32Source,
        sampleSource = sampleSource,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    )

    private val _activeSourceType = MutableStateFlow(CameraSourceType.ESP32_WIFI)
    override val activeSourceType: StateFlow<CameraSourceType> = _activeSourceType.asStateFlow()

    private val _connectionState = MutableStateFlow(esp32Source.connectionState.value)
    override val connectionState: StateFlow<CameraConnectionState> = _connectionState.asStateFlow()

    private val _latestFrame = MutableStateFlow(esp32Source.latestFrame.value)
    override val latestFrame: StateFlow<CameraFrame?> = _latestFrame.asStateFlow()

    private val _measuredFps = MutableStateFlow(esp32Source.measuredFps.value)
    override val measuredFps: StateFlow<Float?> = _measuredFps.asStateFlow()

    private val _measuredLatencyMs = MutableStateFlow(esp32Source.measuredLatencyMs.value)
    override val measuredLatencyMs: StateFlow<Long?> = _measuredLatencyMs.asStateFlow()

    private val _isSampleMode = MutableStateFlow(false)
    override val isSampleMode: StateFlow<Boolean> = _isSampleMode.asStateFlow()

    private var observerJobs: List<Job> = emptyList()

    init {
        attachToActiveSource(esp32Source)
    }

    private fun sourceFor(type: CameraSourceType): CameraSource = when (type) {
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
        val source = sourceFor(_activeSourceType.value)
        val result = source.captureFrame()
        syncSnapshotFrom(source)
        return result
    }
}
