package com.example.blindassistcompanion.data.speech

import com.example.blindassistcompanion.domain.speech.ActiveMicOwner
import com.example.blindassistcompanion.domain.speech.SpeechEngineRouter
import com.example.blindassistcompanion.domain.speech.SpeechEngineSelection
import com.example.blindassistcompanion.domain.speech.SpeechEngineStatus
import com.example.blindassistcompanion.domain.speech.SpeechEngineType
import com.example.blindassistcompanion.domain.speech.SpeechRecognitionManager
import com.example.blindassistcompanion.domain.speech.SpeechRouteDecision
import com.example.blindassistcompanion.domain.speech.WhisperModelLifecycleState
import com.example.blindassistcompanion.domain.speech.WhisperSpeechLanguage
import com.example.blindassistcompanion.domain.speech.WhisperSpeechRecognitionEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultSpeechRecognitionManager @Inject constructor(
    private val whisperEngine: WhisperSpeechRecognitionEngine
) : SpeechRecognitionManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val micLock = Any()

    private val _engineSelection = MutableStateFlow(SpeechEngineSelection.AUTO_ROUTED)
    override val engineSelection: StateFlow<SpeechEngineSelection> = _engineSelection.asStateFlow()

    private val _activeMicOwner = MutableStateFlow(ActiveMicOwner.NONE)
    override val activeMicOwner: StateFlow<ActiveMicOwner> = _activeMicOwner.asStateFlow()

    private val _lastRouteDecision = MutableStateFlow(
        SpeechRouteDecision(
            localeTag = "en-IN",
            whisperLanguage = WhisperSpeechLanguage.EN,
            engineType = SpeechEngineType.WHISPER_OFFLINE,
            allowed = false,
            reason = "Not evaluated yet."
        )
    )
    override val lastRouteDecision: StateFlow<SpeechRouteDecision> = _lastRouteDecision.asStateFlow()

    override val isWhisperOperational: StateFlow<Boolean> = whisperEngine.status
        .map { it == SpeechEngineStatus.READY }
        .stateIn(scope, SharingStarted.Eagerly, false)

    override fun setEngineSelection(selection: SpeechEngineSelection) {
        _engineSelection.value = selection
    }

    override fun evaluateRoute(
        localeTag: String,
        isNativeVerifiedOffline: Boolean
    ): SpeechRouteDecision {
        val lifecycle = whisperEngine.lifecycleState.value
        val whisperReady = lifecycle == WhisperModelLifecycleState.READY ||
            lifecycle == WhisperModelLifecycleState.TRANSCRIBING
        val decision = SpeechEngineRouter.resolveRoute(
            selection = _engineSelection.value,
            localeTag = localeTag,
            isNativeOnDeviceVerifiedForLocale = isNativeVerifiedOffline,
            isWhisperModelReady = whisperReady
        )
        _lastRouteDecision.value = decision
        return decision
    }

    override fun acquireMicForNativeStt(): Result<Unit> = synchronized(micLock) {
        acquireInternal(ActiveMicOwner.ANDROID_NATIVE_STT)
    }

    override fun releaseNativeStt() = synchronized(micLock) {
        if (_activeMicOwner.value == ActiveMicOwner.ANDROID_NATIVE_STT) {
            _activeMicOwner.value = ActiveMicOwner.NONE
        }
    }

    override fun acquireMicForPcmRecorder(): Result<Unit> = synchronized(micLock) {
        acquireInternal(ActiveMicOwner.LOCAL_PCM_RECORDER)
    }

    override fun releasePcmRecorder() = synchronized(micLock) {
        if (_activeMicOwner.value == ActiveMicOwner.LOCAL_PCM_RECORDER) {
            _activeMicOwner.value = ActiveMicOwner.NONE
        }
    }

    override fun notifyTtsSpeaking(speaking: Boolean) = synchronized(micLock) {
        if (speaking) {
            _activeMicOwner.value = ActiveMicOwner.TTS_SPEAKING
        } else if (_activeMicOwner.value == ActiveMicOwner.TTS_SPEAKING) {
            _activeMicOwner.value = ActiveMicOwner.NONE
        }
    }

    override fun canStartTts(): Boolean = synchronized(micLock) {
        val owner = _activeMicOwner.value
        owner == ActiveMicOwner.NONE || owner == ActiveMicOwner.TTS_SPEAKING
    }

    private fun acquireInternal(target: ActiveMicOwner): Result<Unit> {
        val current = _activeMicOwner.value
        if (current == target) return Result.success(Unit)
        if (current != ActiveMicOwner.NONE) {
            return Result.failure(
                IllegalStateException(
                    "Microphone/audio busy (${current.label}); stop it before starting ${target.label}."
                )
            )
        }
        _activeMicOwner.value = target
        return Result.success(Unit)
    }
}
