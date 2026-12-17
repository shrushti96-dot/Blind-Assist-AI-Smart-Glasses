package com.example.blindassistcompanion.domain.model

enum class CameraSourceType {
    PHONE_CAMERAX,
    ESP32_WIFI,
    SAMPLE_IMAGE
}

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
    val rotationDegrees: Int = 0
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
