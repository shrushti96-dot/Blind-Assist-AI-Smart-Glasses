package com.example.blindassistcompanion.domain.scene

import com.example.blindassistcompanion.domain.cloud.CloudGateDecision
import com.example.blindassistcompanion.domain.cloud.CloudGovernancePolicy
import com.example.blindassistcompanion.domain.cloud.CloudUsageRepository
import com.example.blindassistcompanion.domain.repository.CameraRepository
import com.example.blindassistcompanion.domain.repository.GenerativeAiRepository
import com.example.blindassistcompanion.domain.repository.TtsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

sealed class SceneDescriptionState {
    object Idle : SceneDescriptionState()
    object ConnectingToCamera : SceneDescriptionState()
    object FetchingImage : SceneDescriptionState()
    object AnalyzingScene : SceneDescriptionState()
    object Speaking : SceneDescriptionState()
    object Listening : SceneDescriptionState()
    data class Success(val description: String) : SceneDescriptionState()
    data class Error(val message: String) : SceneDescriptionState()
}

class DescribeSurroundingsUseCase private constructor(
    private val cameraRepository: CameraRepository,
    private val generativeAiRepository: GenerativeAiRepository,
    private val ttsRepository: TtsRepository,
    private val cloudUsageRepository: CloudUsageRepository?,
    @Suppress("UNUSED_PARAMETER") marker: Int
) {
    @Inject
    constructor(
        cameraRepository: CameraRepository,
        generativeAiRepository: GenerativeAiRepository,
        ttsRepository: TtsRepository,
        cloudUsageRepository: CloudUsageRepository
    ) : this(
        cameraRepository = cameraRepository,
        generativeAiRepository = generativeAiRepository,
        ttsRepository = ttsRepository,
        cloudUsageRepository = cloudUsageRepository,
        marker = 0
    )

    constructor(
        cameraRepository: CameraRepository,
        generativeAiRepository: GenerativeAiRepository,
        ttsRepository: TtsRepository
    ) : this(cameraRepository, generativeAiRepository, ttsRepository, null, 1)
    operator fun invoke(customPrompt: String? = null): Flow<SceneDescriptionState> = flow {
        try {
            emit(SceneDescriptionState.FetchingImage)
            val frameResult = cameraRepository.captureLatestFrame()
            if (frameResult.isFailure) {
                val msg = frameResult.exceptionOrNull()?.message ?: "Camera is disconnected."
                ttsRepository.speak("Camera is disconnected. Unable to describe surroundings.")
                emit(SceneDescriptionState.Error(msg))
                return@flow
            }

            val frame = frameResult.getOrThrow()
            emit(SceneDescriptionState.AnalyzingScene)

            if (!generativeAiRepository.isConfigured) {
                val msg = "Scene description AI is not configured."
                ttsRepository.speak(msg)
                emit(SceneDescriptionState.Error(msg))
                return@flow
            }

            val fingerprint = CloudGovernancePolicy.fingerprintBytes(frame.imageBytes, customPrompt.orEmpty())
            val gate = cloudUsageRepository?.tryBeginGeminiVision(fingerprint) ?: CloudGateDecision.Allowed
            if (gate is CloudGateDecision.Denied) {
                ttsRepository.speak(gate.reason)
                emit(SceneDescriptionState.Error(gate.reason))
                return@flow
            }

            val descriptionResult = if (customPrompt != null) {
                generativeAiRepository.askAssistant(frame.imageBytes, customPrompt)
            } else {
                generativeAiRepository.generateSceneDescription(frame.imageBytes)
            }

            if (descriptionResult.isFailure) {
                val err = descriptionResult.exceptionOrNull()
                cloudUsageRepository?.recordGeminiFailure(null, err?.message)
                val errorMsg = err?.localizedMessage ?: ""
                val friendlyMessage = if (errorMsg.contains("quota", ignoreCase = true) || errorMsg.contains("429")) {
                    "The daily limit for AI descriptions has been reached. Please try again later."
                } else {
                    "Failed to describe surroundings."
                }
                ttsRepository.speak(friendlyMessage)
                emit(SceneDescriptionState.Error(friendlyMessage))
                return@flow
            }
            cloudUsageRepository?.recordGeminiSuccess()

            val description = descriptionResult.getOrThrow()
            emit(SceneDescriptionState.Speaking)
            ttsRepository.speak(description)
            emit(SceneDescriptionState.Success(description))
        } catch (e: Exception) {
            val friendlyMessage = e.localizedMessage ?: "Failed to describe surroundings."
            ttsRepository.speak(friendlyMessage)
            emit(SceneDescriptionState.Error(friendlyMessage))
        }
    }
}
