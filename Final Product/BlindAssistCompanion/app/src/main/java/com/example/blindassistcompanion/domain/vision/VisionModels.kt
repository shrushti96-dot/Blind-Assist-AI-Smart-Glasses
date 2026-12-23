package com.example.blindassistcompanion.domain.vision

import android.net.Uri
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import kotlinx.coroutines.flow.StateFlow

enum class HorizontalZone(val englishLabel: String) {
    LEFT("on the left"),
    CENTER("near the center"),
    RIGHT("on the right")
}

data class BoundingBoxNormalized(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val centerX: Float get() = ((left + right) * 0.5f).coerceIn(0f, 1f)
}

data class DetectedObject(
    val label: String,
    val confidence: Float,
    val box: BoundingBoxNormalized,
    val zone: HorizontalZone
)

data class ObjectDetectionResult(
    val objects: List<DetectedObject>,
    val latencyMs: Long,
    val modelName: String,
    val inputWidth: Int,
    val inputHeight: Int,
    val quantizationSummary: String
)

interface LocalObjectDetector {
    val isLoaded: Boolean
    val loadedModelName: String?
    fun ensureInitialized(): Result<Unit>
    fun detectObjects(imageBytes: ByteArray): Result<ObjectDetectionResult>
    fun unload()
}

data class OcrParagraph(
    val text: String,
    val isHeading: Boolean = false
)

data class OcrTextResult(
    val fullText: String,
    val blockCount: Int,
    val containsDevanagari: Boolean,
    val containsLatin: Boolean,
    val isBlurryOrDark: Boolean,
    val sharpnessScore: Float,
    val meanLuminance: Float,
    val latencyMs: Long,
    val paragraphs: List<OcrParagraph> = emptyList(),
    val isOverexposed: Boolean = false
)

interface OfflineOcrEngine {
    suspend fun recognizeText(imageBytes: ByteArray): Result<OcrTextResult>
    fun close()
}

data class DominantColorResult(
    val englishName: String,
    val hindiName: String,
    val marathiName: String,
    val hexCode: String,
    val latencyMs: Long
)

interface LocalColorAnalyzer {
    fun analyzeCenterColor(imageBytes: ByteArray): Result<DominantColorResult>
}

enum class GemmaModelStatus(val label: String) {
    NOT_IMPORTED("Not imported"),
    VERIFYING("Verifying"),
    DOWNLOADING("Downloading"),
    READY("Ready"),
    LOADING("Loading"),
    ERROR("Error")
}

data class GemmaModelInfo(
    val status: GemmaModelStatus = GemmaModelStatus.NOT_IMPORTED,
    val modelId: String = "litert-community/gemma-4-E2B-it-litert-lm",
    val fileName: String = "gemma-4-E2B-it.litertlm",
    val filePath: String? = null,
    val actualBytes: Long = 0L,
    val expectedBytes: Long = 2_588_147_712L,
    val expectedSha256: String = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c",
    val verifiedSha256: String? = null,
    val initLatencyMs: Long? = null,
    val errorMessage: String? = null
)

data class VisualAiResponse(
    val answerEnglish: String,
    val providerLabel: String,
    val latencyMs: Long,
    val initLatencyMs: Long?,
    val backendUsed: String,
    val responseLocale: SupportedTtsLocale = SupportedTtsLocale.EN_IN,
    val firstTokenLatencyMs: Long? = null,
    val firstSentenceLatencyMs: Long? = null
)

interface OfflineVisualAiEngine {
    val modelInfo: StateFlow<GemmaModelInfo>
    val isLoaded: Boolean
    fun refreshModelStatus()
    suspend fun preInitializeInBackground(): Result<Unit> = Result.success(Unit)
    suspend fun importModelFromUri(uri: Uri): Result<GemmaModelInfo>
    suspend fun askVisualQuestion(
        imageBytes: ByteArray,
        englishPrompt: String,
        responseLocale: SupportedTtsLocale = SupportedTtsLocale.EN_IN
    ): Result<VisualAiResponse>
    suspend fun askVisualQuestionStreaming(
        imageBytes: ByteArray,
        englishPrompt: String,
        responseLocale: SupportedTtsLocale = SupportedTtsLocale.EN_IN,
        maxOutputTokens: Int = 220,
        onSentenceChunk: suspend (String) -> Unit
    ): Result<VisualAiResponse> {
        val res = askVisualQuestion(imageBytes, englishPrompt, responseLocale)
        res.getOrNull()?.let { onSentenceChunk(it.answerEnglish) }
        return res
    }
    suspend fun askTextQuestion(
        prompt: String,
        responseLocale: SupportedTtsLocale = SupportedTtsLocale.EN_IN
    ): Result<VisualAiResponse> = Result.failure(UnsupportedOperationException("Text-only inference unavailable."))
    fun cancelActiveGeneration() {}
    fun unload()
}
