package com.example.blindassistcompanion.domain.model

enum class CameraSourceType {
    PHONE_CAMERAX,
    ESP32_WIFI,
    SAMPLE_IMAGE
}

enum class Esp32LifecycleState(val label: String) {
    STANDBY("Standby"),
    CONNECTING("Connecting"),
    INITIALIZING("Initializing"),
    READY("Ready"),
    CAPTURING("Capturing"),
    LOW_LIGHT("Low Light"),
    DISCONNECTED("Disconnected"),
    ERROR("Error")
}

enum class CameraQualityProfile(
    val wireName: String,
    val targetWidth: Int,
    val targetHeight: Int
) {
    PERFORMANCE("performance", 640, 480),
    BALANCED("balanced", 800, 600),
    READING("reading", 1600, 1200),
    DETAILED("detailed", 2048, 1536)
}

enum class ImageLightingClass(val label: String) {
    ADEQUATE("Adequate lighting"),
    LOW_LIGHT("Low light"),
    SEVERELY_LIMITED("Severely limited visibility")
}

data class ImageQualityAssessment(
    val lightingClass: ImageLightingClass,
    val meanLuminance: Float,
    val contrastStdDev: Float,
    val clippedHighlightFraction: Float,
    val darkFraction: Float,
    val sharpnessScore: Float,
    val isUsableForVision: Boolean
)

sealed class CameraConnectionState {
    data object Disconnected : CameraConnectionState()
    data object Connecting : CameraConnectionState()
    data object Connected : CameraConnectionState()
    data class Error(val message: String) : CameraConnectionState()
}

data class CameraFrame(
    val imageBytes: ByteArray,
    val width: Int,
    val height: Int,
    val capturedAtEpochMs: Long?,
    val receivedAtEpochMs: Long,
    val sourceType: CameraSourceType,
    val isTestSample: Boolean,
    val rotationDegrees: Int = 0,
    val sequenceNumber: Long? = null,
    val qualityProfile: CameraQualityProfile = CameraQualityProfile.BALANCED
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as CameraFrame

        if (!imageBytes.contentEquals(other.imageBytes)) return false
        if (width != other.width) return false
        if (height != other.height) return false
        if (capturedAtEpochMs != other.capturedAtEpochMs) return false
        if (receivedAtEpochMs != other.receivedAtEpochMs) return false
        if (sourceType != other.sourceType) return false
        if (isTestSample != other.isTestSample) return false

        return true
    }

    override fun hashCode(): Int {
        var result = imageBytes.contentHashCode()
        result = 31 * result + width
        result = 31 * result + height
        result = 31 * result + (capturedAtEpochMs?.hashCode() ?: 0)
        result = 31 * result + receivedAtEpochMs.hashCode()
        result = 31 * result + sourceType.hashCode()
        result = 31 * result + isTestSample.hashCode()
        return result
    }
}

data class SystemStatusSnapshot(
    val cameraState: CameraConnectionState = CameraConnectionState.Disconnected,
    val sourceType: CameraSourceType = CameraSourceType.ESP32_WIFI,
    val isSampleTestMode: Boolean = false,
    val cameraFps: Float? = null,
    val cameraLatencyMs: Long? = null,
    val batteryPercent: Int? = null,
    val aiEngineStatus: String = "Not configured"
)
