package com.example.blindassistcompanion.domain.performance

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.ceil

enum class PipelineStage(val key: String) {
    APP_LAUNCH_TO_ESP32("app_launch_to_esp32_ms"),
    ESP32_CONNECT("esp32_connect_ms"),
    CAMERA_INIT("camera_init_ms"),
    MIC_ACTIVATE("mic_activate_ms"),
    SPEECH_ENDPOINT("speech_endpoint_ms"),
    STT_PROCESS("stt_process_ms"),
    INTENT_ROUTE("intent_route_ms"),
    CAMERA_REQUEST("camera_request_ms"),
    IMAGE_TRANSFER("image_transfer_ms"),
    JPEG_DECODE("jpeg_decode_ms"),
    IMAGE_PREPROCESS("image_preprocess_ms"),
    MODEL_INIT("model_init_ms"),
    AI_INFER("ai_infer_ms"),
    FIRST_TOKEN("first_token_ms"),
    FIRST_SENTENCE("first_sentence_ms"),
    FIRST_AUDIBLE_TTS("first_audible_tts_ms"),
    COMPLETE_E2E("complete_e2e_ms"),
    YOLO_INFER("yolo_infer_ms"),
    OBSTACLE_E2E("obstacle_e2e_ms"),
    OCR_E2E("ocr_e2e_ms")
}

data class StageLatencyStats(
    val stage: PipelineStage,
    val count: Int,
    val coldMs: Long?,
    val warmMedianMs: Long?,
    val warmP95Ms: Long?,
    val overallMedianMs: Long,
    val overallP95Ms: Long,
    val minMs: Long,
    val maxMs: Long
)

/**
 * Thread-safe monotonic latency profiler tracking cold vs warm execution and median/P95 percentiles.
 */
object PipelineProfiler {
    private const val MAX_SAMPLES_PER_STAGE = 200
    private val samples = ConcurrentHashMap<PipelineStage, CopyOnWriteArrayList<SampleRecord>>()
    private val processStartNs: Long = System.nanoTime()

    private data class SampleRecord(val elapsedMs: Long, val isCold: Boolean)

    fun nowNs(): Long = System.nanoTime()

    fun elapsedMsSince(startNs: Long): Long = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)

    fun elapsedMsSinceProcessStart(): Long = elapsedMsSince(processStartNs)

    fun record(stage: PipelineStage, durationMs: Long, isCold: Boolean = false) {
        val list = samples.getOrPut(stage) { CopyOnWriteArrayList() }
        if (list.size >= MAX_SAMPLES_PER_STAGE) {
            list.removeAt(0)
        }
        list.add(SampleRecord(durationMs.coerceAtLeast(0L), isCold))
    }

    fun statsFor(stage: PipelineStage): StageLatencyStats? {
        val list = samples[stage]?.toList().orEmpty()
        if (list.isEmpty()) return null
        val all = list.map { it.elapsedMs }.sorted()
        val warm = list.filter { !it.isCold }.map { it.elapsedMs }.sorted()
        val coldVal = list.firstOrNull { it.isCold }?.elapsedMs
        return StageLatencyStats(
            stage = stage,
            count = all.size,
            coldMs = coldVal,
            warmMedianMs = if (warm.isNotEmpty()) percentile(warm, 50) else null,
            warmP95Ms = if (warm.isNotEmpty()) percentile(warm, 95) else null,
            overallMedianMs = percentile(all, 50),
            overallP95Ms = percentile(all, 95),
            minMs = all.first(),
            maxMs = all.last()
        )
    }

    fun snapshotAll(): List<StageLatencyStats> = PipelineStage.entries.mapNotNull { statsFor(it) }

    fun formatCompactSummary(): String = snapshotAll().joinToString(" | ") { s ->
        val warmTxt = s.warmMedianMs?.let { "warmMed=${it}ms" } ?: "med=${s.overallMedianMs}ms"
        "${s.stage.key}: n=${s.count} $warmTxt p95=${s.overallP95Ms}ms"
    }

    fun reset() {
        samples.clear()
    }

    private fun percentile(sorted: List<Long>, p: Int): Long {
        if (sorted.isEmpty()) return 0L
        val idx = (ceil((p / 100.0) * sorted.size).toInt() - 1).coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }
}
