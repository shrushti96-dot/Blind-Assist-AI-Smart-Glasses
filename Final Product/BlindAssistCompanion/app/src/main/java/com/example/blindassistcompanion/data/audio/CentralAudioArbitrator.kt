
package com.example.blindassistcompanion.data.audio

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.util.Log
import android.os.Vibrator
import android.os.VibratorManager
import android.view.accessibility.AccessibilityManager
import com.example.blindassistcompanion.domain.audio.AudioArbitrator
import com.example.blindassistcompanion.domain.audio.AudioPriority
import com.example.blindassistcompanion.domain.audio.FeedbackCuePlayer
import com.example.blindassistcompanion.domain.audio.HapticCue
import com.example.blindassistcompanion.domain.repository.TtsPreferencesRepository
import com.example.blindassistcompanion.domain.repository.TtsRepository
import com.example.blindassistcompanion.domain.speech.SpeechRecognitionManager
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.UnifiedLanguageManager
import com.example.blindassistcompanion.domain.speech.WarningTemplateKey
import com.example.blindassistcompanion.domain.speech.WarningTemplates
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AndroidFeedbackCuePlayer @Inject constructor(
    @ApplicationContext private val context: Context
) : FeedbackCuePlayer {

    private val cueScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun playCue(cue: HapticCue) {
        if (cue == HapticCue.NONE) return
        runCatching {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator?.hasVibrator() == true) {
                when (cue) {
                    HapticCue.LISTENING_START -> vibrator.vibrate(
                        VibrationEffect.createOneShot(45L, VibrationEffect.DEFAULT_AMPLITUDE)
                    )
                    HapticCue.STOPPED -> vibrator.vibrate(
                        VibrationEffect.createOneShot(30L, 120)
                    )
                    HapticCue.ATTENTION -> vibrator.vibrate(
                        VibrationEffect.createOneShot(80L, VibrationEffect.DEFAULT_AMPLITUDE)
                    )
                    HapticCue.URGENT_WARNING -> vibrator.vibrate(
                        VibrationEffect.createWaveform(longArrayOf(0L, 90L, 60L, 120L), -1)
                    )
                    HapticCue.NONE -> {}
                }
            }

            if (cue == HapticCue.LISTENING_START || cue == HapticCue.STOPPED) {
                val tone = if (cue == HapticCue.LISTENING_START) {
                    ToneGenerator.TONE_PROP_BEEP
                } else {
                    ToneGenerator.TONE_PROP_ACK
                }
                cueScope.launch {
                    var tg: ToneGenerator? = null
                    try {
                        tg = ToneGenerator(AudioManager.STREAM_MUSIC, 55)
                        tg.startTone(tone, 110)
                        delay(150L)
                    } catch (_: Exception) {
                    } finally {
                        runCatching { tg?.release() }
                    }
                }
            }
        }
    }
}

