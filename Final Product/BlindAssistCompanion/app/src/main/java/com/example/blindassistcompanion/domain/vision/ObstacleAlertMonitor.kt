package com.example.blindassistcompanion.domain.vision

import com.example.blindassistcompanion.data.performance.SystemResourceGovernor
import com.example.blindassistcompanion.domain.audio.AudioArbitrator
import com.example.blindassistcompanion.domain.audio.AudioPriority
import com.example.blindassistcompanion.domain.audio.HapticCue
import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.model.CameraQualityProfile
import com.example.blindassistcompanion.domain.model.CameraSourceType
import com.example.blindassistcompanion.domain.model.ImageLightingClass
import com.example.blindassistcompanion.domain.performance.PipelineProfiler
import com.example.blindassistcompanion.domain.performance.PipelineStage
import com.example.blindassistcompanion.domain.repository.CameraRepository
import com.example.blindassistcompanion.domain.repository.TtsPreferencesRepository
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.UnifiedLanguageManager
import com.example.blindassistcompanion.domain.speech.WarningTemplateKey
import com.example.blindassistcompanion.domain.speech.WarningTemplates
import kotlinx.coroutines.CancellationException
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
import javax.inject.Inject
import javax.inject.Singleton

data class ObstacleEvaluation(
    val detectedObject: DetectedObject,
    val isApproaching: Boolean = false
)

/**
 * Pure temporal consistency, approaching-object escalation, and duplicate-suppression filter
 * for continuous obstacle alerts. Requires immediate 1-frame trigger for center high-priority hazards
 * so urgent walking alerts finish well under 500 ms.
 */
class ObstacleTemporalTracker(
    private val minConsecutiveFrames: Int = 2,
    private val duplicateCooldownMs: Long = 3_800L,
    private val minConfidence: Float = 0.45f
) {
    private val highPriorityCenterLabels = setOf(
        "person", "car", "motorcycle", "bicycle", "bus", "truck",
        "chair", "couch", "dining table", "bench", "dog", "potted plant", "suitcase"
    )
    private val consecutiveCounts = mutableMapOf<Pair<String, HorizontalZone>, Int>()
    private val lastAnnouncedMs = mutableMapOf<Pair<String, HorizontalZone>, Long>()
    private val lastAnnouncedArea = mutableMapOf<Pair<String, HorizontalZone>, Float>()

    fun evaluateFrame(
        objects: List<DetectedObject>,
        nowEpochMs: Long
    ): DetectedObject? = evaluateMotionFrame(objects, nowEpochMs)?.detectedObject

    fun evaluateMotionFrame(
        objects: List<DetectedObject>,
        nowEpochMs: Long
    ): ObstacleEvaluation? {
        val currentKeys = objects
            .filter { it.confidence >= minConfidence }
            .map { it.label to it.zone }
            .toSet()

        // Decay/clear unseen pairs
        val iterator = consecutiveCounts.keys.iterator()
        while (iterator.hasNext()) {
            val k = iterator.next()
            if (k !in currentKeys) {
                iterator.remove()
            }
        }

        val confirmed = mutableListOf<ObstacleEvaluation>()
        for (obj in objects) {
            if (obj.confidence < minConfidence) continue
            val key = obj.label to obj.zone
            val count = (consecutiveCounts[key] ?: 0) + 1
            consecutiveCounts[key] = count

            val w = (obj.box.right - obj.box.left).coerceAtLeast(0f)
            val h = (obj.box.bottom - obj.box.top).coerceAtLeast(0f)
            val area = w * h
            val urgentCenter = obj.zone == HorizontalZone.CENTER &&
                (area >= 0.14f || (obj.label.lowercase() in highPriorityCenterLabels && obj.confidence >= 0.48f))
            val requiredFrames = if (urgentCenter) 1 else minConsecutiveFrames

            if (count >= requiredFrames) {
                val lastMs = lastAnnouncedMs[key]
                val prevArea = lastAnnouncedArea[key] ?: 0f
                val isEscalating = prevArea > 0.01f && area >= prevArea * 1.35f && obj.zone == HorizontalZone.CENTER
                if (lastMs == null || (nowEpochMs - lastMs) >= duplicateCooldownMs || isEscalating) {
                    confirmed.add(ObstacleEvaluation(obj, isEscalating))
                }
            }
        }

        // Prioritize approaching/CENTER hazards ahead of left/right detections, then highest confidence.
        val top = confirmed.sortedWith(
            compareByDescending<ObstacleEvaluation> { it.isApproaching }
                .thenByDescending { it.detectedObject.zone == HorizontalZone.CENTER }
                .thenByDescending { it.detectedObject.confidence }
        ).firstOrNull()

        if (top != null) {
            val obj = top.detectedObject
            val key = obj.label to obj.zone
            lastAnnouncedMs[key] = nowEpochMs
            lastAnnouncedArea[key] = ((obj.box.right - obj.box.left).coerceAtLeast(0f)) *
                ((obj.box.bottom - obj.box.top).coerceAtLeast(0f))
        }
        return top
    }

    fun reset() {
        consecutiveCounts.clear()
        lastAnnouncedMs.clear()
        lastAnnouncedArea.clear()
    }
}

