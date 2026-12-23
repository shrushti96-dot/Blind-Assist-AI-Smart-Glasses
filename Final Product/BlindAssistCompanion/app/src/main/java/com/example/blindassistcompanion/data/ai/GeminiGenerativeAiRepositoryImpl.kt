package com.example.blindassistcompanion.data.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.blindassistcompanion.BuildConfig
import com.example.blindassistcompanion.domain.repository.GenerativeAiRepository
import com.google.ai.client.generativeai.GenerativeModel
import com.google.ai.client.generativeai.type.content
import com.google.ai.client.generativeai.type.generationConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlin.math.max

/**
 * Optional Gemini cloud vision assistant.
 * Does not require a cloud API key at application startup; returns a clean failure when unconfigured.
 */
class GeminiGenerativeAiRepositoryImpl(
    private val apiKey: String
) : GenerativeAiRepository {

    @Inject
    constructor() : this(BuildConfig.GEMINI_API_KEY)

    override val isConfigured: Boolean
        get() = apiKey.isNotBlank() && apiKey != "YOUR_GEMINI_API_KEY_HERE"

    private val generativeModel: GenerativeModel? by lazy {
        if (!isConfigured) {
            null
        } else {
            GenerativeModel(
                modelName = "gemini-2.5-flash-lite",
                apiKey = apiKey,
                generationConfig = generationConfig {
                    maxOutputTokens = 200
                    temperature = 0.3f
                }
            )
        }
    }

    override suspend fun generateSceneDescription(imageBytes: ByteArray): Result<String> = withContext(Dispatchers.IO) {
        val model = generativeModel
            ?: return@withContext Result.failure(IllegalStateException("Gemini cloud AI is not configured."))
        try {
            val bitmap = decodeBoundedBitmap(imageBytes)
                ?: return@withContext Result.failure(IllegalArgumentException("Unable to decode camera image."))

            val prompt = """
                You are an assistive AI for a visually impaired person.
                Describe only the most important information directly in front of the user.

                Rules:
                * Maximum 2 short sentences.
                * Prioritize obstacles, people, vehicles, doors, stairs, crossings, and entrances.
                * Mention left, center, or right when relevant.
                * Mention distance only if obvious.
                * Ignore decorative details.
                * Ignore colors unless important.
                * Do not use conversational phrases.
                * Do not say "I can see".
                * Do not explain what the image contains in detail.
            """.trimIndent()

            val inputContent = content {
                image(bitmap)
                text(prompt)
            }

            val response = model.generateContent(inputContent)
            val description = response.text ?: "Could not analyze the scene."
            Result.success(description.trim())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun askAssistant(imageBytes: ByteArray, textPrompt: String): Result<String> = withContext(Dispatchers.IO) {
        val model = generativeModel
            ?: return@withContext Result.failure(IllegalStateException("Gemini cloud AI is not configured."))
        try {
            val bitmap = if (imageBytes.isNotEmpty()) {
                decodeBoundedBitmap(imageBytes)
            } else {
                null
            }

            val prompt = """
                You are an assistive AI for a visually impaired person.
                ${if (bitmap != null) "The current scene in front of the user is provided in the image attachment." else "No camera image is available."}

                $textPrompt
            """.trimIndent()

            val inputContent = content {
                bitmap?.let { image(it) }
                text(prompt)
            }

            val response = model.generateContent(inputContent)
            val description = response.text ?: "I'm sorry, I couldn't process your request."
            Result.success(description.trim())
        } catch (e: Exception) {
            val errorMsg = e.localizedMessage ?: ""
            if (errorMsg.contains("503") || errorMsg.contains("UNAVAILABLE") || errorMsg.contains("MissingFieldException")) {
                Result.failure(Exception("The AI server is currently overloaded due to high demand. Please try again in a few moments."))
            } else if (errorMsg.contains("429") || errorMsg.contains("Quota")) {
                Result.failure(Exception("You have reached the API speed limit. Please wait 10 seconds before asking another question."))
            } else {
                Result.failure(e)
            }
        }
    }

    override suspend fun askAssistantWithAudio(
        imageBytes: ByteArray,
        audioBytes: ByteArray,
        textPrompt: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val model = generativeModel
            ?: return@withContext Result.failure(IllegalStateException("Gemini cloud AI is not configured."))
        try {
            val bitmap = if (imageBytes.isNotEmpty()) {
                try {
                    BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }

            val prompt = """
                You are an assistive AI for a visually impaired person.
                The user's spoken question is provided in the audio attachment.

                CRITICAL INSTRUCTION:
                Check if an image was provided with this prompt.
                If NO image is attached, you MUST NOT guess or make up a scene. You must ONLY reply (in the user's language) with: "The camera is disconnected, so I cannot see anything right now." and answer any general questions they might have asked.
                If an image IS attached, describe the image to answer their question.

                $textPrompt
            """.trimIndent()

            val inputContent = content {
                bitmap?.let { image(it) }
                blob("audio/mp4", audioBytes)
                text(prompt)
            }

            val response = model.generateContent(inputContent)
            val description = response.text ?: "I'm sorry, I couldn't process your request."
            Result.success(description.trim())
        } catch (e: Exception) {
            val errorMsg = e.localizedMessage ?: ""
            if (errorMsg.contains("503") || errorMsg.contains("UNAVAILABLE") || errorMsg.contains("MissingFieldException")) {
                Result.failure(Exception("The AI server is currently overloaded due to high demand. Please try again in a few moments."))
            } else if (errorMsg.contains("429") || errorMsg.contains("Quota")) {
                Result.failure(Exception("You have reached the API speed limit. Please wait 10 seconds before asking another question."))
            } else {
                Result.failure(e)
            }
        }
    }

    private fun decodeBoundedBitmap(imageBytes: ByteArray): Bitmap? {
        val raw = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size) ?: return null
        val maxSide = max(raw.width, raw.height)
        if (maxSide <= 1024) return raw
        val scale = 1024f / maxSide.toFloat()
        val dstW = (raw.width * scale).toInt().coerceAtLeast(1)
        val dstH = (raw.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(raw, dstW, dstH, true)
        if (scaled !== raw) raw.recycle()
        return scaled
    }
}
