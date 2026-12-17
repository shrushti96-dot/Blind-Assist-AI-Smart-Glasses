package com.example.blindassistcompanion.domain.speech

enum class WhisperSpeechLanguage(
    val whisperCode: String,
    val localeTag: String,
    val displayName: String,
    val expectsDevanagari: Boolean
) {
    AUTO("auto", "auto", "Automatic", expectsDevanagari = false),
    EN("en", "en-IN", "English", expectsDevanagari = false),
    HI("hi", "hi-IN", "Hindi (हिन्दी)", expectsDevanagari = true),
    MR("mr", "mr-IN", "Marathi (मराठी)", expectsDevanagari = true);

    companion object {
        fun fromLocaleTag(localeTag: String): WhisperSpeechLanguage {
            val normalized = localeTag.trim().lowercase()
            return when {
                normalized == "auto" || normalized == "unknown" || normalized.isBlank() -> AUTO
                normalized.startsWith("hi") -> HI
                normalized.startsWith("mr") -> MR
                else -> EN
            }
        }
    }
}

enum class WhisperModelVariant(
    val id: String,
    val displayName: String,
    val fileName: String,
    val downloadUrl: String,
    val expectedBytes: Long,
    val sha256: String,
    val quantizationLabel: String,
    val isRecommendedDefault: Boolean = false
) {
    TINY_Q5_1(
        id = "tiny-q5_1",
        displayName = "Whisper Tiny Multilingual (Q5_1)",
        fileName = "ggml-tiny-q5_1.bin",
        downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny-q5_1.bin?download=true",
        expectedBytes = 32_152_673L,
        sha256 = "818710568da3ca15689e31a743197b520007872ff9576237bda97bd1b469c3d7",
        quantizationLabel = "q5_1 (~30.7 MiB)",
        isRecommendedDefault = true
    ),
    TINY_Q8_0(
        id = "tiny-q8_0",
        displayName = "Whisper Tiny Multilingual (Q8_0)",
        fileName = "ggml-tiny-q8_0.bin",
        downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny-q8_0.bin?download=true",
        expectedBytes = 43_537_433L,
        sha256 = "c2085835d3f50733e2ff6e4b41ae8a2b8d8110461e18821b09a15c40c42d1cca",
        quantizationLabel = "q8_0 (~41.5 MiB)"
    ),
    TINY_FP16(
        id = "tiny-fp16",
        displayName = "Whisper Tiny Multilingual (Standard FP16)",
        fileName = "ggml-tiny.bin",
        downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny.bin?download=true",
        expectedBytes = 77_691_713L,
        sha256 = "be07e048e1e599ad46341c8d2a135645097a538221678b7acdd1b1919c6e1b21",
        quantizationLabel = "f16 (~74.1 MiB)"
    ),
    BASE_Q5_1(
        id = "base-q5_1",
        displayName = "Whisper Base Multilingual (Q5_1 Benchmark)",
        fileName = "ggml-base-q5_1.bin",
        downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base-q5_1.bin?download=true",
        expectedBytes = 59_707_625L,
        sha256 = "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898",
        quantizationLabel = "q5_1 (~56.9 MiB)"
    );

    val sizeMb: Double
        get() = expectedBytes / (1024.0 * 1024.0)
}

enum class WhisperModelLifecycleState(val label: String) {
    NOT_DOWNLOADED("Not downloaded"),
    DOWNLOADING("Downloading"),
    DOWNLOAD_FAILED("Download failed"),
    MODEL_VERIFIED("Model verified"),
    LOADING("Loading"),
    READY("Ready"),
    TRANSCRIBING("Transcribing"),
    ERROR("Error")
}

data class WhisperModelState(
    val selectedVariant: WhisperModelVariant = WhisperModelVariant.TINY_Q5_1,
    val lifecycleState: WhisperModelLifecycleState = WhisperModelLifecycleState.NOT_DOWNLOADED,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = selectedVariant.expectedBytes,
    val localFilePath: String? = null,
    val verifiedSha256: String? = null,
    val initLatencyMs: Long? = null,
    val errorMessage: String? = null,
    val installedVariants: Set<WhisperModelVariant> = emptySet()
)

data class WhisperTranscriptionResult(
    val transcript: String,
    val languageCode: String,
    val modelVariant: WhisperModelVariant,
    val audioDurationMs: Long,
    val inferenceLatencyMs: Long,
    val realTimeFactor: Double,
    val isColdRun: Boolean,
    val processPssKb: Long? = null,
    val processRssKb: Long? = null,
    val detectedLanguageCode: String? = null,
    val detectionConfidence: Float? = null
)
