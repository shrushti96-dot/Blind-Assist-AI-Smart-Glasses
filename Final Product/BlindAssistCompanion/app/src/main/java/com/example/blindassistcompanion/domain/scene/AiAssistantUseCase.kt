package com.example.blindassistcompanion.domain.scene

import android.content.Context
import com.example.blindassistcompanion.BuildConfig
import com.example.blindassistcompanion.data.sarvam.SarvamApiService
import com.example.blindassistcompanion.data.tts.AndroidTtsRepositoryImpl
import com.example.blindassistcompanion.domain.repository.AudioRecorder
import com.example.blindassistcompanion.domain.repository.CameraRepository
import com.example.blindassistcompanion.domain.repository.GenerativeAiRepository
import com.example.blindassistcompanion.domain.repository.TtsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import javax.inject.Inject

class AiAssistantUseCase @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cameraRepository: CameraRepository,
    private val generativeAiRepository: GenerativeAiRepository,
    private val ttsRepository: TtsRepository,
    private val localTts: AndroidTtsRepositoryImpl,
    private val audioRecorder: AudioRecorder,
    private val sarvamApi: SarvamApiService
) {
    operator fun invoke(): Flow<SceneDescriptionState> = flow {
        emit(SceneDescriptionState.Listening)

        val audioFile = File(context.cacheDir, "user_prompt.m4a")
        audioRecorder.startRecording(audioFile)
        // Allow Bluetooth SCO Voice Call channel to stabilize before cueing user
        delay(1500)
        localTts.speak("Listening")
        delay(3500)
        audioRecorder.stopRecording()

        emit(SceneDescriptionState.FetchingImage)
        val frameResult = cameraRepository.captureLatestFrame()
        val imageBytes = if (frameResult.isFailure) {
            ttsRepository.speak("Camera disconnected, answering from audio only.")
            ByteArray(0)
        } else {
            frameResult.getOrThrow().imageBytes
        }

        emit(SceneDescriptionState.AnalyzingScene)

        if (BuildConfig.SARVAM_API_KEY.isBlank()) {
            val msg = "Offline speech recognition is not configured yet."
            ttsRepository.speak(msg)
            emit(SceneDescriptionState.Error(msg))
            return@flow
        }

        val requestFile = audioFile.asRequestBody("audio/mp4".toMediaType())
        val body = MultipartBody.Part.createFormData("file", audioFile.name, requestFile)
        val model = "saaras:v3".toRequestBody("text/plain".toMediaType())
        val languageCodeBody = "unknown".toRequestBody("text/plain".toMediaType())

        val sttResponse = try {
            sarvamApi.transcribeSpeech(body, model, languageCode = languageCodeBody)
        } catch (e: Exception) {
            ttsRepository.speak("Speech transcription failed.")
            emit(SceneDescriptionState.Error("Speech transcription failed: ${e.localizedMessage}"))
            return@flow
        }

        if (!generativeAiRepository.isConfigured) {
            val msg = "AI assistant model is not configured."
            ttsRepository.speak(msg)
            emit(SceneDescriptionState.Error(msg))
            return@flow
        }

        val transcriptText = sttResponse.transcript
        val detectedLanguageCode = sttResponse.languageCode ?: "en-IN"
        val languageName = when (detectedLanguageCode) {
            "hi-IN", "hi" -> "Hindi"
            "mr-IN", "mr" -> "Marathi"
            else -> "English"
        }

        val promptForGemini = """
            You are an assistive AI for a visually impaired person. Describe the attached image to answer the user's question.

            The user asked: "$transcriptText"
            The user's language is: $languageName

            CRITICAL RULES:
            1. You MUST formulate your entire response in $languageName. Do not use any other language.
            2. Keep it EXTREMELY short (maximum 2 sentences).
            3. Prioritize obstacles, people, vehicles, doors, stairs, crossings, and entrances.
            4. Do not use conversational phrases or filler words.
            5. Do not use bullet points or lists.
            6. Do not explain what the image contains in detail, just answer the question directly.
        """.trimIndent()

        val descriptionResult = generativeAiRepository.askAssistant(imageBytes, promptForGemini)
        if (descriptionResult.isFailure) {
            val errorMsg = descriptionResult.exceptionOrNull()?.localizedMessage ?: ""
            val friendlyMessage = if (errorMsg.contains("quota", ignoreCase = true) || errorMsg.contains("429")) {
                "The daily limit for the AI Assistant has been reached. Please try again later."
            } else {
                "AI Assistant encountered an error."
            }
            ttsRepository.speak(friendlyMessage)
            emit(SceneDescriptionState.Error(friendlyMessage))
            return@flow
        }

        val description = descriptionResult.getOrThrow()
        emit(SceneDescriptionState.Speaking)
        ttsRepository.speak(description)
        emit(SceneDescriptionState.Success(description))
    }
}
