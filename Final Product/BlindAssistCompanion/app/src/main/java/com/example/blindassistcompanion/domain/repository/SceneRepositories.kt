package com.example.blindassistcompanion.domain.repository

interface GenerativeAiRepository {
    val isConfigured: Boolean
    suspend fun generateSceneDescription(imageBytes: ByteArray): Result<String>
    suspend fun askAssistant(imageBytes: ByteArray, textPrompt: String): Result<String>
    suspend fun askAssistantWithAudio(imageBytes: ByteArray, audioBytes: ByteArray, textPrompt: String): Result<String>
}
