package com.example.blindassistcompanion.data.hardware

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import com.example.blindassistcompanion.domain.audio.AudioArbitrator
import com.example.blindassistcompanion.domain.hardware.BluetoothControlHandler
import com.example.blindassistcompanion.domain.hardware.GlassesButtonEvent
import com.example.blindassistcompanion.domain.hardware.GlassesConnectionState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Monitors Bluetooth audio output connection state and provides standard Android MediaSession
 * hooks during user-initiated assistive sessions.
 * Does not claim support for proprietary ZOSMIC single/double/long-press gestures until hardware-verified.
 */
@Singleton
class AndroidMediaButtonGlassesHandler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val audioArbitrator: AudioArbitrator
) : BluetoothControlHandler {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _glassesState = MutableStateFlow(GlassesConnectionState.DISCONNECTED)
    override val glassesState: StateFlow<GlassesConnectionState> = _glassesState.asStateFlow()

    private val _glassesDeviceName = MutableStateFlow<String?>(null)
    override val glassesDeviceName: StateFlow<String?> = _glassesDeviceName.asStateFlow()

    private val _isMediaSessionActive = MutableStateFlow(false)
    override val isMediaSessionActive: StateFlow<Boolean> = _isMediaSessionActive.asStateFlow()

    override val buttonCapabilityNote: String =
        "MediaSession transport ready for foreground sessions. Custom ZOSMIC single/double/long-press button gestures remain unverified until physical hardware testing."

    private val _buttonEvents = MutableSharedFlow<GlassesButtonEvent>(extraBufferCapacity = 8)
    override val buttonEvents: Flow<GlassesButtonEvent> = _buttonEvents.asSharedFlow()

    private var mediaSession: MediaSession? = null

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshConnectedAudioDevices()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshConnectedAudioDevices()
        }
    }

    init {
        runCatching {
            audioManager.registerAudioDeviceCallback(audioDeviceCallback, mainHandler)
        }
        refreshConnectedAudioDevices()
    }

    override fun refreshConnectedAudioDevices() {
        val btOutputs = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { info ->
                info.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    info.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        info.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
            }
        }.getOrDefault(emptyList())

        val connected = btOutputs.isNotEmpty()
        val name = btOutputs.firstOrNull()?.productName?.toString()?.takeIf { it.isNotBlank() }
        _glassesState.value = if (connected) {
            GlassesConnectionState.CONNECTED
        } else {
            GlassesConnectionState.DISCONNECTED
        }
        _glassesDeviceName.value = if (connected) name ?: "Bluetooth Audio" else null
        audioArbitrator.updateBluetoothAudioState(connected, _glassesDeviceName.value)
    }

    override fun preferBluetoothScoMicrophone(enabled: Boolean): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (!enabled) {
                    audioManager.clearCommunicationDevice()
                    false
                } else {
                    val commDevice = audioManager.availableCommunicationDevices.firstOrNull { info ->
                        info.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                            info.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                    }
                    if (commDevice != null) {
                        audioManager.setCommunicationDevice(commDevice)
                    } else {
                        false
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                if (enabled && _glassesState.value == GlassesConnectionState.CONNECTED) {
                    audioManager.startBluetoothSco()
                    audioManager.isBluetoothScoOn = true
                    true
                } else {
                    audioManager.isBluetoothScoOn = false
                    audioManager.stopBluetoothSco()
                    false
                }
            }
        }.getOrDefault(false)
    }

    override fun startAssistiveMediaSession() {
        mainHandler.post {
            if (mediaSession == null) {
                val session = MediaSession(context, "NeuroEdgeAssistiveSession")
                session.setCallback(object : MediaSession.Callback() {
                    override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                        @Suppress("DEPRECATION")
                        val keyEvent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                        } else {
                            mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
                        }
                        if (keyEvent?.action == KeyEvent.ACTION_DOWN) {
                            when (keyEvent.keyCode) {
                                KeyEvent.KEYCODE_HEADSETHOOK,
                                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                                KeyEvent.KEYCODE_MEDIA_PLAY,
                                KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                                    _buttonEvents.tryEmit(GlassesButtonEvent.MediaPlayPauseToggle)
                                    return true
                                }
                                KeyEvent.KEYCODE_MEDIA_STOP -> {
                                    _buttonEvents.tryEmit(GlassesButtonEvent.MediaStop)
                                    return true
                                }
                            }
                        }
                        return super.onMediaButtonEvent(mediaButtonIntent)
                    }
                })
                mediaSession = session
            }
            val state = PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_PLAY or
                        PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_STOP
                )
                .setState(PlaybackState.STATE_PAUSED, 0L, 1.0f)
                .build()
            mediaSession?.setPlaybackState(state)
            mediaSession?.isActive = true
            _isMediaSessionActive.value = true
        }
    }

    override fun stopAssistiveMediaSession() {
        mainHandler.post {
            preferBluetoothScoMicrophone(false)
            mediaSession?.isActive = false
            _isMediaSessionActive.value = false
        }
    }

    override fun release() {
        runCatching {
            audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
        }
        mainHandler.post {
            preferBluetoothScoMicrophone(false)
            mediaSession?.isActive = false
            mediaSession?.release()
            mediaSession = null
            _isMediaSessionActive.value = false
        }
    }
}
