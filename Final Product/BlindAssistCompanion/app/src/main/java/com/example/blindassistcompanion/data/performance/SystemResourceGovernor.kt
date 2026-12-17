package com.example.blindassistcompanion.data.performance

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.util.Log
import com.example.blindassistcompanion.data.speech.AndroidProcessMemorySampler
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class Stage3RuntimeMetrics(
    val cameraCaptureMs: Long? = null,
    val yoloLatencyMs: Long? = null,
    val ocrLatencyMs: Long? = null,
    val colorLatencyMs: Long? = null,
    val gemmaInitMs: Long? = null,
    val gemmaInferMs: Long? = null,
    val endToEndMs: Long? = null,
    val availPhysicalRamMb: Long = 0L,
    val totalPhysicalRamMb: Long = 0L,
    val isLowMemory: Boolean = false,
    val processPssKb: Long? = null,
    val processRssKb: Long? = null,
    val thermalStatusLabel: String = "Unknown",
    val activeEngineNote: String = "Idle"
)

/**
 * Coordinates 8 GB physical RAM governance, thermal checks, and measured latencies
 * without treating virtual RAM extensions as AI capacity.
 */
@Singleton
class SystemResourceGovernor @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val TAG = "NeuroEdgePerf"
        const val MIN_AVAIL_RAM_FOR_GEMMA_MB = 1_600L
    }

    private val _metrics = MutableStateFlow(sampleSystemSnapshot())
    val metrics: StateFlow<Stage3RuntimeMetrics> = _metrics.asStateFlow()

    fun sampleSystemSnapshot(note: String? = null): Stage3RuntimeMetrics {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)
        val availMb = mi.availMem / (1024L * 1024L)
        val totalMb = mi.totalMem / (1024L * 1024L)

        val memSnap = AndroidProcessMemorySampler.sample()
        val thermalLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            when (pm?.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "Nominal"
                PowerManager.THERMAL_STATUS_LIGHT -> "Light"
                PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
                PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
                PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
                PowerManager.THERMAL_STATUS_EMERGENCY,
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "Emergency"
                else -> "Unknown"
            }
        } else {
            "Unavailable"
        }

        val current = _metrics?.value ?: Stage3RuntimeMetrics()
        val updated = current.copy(
            availPhysicalRamMb = availMb,
            totalPhysicalRamMb = totalMb,
            isLowMemory = mi.lowMemory,
            processPssKb = memSnap.pssKb,
            processRssKb = memSnap.rssKb,
            thermalStatusLabel = thermalLabel,
            activeEngineNote = note ?: current.activeEngineNote
        )
        _metrics?.value = updated
        return updated
    }

    fun canLoadHeavyVisualModel(): Pair<Boolean, String?> {
        val snap = sampleSystemSnapshot()
        if (snap.thermalStatusLabel == "Severe" ||
            snap.thermalStatusLabel == "Critical" ||
            snap.thermalStatusLabel == "Emergency"
        ) {
            return false to "Device temperature is ${snap.thermalStatusLabel}; skipping heavy model load."
        }
        if (snap.isLowMemory || snap.availPhysicalRamMb < MIN_AVAIL_RAM_FOR_GEMMA_MB) {
            return false to "Available physical RAM (${snap.availPhysicalRamMb} MB) is below safe Gemma threshold (${MIN_AVAIL_RAM_FOR_GEMMA_MB} MB)."
        }
        return true to null
    }

    fun recordMeasurement(
        cameraCaptureMs: Long? = null,
        yoloMs: Long? = null,
        ocrMs: Long? = null,
        colorMs: Long? = null,
        gemmaInitMs: Long? = null,
        gemmaInferMs: Long? = null,
        endToEndMs: Long? = null,
        note: String? = null
    ) {
        val snap = sampleSystemSnapshot(note)
        _metrics.update {
            snap.copy(
                cameraCaptureMs = cameraCaptureMs ?: it.cameraCaptureMs,
                yoloLatencyMs = yoloMs ?: it.yoloLatencyMs,
                ocrLatencyMs = ocrMs ?: it.ocrLatencyMs,
                colorLatencyMs = colorMs ?: it.colorLatencyMs,
                gemmaInitMs = gemmaInitMs ?: it.gemmaInitMs,
                gemmaInferMs = gemmaInferMs ?: it.gemmaInferMs,
                endToEndMs = endToEndMs ?: it.endToEndMs
            )
        }
        val latest = _metrics.value
        runCatching {
            Log.d(
                TAG,
                "Perf cam=${latest.cameraCaptureMs}ms yolo=${latest.yoloLatencyMs}ms ocr=${latest.ocrLatencyMs}ms gemmaInit=${latest.gemmaInitMs}ms gemma=${latest.gemmaInferMs}ms e2e=${latest.endToEndMs}ms availRam=${latest.availPhysicalRamMb}MB rssKb=${latest.processRssKb} pssKb=${latest.processPssKb} thermal=${latest.thermalStatusLabel}"
            )
        }
    }
}
