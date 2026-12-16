package com.example.blindassistcompanion.data.speech

import com.example.blindassistcompanion.domain.speech.OfflineSpeechToTextEngine
import com.example.blindassistcompanion.domain.speech.SpeechEngineStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Honest placeholder for future Whisper on-device speech-to-text inference.
 * Never claims operational status while Whisper weights and runtime are absent.
 */
@Singleton
class PlaceholderOfflineWhisperEngine @Inject constructor() : OfflineSpeechToTextEngine {

    override val engineName: String = "Whisper (Offline Integration Pending)"

    private val _status = MutableStateFlow(SpeechEngineStatus.NOT_INTEGRATED)
    override val status: StateFlow<SpeechEngineStatus> = _status.asStateFlow()

    override val statusDescription: String =
        "Not integrated: local PCM capture ready, Whisper model weights and runtime not bundled yet."

    override suspend fun transcribePcm16(samples: ShortArray, sampleRateHz: Int): Result<String> {
        return Result.failure(
            UnsupportedOperationException(
                "Whisper offline STT is not integrated yet (received ${samples.size} samples at ${sampleRateHz} Hz)."
            )
        )
    }
}