/**
 * Bounded foreground camera obstacle monitor backed by EfficientDet-Lite0 / LiteRT.
 * Adapts cadence to thermal/RAM telemetry, suppresses duplicates, and announces direction honestly
 * without claiming distance in meters or route safety.
 */
@Singleton
class ObstacleAlertMonitor @Inject constructor(
    private val cameraRepository: CameraRepository,
    private val objectDetector: LocalObjectDetector,
    private val audioArbitrator: AudioArbitrator,
    private val resourceGovernor: SystemResourceGovernor,
    private val ttsPreferencesRepository: TtsPreferencesRepository,
    private val unifiedLanguageManager: UnifiedLanguageManager = UnifiedLanguageManager(ttsPreferencesRepository)
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val tracker = ObstacleTemporalTracker()
    private var monitorJob: Job? = null

    private val _isMonitoring = MutableStateFlow(false)
    val isMonitoring: StateFlow<Boolean> = _isMonitoring.asStateFlow()

    private val _lastAlertSummary = MutableStateFlow<String?>(null)
    val lastAlertSummary: StateFlow<String?> = _lastAlertSummary.asStateFlow()

    fun toggleMonitoring(): Boolean {
        return if (_isMonitoring.value) {
            stopMonitoring(announce = true)
            false
        } else {
            startMonitoring()
            true
        }
    }

    fun startMonitoring() {
        if (_isMonitoring.value) return
        val locale = unifiedLanguageManager.resolveInteractionLocale()
        val initRes = objectDetector.ensureInitialized()
        if (initRes.isFailure) {
            val msg = "Obstacle detector model failed to initialize."
            _lastAlertSummary.value = msg
            audioArbitrator.announce(AudioPriority.ASSISTANT_RESPONSE, msg, locale, HapticCue.ATTENTION)
            return
        }

        tracker.reset()
        _isMonitoring.value = true
        val startMsg = when (locale) {
            SupportedTtsLocale.EN_IN -> "Obstacle alerts started using local camera detection."
            SupportedTtsLocale.HI_IN -> "स्थानीय कैमरा बाधा चेतावनी शुरू हो गई है।"
            SupportedTtsLocale.MR_IN -> "स्थानिक कॅमेरा अडथळा सूचना सुरू झाली आहे."
        }
        _lastAlertSummary.value = startMsg
        audioArbitrator.announce(AudioPriority.ASSISTANT_RESPONSE, startMsg, locale, HapticCue.LISTENING_START)

        monitorJob = scope.launch {
            var lastLightingWarnMs = 0L
            var lowLightBoostSent = false
            if (cameraRepository.activeSourceType.value != CameraSourceType.SAMPLE_IMAGE &&
                (cameraRepository.activeSourceType.value != CameraSourceType.ESP32_WIFI ||
                    cameraRepository.connectionState.value !is CameraConnectionState.Connected)
            ) {
                cameraRepository.beginAssistiveCameraSession()
            }
            cameraRepository.setContinuousMonitorStreaming(true)
            try {
                while (isActive && _isMonitoring.value) {
                    val loopStartNs = PipelineProfiler.nowNs()
                    val activeLocale = unifiedLanguageManager.resolveInteractionLocale()
                    val sys = resourceGovernor.sampleSystemSnapshot("Obstacle Alert Monitor")
                    if (sys.thermalStatusLabel == "Severe" ||
                        sys.thermalStatusLabel == "Critical" ||
                        sys.thermalStatusLabel == "Emergency"
                    ) {
                        val thermMsg = when (activeLocale) {
                            SupportedTtsLocale.EN_IN -> "Obstacle alerts paused due to high device temperature."
                            SupportedTtsLocale.HI_IN -> "अधिक तापमान के कारण बाधा चेतावनी रोक दी गई है।"
                            SupportedTtsLocale.MR_IN -> "जास्त तापमानामुळे अडथळा सूचना थांबवली आहे."
                        }
                        _lastAlertSummary.value = thermMsg
                        audioArbitrator.announce(AudioPriority.DEVICE_FAILURE, thermMsg, activeLocale, HapticCue.ATTENTION)
                        break
                    }

                    val frameRes = cameraRepository.captureLatestMonitorFrame()
                    cameraRepository.consumeSourceFallbackEvent()?.let {
                        val fbMsg = when (activeLocale) {
                            SupportedTtsLocale.EN_IN -> "Glasses camera disconnected. Switched obstacle monitor to phone camera."
                            SupportedTtsLocale.HI_IN -> "चश्मे का कैमरा डिस्कनेक्ट हो गया। फोन कैमरा से बाधा जांच चल रही है।"
                            SupportedTtsLocale.MR_IN -> "चष्म्याचा कॅमेरा डिस्कनेक्ट झाला. फोन कॅमेऱ्याने तपासणी सुरू आहे."
                        }
                        audioArbitrator.announce(AudioPriority.DEVICE_FAILURE, fbMsg, activeLocale, HapticCue.ATTENTION)
                    }
                    val frame = frameRes.getOrNull()
                    if (frame == null || frame.imageBytes.isEmpty()) {
                        audioArbitrator.announce(
                            AudioPriority.DEVICE_FAILURE,
                            WarningTemplates.get(WarningTemplateKey.CAMERA_DISCONNECTED, activeLocale),
                            activeLocale,
                            HapticCue.ATTENTION
                        )
                        break
                    }

                    val nowMs = System.currentTimeMillis()
                    val lighting = ImageQualityAnalyzer.analyzeJpegOrBitmapBytes(frame.imageBytes)
                    if (lighting != null && lighting.lightingClass != ImageLightingClass.ADEQUATE) {
                        if (!lowLightBoostSent) {
                            lowLightBoostSent = true
                            cameraRepository.configureEsp32LowLight(true)
                        }
                        if (lighting.lightingClass == ImageLightingClass.SEVERELY_LIMITED) {
                            if (nowMs - lastLightingWarnMs >= 10_000L) {
                                lastLightingWarnMs = nowMs
                                val warn = ImageQualityAnalyzer.localizedWarning(lighting.lightingClass, activeLocale)!!
                                _lastAlertSummary.value = warn
                                audioArbitrator.announce(AudioPriority.OBSTACLE_WARNING, warn, activeLocale, HapticCue.ATTENTION)
                            }
                            delay(800L)
                            continue
                        }
                    } else if (lowLightBoostSent) {
                        lowLightBoostSent = false
                        cameraRepository.configureEsp32LowLight(false)
                    }

                    val detRes = objectDetector.detectObjects(frame.imageBytes)
                    val det = detRes.getOrNull()
                    if (det != null) {
                        val obsE2eMs = PipelineProfiler.elapsedMsSince(loopStartNs)
                        PipelineProfiler.record(PipelineStage.YOLO_INFER, det.latencyMs, isCold = false)
                        PipelineProfiler.record(PipelineStage.OBSTACLE_E2E, obsE2eMs, isCold = false)
                        resourceGovernor.recordMeasurement(
                            yoloMs = det.latencyMs,
                            endToEndMs = obsE2eMs,
                            note = "${det.modelName} (${frame.sourceType.name})"
                        )
                        val eval = tracker.evaluateMotionFrame(det.objects, System.currentTimeMillis())
                        if (eval != null) {
                            val spoken = formatObstacleWarning(eval.detectedObject, activeLocale, eval.isApproaching)
                            _lastAlertSummary.value = spoken
                            audioArbitrator.announce(
                                AudioPriority.OBSTACLE_WARNING,
                                spoken,
                                activeLocale,
                                HapticCue.URGENT_WARNING
                            )
                        }
                    }

                    val delayMs = when {
                        sys.thermalStatusLabel == "Moderate" || sys.availPhysicalRamMb < 1_800L -> 450L
                        else -> 35L
                    }
                    delay(delayMs)
                }
            } catch (_: CancellationException) {
            } finally {
                cameraRepository.setContinuousMonitorStreaming(false)
                _isMonitoring.value = false
                tracker.reset()
            }
        }
    }

    fun stopMonitoring(announce: Boolean = true) {
        monitorJob?.cancel()
        monitorJob = null
        _isMonitoring.value = false
        tracker.reset()
        if (announce) {
            val locale = unifiedLanguageManager.resolveInteractionLocale()
            val msg = when (locale) {
                SupportedTtsLocale.EN_IN -> "Obstacle alerts stopped."
                SupportedTtsLocale.HI_IN -> "बाधा चेतावनी बंद कर दी गई है।"
                SupportedTtsLocale.MR_IN -> "अडथळा सूचना थांबवली आहे."
            }
            _lastAlertSummary.value = msg
            audioArbitrator.announce(AudioPriority.ASSISTANT_RESPONSE, msg, locale, HapticCue.STOPPED)
        }
    }

    private fun formatObstacleWarning(
        obj: DetectedObject,
        locale: SupportedTtsLocale,
        isApproaching: Boolean = false
    ): String {
        val isUpperBodyHazard = obj.box.top < 0.42f && obj.box.bottom < 0.72f
        return when (locale) {
            SupportedTtsLocale.EN_IN -> when {
                isApproaching && obj.zone == HorizontalZone.CENTER -> "${obj.label} approaching ahead."
                isUpperBodyHazard && obj.zone == HorizontalZone.CENTER -> "${obj.label} overhead ahead."
                isUpperBodyHazard && obj.zone == HorizontalZone.LEFT -> "${obj.label} high on your left."
                isUpperBodyHazard && obj.zone == HorizontalZone.RIGHT -> "${obj.label} high on your right."
                obj.zone == HorizontalZone.CENTER -> "${obj.label} ahead."
                obj.zone == HorizontalZone.LEFT -> "${obj.label} on your left."
                else -> "${obj.label} on your right."
            }
            SupportedTtsLocale.HI_IN -> when {
                isApproaching && obj.zone == HorizontalZone.CENTER -> "सावधान, ${obj.label} सीधे आगे आ रहा है।"
                isUpperBodyHazard && obj.zone == HorizontalZone.CENTER -> "सावधान, सामने ऊंचाई पर ${obj.label} है।"
                obj.zone == HorizontalZone.CENTER -> "सावधान, सामने ${obj.label} है।"
                obj.zone == HorizontalZone.LEFT -> "बाईं ओर ${obj.label} है।"
                else -> "दाईं ओर ${obj.label} है।"
            }
            SupportedTtsLocale.MR_IN -> when {
                isApproaching && obj.zone == HorizontalZone.CENTER -> "सावधान, ${obj.label} समोर जवळ येत आहे."
                isUpperBodyHazard && obj.zone == HorizontalZone.CENTER -> "सावधान, समोर उंचावर ${obj.label} आहे."
                obj.zone == HorizontalZone.CENTER -> "सावधान, समोर ${obj.label} आहे."
                obj.zone == HorizontalZone.LEFT -> "डाव्या बाजूला ${obj.label} आहे."
                else -> "उजव्या बाजूला ${obj.label} आहे."
            }
        }
    }
}
