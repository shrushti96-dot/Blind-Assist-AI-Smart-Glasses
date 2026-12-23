package com.example.blindassistcompanion.domain.audio

import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import kotlinx.coroutines.flow.StateFlow

/**
 * Strict 5-tier audio arbitration hierarchy. Lower rank value = higher urgency.
 */
enum class AudioPriority(val rank: Int, val label: String) {
    EMERGENCY(1, "Emergency Feedback"),
    OBSTACLE_WARNING(2, "Urgent Obstacle Warning"),
    DEVICE_FAILURE(3, "Device Failure Alert"),
    ASSISTANT_RESPONSE(4, "Assistant Response"),
    GENERAL_FEEDBACK(5, "General Feedback")
}

enum class HapticCue {
    NONE,
    LISTENING_START,
    ATTENTION,
    URGENT_WARNING,
    STOPPED
}

fun interface FeedbackCuePlayer {
    fun playCue(cue: HapticCue)
}

interface AudioArbitrator {
    val activePriority: StateFlow<AudioPriority?>
    val isSpeaking: StateFlow<Boolean>
    val lastSpokenMessage: StateFlow<String?>
    val isBluetoothAudioConnected: StateFlow<Boolean>
    val bluetoothDeviceName: StateFlow<String?>
    val speakerFallbackEnabled: StateFlow<Boolean>

    fun setSpeakerFallbackEnabled(enabled: Boolean)
    fun updateBluetoothAudioState(connected: Boolean, deviceName: String? = null)

    fun announce(
        priority: AudioPriority,
        text: String,
        locale: SupportedTtsLocale,
        hapticCue: HapticCue = HapticCue.NONE
    ): Boolean

    suspend fun announceAndAwait(
        priority: AudioPriority,
        text: String,
        locale: SupportedTtsLocale,
        hapticCue: HapticCue = HapticCue.NONE
    ): Boolean

    suspend fun announceQueuedChunkAndAwait(
        priority: AudioPriority,
        text: String,
        locale: SupportedTtsLocale,
        flushQueue: Boolean = false
    ): Boolean = announceAndAwait(priority, text, locale, HapticCue.NONE)

    fun playFeedbackCue(cue: HapticCue) {}

    fun repeatLastResponse(locale: SupportedTtsLocale): Boolean
    suspend fun repeatLastResponseAndAwait(locale: SupportedTtsLocale): Boolean = repeatLastResponse(locale)
    fun setRepeatableResponse(text: String?, locale: SupportedTtsLocale) {}
    fun interruptAndClear()
}