@Singleton
class CentralAudioArbitrator(
    private val ttsRepository: TtsRepository,
    private val speechRecognitionManager: SpeechRecognitionManager?,
    private val cuePlayer: FeedbackCuePlayer,
    private val isTalkBackTouchExplorationActive: () -> Boolean,
    private val initialLocaleProvider: () -> SupportedTtsLocale
) : AudioArbitrator {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        ttsRepository: TtsRepository,
        speechRecognitionManager: SpeechRecognitionManager,
        cuePlayer: FeedbackCuePlayer,
        ttsPreferencesRepository: TtsPreferencesRepository,
        unifiedLanguageManager: UnifiedLanguageManager
    ) : this(
        ttsRepository = ttsRepository,
        speechRecognitionManager = speechRecognitionManager,
        cuePlayer = cuePlayer,
        isTalkBackTouchExplorationActive = {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            am?.isEnabled == true && am.isTouchExplorationEnabled
        },
        initialLocaleProvider = { unifiedLanguageManager.resolveInteractionLocale() }
    )

    private val arbitrationLock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeAnnounceJob: Job? = null

    private val _activePriority = MutableStateFlow<AudioPriority?>(null)
    override val activePriority: StateFlow<AudioPriority?> = _activePriority.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    override val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _lastSpokenMessage = MutableStateFlow<String?>(null)
    override val lastSpokenMessage: StateFlow<String?> = _lastSpokenMessage.asStateFlow()
    private var lastRepeatableLocale: SupportedTtsLocale? = null

    private val _isBluetoothAudioConnected = MutableStateFlow(false)
    override val isBluetoothAudioConnected: StateFlow<Boolean> = _isBluetoothAudioConnected.asStateFlow()

    private val _bluetoothDeviceName = MutableStateFlow<String?>(null)
    override val bluetoothDeviceName: StateFlow<String?> = _bluetoothDeviceName.asStateFlow()

    private val _speakerFallbackEnabled = MutableStateFlow(true)
    override val speakerFallbackEnabled: StateFlow<Boolean> = _speakerFallbackEnabled.asStateFlow()

    override fun setSpeakerFallbackEnabled(enabled: Boolean) {
        _speakerFallbackEnabled.value = enabled
    }

    override fun updateBluetoothAudioState(connected: Boolean, deviceName: String?) {
        val wasConnected = _isBluetoothAudioConnected.value
        _isBluetoothAudioConnected.value = connected
        _bluetoothDeviceName.value = if (connected) deviceName else null

        if (wasConnected && !connected) {
            val locale = initialLocaleProvider()
            val msg = if (_speakerFallbackEnabled.value) {
                WarningTemplates.get(WarningTemplateKey.AUDIO_DISCONNECTED, locale)
            } else {
                when (locale) {
                    SupportedTtsLocale.HI_IN -> "ब्लूटूथ ऑडियो डिस्कनेक्ट हो गया है। प्राइवेसी मोड में स्पीकर बंद है।"
                    SupportedTtsLocale.MR_IN -> "ब्लूटूथ ऑडिओ डिस्कनेक्ट झाला आहे. गोपनीयता मोडमुळे स्पीकर बंद आहे."
                    SupportedTtsLocale.EN_IN -> "Bluetooth audio disconnected. Phone speaker muted by privacy setting."
                }
            }
            if (_speakerFallbackEnabled.value) {
                announce(AudioPriority.DEVICE_FAILURE, msg, locale, HapticCue.ATTENTION)
            } else {
                cuePlayer.playCue(HapticCue.ATTENTION)
            }
        }
    }

    override fun announce(
        priority: AudioPriority,
        text: String,
        locale: SupportedTtsLocale,
        hapticCue: HapticCue
    ): Boolean {
        if (text.isBlank()) return false

        // When Bluetooth audio is disconnected and privacy disables speaker fallback,
        // only urgent EMERGENCY feedback is allowed on speaker; general audio yields to haptic cue.
        if (!_isBluetoothAudioConnected.value && !_speakerFallbackEnabled.value && priority != AudioPriority.EMERGENCY) {
            cuePlayer.playCue(if (hapticCue != HapticCue.NONE) hapticCue else HapticCue.ATTENTION)
            return false
        }

        // Avoid cluttering TalkBack users with non-critical GENERAL_FEEDBACK overlap
        if (priority == AudioPriority.GENERAL_FEEDBACK && isTalkBackTouchExplorationActive() && _isSpeaking.value) {
            return false
        }

        synchronized(arbitrationLock) {
            val current = _activePriority.value
            if (_isSpeaking.value && current != null && priority.rank > current.rank) {
                return false
            }
            if (_isSpeaking.value && current == AudioPriority.GENERAL_FEEDBACK && priority == AudioPriority.GENERAL_FEEDBACK) {
                return false
            }
            if (_isSpeaking.value && current != null && priority.rank < current.rank) {
                activeAnnounceJob?.cancel()
                ttsRepository.stop()
            }
            _activePriority.value = priority
            _isSpeaking.value = true
            if (priority == AudioPriority.ASSISTANT_RESPONSE || priority == AudioPriority.DEVICE_FAILURE) {
                _lastSpokenMessage.value = text
            }
        }

        cuePlayer.playCue(hapticCue)
        if (priority == AudioPriority.EMERGENCY) {
            speechRecognitionManager?.stopActiveRecognition()
        }
        speechRecognitionManager?.notifyTtsSpeaking(true)
        activeAnnounceJob = scope.launch {
            try {
                ttsRepository.speakAndAwait(text, locale.tag)
            } finally {
                synchronized(arbitrationLock) {
                    if (_activePriority.value == priority) {
                        _isSpeaking.value = false
                        _activePriority.value = null
                    }
                }
                speechRecognitionManager?.notifyTtsSpeaking(false)
            }
        }
        return true
    }

    override suspend fun announceAndAwait(
        priority: AudioPriority,
        text: String,
        locale: SupportedTtsLocale,
        hapticCue: HapticCue
    ): Boolean {
        if (text.isBlank()) return false
        if (!_isBluetoothAudioConnected.value && !_speakerFallbackEnabled.value && priority != AudioPriority.EMERGENCY) {
            cuePlayer.playCue(if (hapticCue != HapticCue.NONE) hapticCue else HapticCue.ATTENTION)
            return false
        }

        synchronized(arbitrationLock) {
            val current = _activePriority.value
            if (_isSpeaking.value && current != null && priority.rank > current.rank) {
                return false
            }
            if (_isSpeaking.value && current != null && priority.rank < current.rank) {
                ttsRepository.stop()
            }
            _activePriority.value = priority
            _isSpeaking.value = true
            if (priority == AudioPriority.ASSISTANT_RESPONSE || priority == AudioPriority.DEVICE_FAILURE) {
                _lastSpokenMessage.value = text
            }
        }

        cuePlayer.playCue(hapticCue)
        if (priority == AudioPriority.EMERGENCY) {
            speechRecognitionManager?.stopActiveRecognition()
        }
        speechRecognitionManager?.notifyTtsSpeaking(true)
        runCatching { Log.d("NeuroEdgeBargeTrace", "TTS_STARTED t=${System.nanoTime() / 1_000_000L} pri=${priority.name} len=${text.length}") }
        return try {
            ttsRepository.speakAndAwait(text, locale.tag)
            true
        } finally {
            synchronized(arbitrationLock) {
                _isSpeaking.value = false
                _activePriority.value = null
            }
            speechRecognitionManager?.notifyTtsSpeaking(false)
        }
    }

    override suspend fun announceQueuedChunkAndAwait(
        priority: AudioPriority,
        text: String,
        locale: SupportedTtsLocale,
        flushQueue: Boolean
    ): Boolean {
        if (text.isBlank()) return false
        if (!_isBluetoothAudioConnected.value && !_speakerFallbackEnabled.value && priority != AudioPriority.EMERGENCY) {
            return false
        }
        synchronized(arbitrationLock) {
            val current = _activePriority.value
            if (_isSpeaking.value && current != null && priority.rank > current.rank) {
                return false
            }
            _activePriority.value = priority
            _isSpeaking.value = true
        }
        speechRecognitionManager?.notifyTtsSpeaking(true)
        return try {
            ttsRepository.speakQueuedAndAwait(text, locale.tag, flushQueue = flushQueue)
            true
        } finally {
            synchronized(arbitrationLock) {
                _isSpeaking.value = false
                _activePriority.value = null
            }
            speechRecognitionManager?.notifyTtsSpeaking(false)
        }
    }

    override fun playFeedbackCue(cue: HapticCue) {
        cuePlayer.playCue(cue)
    }

    override fun setRepeatableResponse(text: String?, locale: SupportedTtsLocale) {
        synchronized(arbitrationLock) {
            _lastSpokenMessage.value = text
            lastRepeatableLocale = if (text.isNullOrBlank()) null else locale
        }
    }

    override fun repeatLastResponse(locale: SupportedTtsLocale): Boolean {
        val (message, effectiveLocale) = resolveRepeatPayload(locale)
        return announce(AudioPriority.ASSISTANT_RESPONSE, message, effectiveLocale)
    }

    override suspend fun repeatLastResponseAndAwait(locale: SupportedTtsLocale): Boolean {
        val (message, effectiveLocale) = resolveRepeatPayload(locale)
        return announceAndAwait(AudioPriority.ASSISTANT_RESPONSE, message, effectiveLocale)
    }

    private fun resolveRepeatPayload(fallbackLocale: SupportedTtsLocale): Pair<String, SupportedTtsLocale> {
        val last = _lastSpokenMessage.value
        val savedLocale = lastRepeatableLocale
        return if (!last.isNullOrBlank()) {
            last to (savedLocale ?: fallbackLocale)
        } else {
            val emptyMsg = when (fallbackLocale) {
                SupportedTtsLocale.EN_IN -> "There is no previous response to repeat."
                SupportedTtsLocale.HI_IN -> "दोहराने के लिए कोई पिछला उत्तर नहीं है।"
                SupportedTtsLocale.MR_IN -> "पुन्हा सांगण्यासाठी कोणतेही मागील उत्तर नाही."
            }
            emptyMsg to fallbackLocale
        }
    }

    override fun interruptAndClear() {
        runCatching { Log.d("NeuroEdgeBargeTrace", "TTS_STOP_REQUESTED t=${System.nanoTime() / 1_000_000L}") }
        activeAnnounceJob?.cancel()
        activeAnnounceJob = null
        synchronized(arbitrationLock) {
            _isSpeaking.value = false
            _activePriority.value = null
        }
        ttsRepository.stop()
        speechRecognitionManager?.notifyTtsSpeaking(false)
        runCatching { Log.d("NeuroEdgeBargeTrace", "TTS_STOPPED t=${System.nanoTime() / 1_000_000L}") }
    }
}
