package com.example.blindassistcompanion.data.performance

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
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

enum class DeviceOperatingMode(val label: String) {
    ESSENTIAL_LOCAL("Essential Local Mode"),
    ENHANCED_LOCAL_GEMMA("Enhanced Local Mode (Gemma)"),
    ONLINE_HYBRID("Online Hybrid Mode")
}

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
    val peakProcessPssKb: Long? = null,
    val peakProcessRssKb: Long? = null,
    val thermalStatusLabel: String = "Unknown",
    val peakThermalStatusLabel: String = "Unknown",
    val batteryPercent: Int? = null,
    val batteryTempC: Float? = null,
    val batteryCurrentMa: Int? = null,
    val isBatteryCharging: Boolean = false,
    val batteryDrainSinceLaunchPct: Int? = null,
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
        const val MIN_TOTAL_PHYSICAL_RAM_FOR_GEMMA_MB = 5_500L
    }

    fun evaluateCapabilityMode(
        isGemmaReady: Boolean,
        isOnline: Boolean,
        hasCloudEnhancementsConfigured: Boolean
    ): DeviceOperatingMode {
        val snap = sampleSystemSnapshot()
        val hardwareAllowsGemma = snap.totalPhysicalRamMb >= MIN_TOTAL_PHYSICAL_RAM_FOR_GEMMA_MB &&
            snap.availPhysicalRamMb >= MIN_AVAIL_RAM_FOR_GEMMA_MB &&
            !snap.isLowMemory
        return when {
            isOnline && hasCloudEnhancementsConfigured -> DeviceOperatingMode.ONLINE_HYBRID
            isGemmaReady && hardwareAllowsGemma -> DeviceOperatingMode.ENHANCED_LOCAL_GEMMA
            else -> DeviceOperatingMode.ESSENTIAL_LOCAL
        }
    }

    private var peakPssKb: Long? = null
    private var peakRssKb: Long? = null
    private var peakThermalOrdinal: Int = -1
    private var initialBatteryPct: Int? = null

    private val _metrics = MutableStateFlow(sampleSystemSnapshot())
    val metrics: StateFlow<Stage3RuntimeMetrics> = _metrics.asStateFlow()

    fun sampleSystemSnapshot(note: String? = null): Stage3RuntimeMetrics {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)
        val availMb = mi.availMem / (1024L * 1024L)
        val totalMb = mi.totalMem / (1024L * 1024L)

        val memSnap = AndroidProcessMemorySampler.sample()
        memSnap.pssKb?.let { p -> peakPssKb = maxOf(peakPssKb ?: p, p) }
        memSnap.rssKb?.let { r -> peakRssKb = maxOf(peakRssKb ?: r, r) }

        val thermalOrdinal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.currentThermalStatus ?: -1
        } else {
            -1
        }
        if (thermalOrdinal > peakThermalOrdinal) {
            peakThermalOrdinal = thermalOrdinal
        }

        val thermalLabel = formatThermalOrdinal(thermalOrdinal)
        val peakThermalLabel = formatThermalOrdinal(peakThermalOrdinal)

        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val capFromBm = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            ?.takeIf { it in 0..100 }
        val levelExtra = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scaleExtra = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val pct = capFromBm ?: if (levelExtra >= 0 && scaleExtra > 0) ((levelExtra * 100f) / scaleExtra).toInt() else null
        if (pct != null && initialBatteryPct == null) {
            initialBatteryPct = pct
        }
        val drainPct = if (pct != null && initialBatteryPct != null) {
            maxOf(0, initialBatteryPct!! - pct)
        } else null
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val tempC = if (tempTenths != Int.MIN_VALUE && tempTenths > -500) tempTenths / 10f else null
        val plugged = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val currentUa = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            ?.takeIf { it != Int.MIN_VALUE && it != 0 }
        val currentMa = currentUa?.let { it / 1000 }

        val current = _metrics?.value ?: Stage3RuntimeMetrics()
        val updated = current.copy(
            availPhysicalRamMb = availMb,
            totalPhysicalRamMb = totalMb,
            isLowMemory = mi.lowMemory,
            processPssKb = memSnap.pssKb,
            processRssKb = memSnap.rssKb,
            peakProcessPssKb = peakPssKb ?: memSnap.pssKb,
            peakProcessRssKb = peakRssKb ?: memSnap.rssKb,
            thermalStatusLabel = thermalLabel,
            peakThermalStatusLabel = peakThermalLabel,
            batteryPercent = pct,
            batteryTempC = tempC,
            batteryCurrentMa = currentMa,
            isBatteryCharging = plugged != 0,
            batteryDrainSinceLaunchPct = drainPct,
            activeEngineNote = note ?: current.activeEngineNote
        )
        _metrics?.value = updated
        return updated
    }

    private fun formatThermalOrdinal(ordinal: Int): String = when (ordinal) {
        PowerManager.THERMAL_STATUS_NONE -> "Nominal"
        PowerManager.THERMAL_STATUS_LIGHT -> "Light"
        PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
        PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
        PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
        PowerManager.THERMAL_STATUS_EMERGENCY,
        PowerManager.THERMAL_STATUS_SHUTDOWN -> "Emergency"
        else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) "Unknown" else "Unavailable"
    }

    fun canLoadHeavyVisualModel(): Pair<Boolean, String?> {
        val snap = sampleSystemSnapshot()
        if (snap.totalPhysicalRamMb in 1L until MIN_TOTAL_PHYSICAL_RAM_FOR_GEMMA_MB) {
            return false to "Device physical RAM (${snap.totalPhysicalRamMb} MB) runs in Essential Mode (< ${MIN_TOTAL_PHYSICAL_RAM_FOR_GEMMA_MB} MB); Gemma disabled safely."
        }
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
