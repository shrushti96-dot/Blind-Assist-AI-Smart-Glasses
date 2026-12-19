package com.example.blindassistcompanion.domain.hardware

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

enum class WakeWordState(val label: String) {
    UNAVAILABLE_NOT_INTEGRATED("Wake word engine not integrated"),
    READY("Ready"),
    LISTENING_FOREGROUND("Listening (Foreground)")
}

/**
 * Contract for future low-power wake-word detection.
 * Whisper must never be polled continuously in the background as a wake-word substitute,
 * and Android 16 prohibits silent background RECORD_AUDIO capture without explicit foreground consent.
 */
interface WakeWordEngine {
    val isSupported: Boolean
    val state: StateFlow<WakeWordState>
    val capabilityDescription: String
    fun startForegroundWakeWord(): Result<Unit>
    fun stopWakeWord()
}

@Singleton
class UnintegratedWakeWordEngine @Inject constructor() : WakeWordEngine {
    override val isSupported: Boolean = false
    private val _state = MutableStateFlow(WakeWordState.UNAVAILABLE_NOT_INTEGRATED)
    override val state: StateFlow<WakeWordState> = _state.asStateFlow()
    override val capabilityDescription: String =
        "Hands-free 'Hey Neuro' wake word is pending dedicated low-power keyword-spotting integration. Android 16 restricts silent background RECORD_AUDIO capture and full Whisper cannot poll continuously inside the 8 GB thermal/CPU budget; use the circular AI Assistant button or glasses media button."

    override fun startForegroundWakeWord(): Result<Unit> {
        return Result.failure(
            UnsupportedOperationException(
                "Wake word detection is not integrated yet. Use the Assistant button or Explore-by-Touch double-tap."
            )
        )
    }

    override fun stopWakeWord() {}
}

enum class GlassesConnectionState(val label: String) {
    DISCONNECTED("Disconnected"),
    CONNECTED("Connected")
}

sealed interface GlassesButtonEvent {
    data object MediaPlayPauseToggle : GlassesButtonEvent
    data object MediaStop : GlassesButtonEvent
}

interface BluetoothControlHandler {
    val glassesState: StateFlow<GlassesConnectionState>
    val glassesDeviceName: StateFlow<String?>
    val isMediaSessionActive: StateFlow<Boolean>
    val buttonCapabilityNote: String
    val buttonEvents: Flow<GlassesButtonEvent>

    fun refreshConnectedAudioDevices()
    fun preferBluetoothScoMicrophone(enabled: Boolean): Boolean = false
    fun startAssistiveMediaSession()
    fun stopAssistiveMediaSession()
    fun release()
}
