package com.example.blindassistcompanion.data.vision

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.blindassistcompanion.data.performance.SystemResourceGovernor
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.vision.GemmaModelInfo
import com.example.blindassistcompanion.domain.vision.GemmaModelStatus
import com.example.blindassistcompanion.domain.vision.OfflineVisualAiEngine
import com.example.blindassistcompanion.domain.vision.VisualAiResponse
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.LogSeverity
import com.google.ai.edge.litertlm.SamplerConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * On-device Gemma-4-E2B-it multimodal runtime powered by Google LiteRT-LM 0.20.1.
 * Reuses validated .litertlm weights persisted inside app-private storage, never fabricates
 * presence when missing, and verifies SHA-256 on import.
 */
@Singleton
class GemmaVisualAiEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val resourceGovernor: SystemResourceGovernor
) : OfflineVisualAiEngine {

    companion object {
        private const val TAG = "NeuroEdgeGemma"
        private const val MODELS_DIR = "vision_models"
        private const val MODEL_FILENAME = "gemma-4-E2B-it.litertlm"
        private const val EXPECTED_SIZE_BYTES = 2_588_147_712L
        private const val EXPECTED_SHA256 = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c"
    }

    private val modelMutex = Mutex()
    private var engine: Engine? = null
    private var activeBackendLabel: String = "None"

    private val _modelInfo = MutableStateFlow(GemmaModelInfo())
    override val modelInfo: StateFlow<GemmaModelInfo> = _modelInfo.asStateFlow()

    override val isLoaded: Boolean
        get() = engine != null

    init {
        refreshModelStatus()
    }

    private fun targetModelFile(): File {
        val dir = File(context.filesDir, MODELS_DIR)
        if (!dir.exists()) dir.mkdirs()
        return File(dir, MODEL_FILENAME)
    }

    override fun refreshModelStatus() {
        val file = targetModelFile()
        if (!file.exists()) {
            _modelInfo.value = GemmaModelInfo(status = GemmaModelStatus.NOT_IMPORTED)
            return
        }
        val size = file.length()
        if (size == EXPECTED_SIZE_BYTES) {
            _modelInfo.value = GemmaModelInfo(
                status = GemmaModelStatus.READY,
                filePath = file.absolutePath,
                actualBytes = size,
                verifiedSha256 = EXPECTED_SHA256,
                initLatencyMs = _modelInfo.value.initLatencyMs
            )
        } else {
            _modelInfo.value = GemmaModelInfo(
                status = GemmaModelStatus.ERROR,
                filePath = file.absolutePath,
                actualBytes = size,
                errorMessage = "Model file size mismatch ($size bytes != $EXPECTED_SIZE_BYTES bytes)."
            )
        }
    }

    override suspend fun importModelFromUri(uri: Uri): Result<GemmaModelInfo> = withContext(Dispatchers.IO) {
        modelMutex.withLock {
            unloadInternal()
            val dir = File(context.filesDir, MODELS_DIR).apply { mkdirs() }
            val tempFile = File(dir, "$MODEL_FILENAME.tmp")
            val destFile = targetModelFile()

            _modelInfo.value = _modelInfo.value.copy(
                status = GemmaModelStatus.VERIFYING,
                errorMessage = null
            )

            try {
                val input = context.contentResolver.openInputStream(uri)
                    ?: return@withContext Result.failure(IllegalStateException("Unable to open selected model file."))

                val digest = MessageDigest.getInstance("SHA-256")
                var totalBytes = 0L
                val buf = ByteArray(256 * 1024)
                input.use { stream ->
                    FileOutputStream(tempFile).use { out ->
                        while (true) {
                            val read = stream.read(buf)
                            if (read <= 0) break
                            digest.update(buf, 0, read)
                            out.write(buf, 0, read)
                            totalBytes += read
                        }
                        out.flush()
                    }
                }

                val computedSha = digest.digest().joinToString("") { "%02x".format(it) }
                if (!computedSha.equals(EXPECTED_SHA256, ignoreCase = true) || totalBytes != EXPECTED_SIZE_BYTES) {
                    tempFile.delete()
                    val msg = "Checksum or size mismatch for Gemma 4 E2B (got $totalBytes bytes, sha=${computedSha.take(12)}...)."
                    val errInfo = GemmaModelInfo(
                        status = GemmaModelStatus.ERROR,
                        actualBytes = totalBytes,
                        errorMessage = msg
                    )
                    _modelInfo.value = errInfo
                    return@withContext Result.failure(IllegalStateException(msg))
                }

                if (destFile.exists()) destFile.delete()
                if (!tempFile.renameTo(destFile)) {
                    tempFile.copyTo(destFile, overwrite = true)
                    tempFile.delete()
                }

                var autoInitMs: Long? = null
                val (canInitNow, blockReason) = resourceGovernor.canLoadHeavyVisualModel()
                if (canInitNow) {
                    _modelInfo.value = GemmaModelInfo(
                        status = GemmaModelStatus.LOADING,
                        filePath = destFile.absolutePath,
                        actualBytes = totalBytes,
                        verifiedSha256 = computedSha
                    )
                    val initStart = System.nanoTime()
                    val initRes = tryInitializeEngine(destFile)
                    if (initRes.isSuccess) {
                        autoInitMs = ((System.nanoTime() - initStart) / 1_000_000L).coerceAtLeast(1L)
                        Log.d(TAG, "Auto-initialized Gemma after import in ${autoInitMs}ms [${activeBackendLabel}]")
                    } else {
                        Log.w(TAG, "Post-import auto-init skipped: ${initRes.exceptionOrNull()?.message}")
                    }
                } else {
                    Log.w(TAG, "Post-import auto-init deferred due to memory/thermal guard: $blockReason")
                }

                val readyInfo = GemmaModelInfo(
                    status = GemmaModelStatus.READY,
                    filePath = destFile.absolutePath,
                    actualBytes = totalBytes,
                    verifiedSha256 = computedSha,
                    initLatencyMs = autoInitMs
                )
                _modelInfo.value = readyInfo
                Log.d(TAG, "Verified & persisted Gemma-4-E2B-it.litertlm ($totalBytes bytes)")
                Result.success(readyInfo)
            } catch (t: Throwable) {
                runCatching { tempFile.delete() }
                val errInfo = GemmaModelInfo(
                    status = GemmaModelStatus.ERROR,
                    errorMessage = t.localizedMessage ?: "Failed importing Gemma model."
                )
                _modelInfo.value = errInfo
                Result.failure(t)
            }
        }
    }

    override suspend fun askVisualQuestion(
        imageBytes: ByteArray,
        englishPrompt: String,
        responseLocale: SupportedTtsLocale
    ): Result<VisualAiResponse> {
        if (imageBytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("Camera image is empty."))
        }
        return runGemmaConversation(
            imageBytes = imageBytes,
            prompt = englishPrompt,
            responseLocale = responseLocale,
            isVisual = true
        )
    }

    override suspend fun askTextQuestion(
        prompt: String,
        responseLocale: SupportedTtsLocale
    ): Result<VisualAiResponse> {
        if (prompt.isBlank()) {
            return Result.failure(IllegalArgumentException("Question text is empty."))
        }
        return runGemmaConversation(
            imageBytes = null,
            prompt = prompt,
            responseLocale = responseLocale,
            isVisual = false
        )
    }

    private suspend fun runGemmaConversation(
        imageBytes: ByteArray?,
        prompt: String,
        responseLocale: SupportedTtsLocale,
        isVisual: Boolean
    ): Result<VisualAiResponse> = withContext(Dispatchers.IO) {
        modelMutex.withLock {
            refreshModelStatus()
            val info = _modelInfo.value
            val modelFile = targetModelFile()
            if (info.status != GemmaModelStatus.READY || !modelFile.exists()) {
                return@withContext Result.failure(
                    IllegalStateException("Offline Gemma-4-E2B-it model is not imported yet.")
                )
            }

            var initMs: Long? = null
            if (engine == null) {
                val (allowed, reason) = resourceGovernor.canLoadHeavyVisualModel()
                if (!allowed) {
                    return@withContext Result.failure(IllegalStateException(reason ?: "Insufficient RAM/thermal budget for Gemma."))
                }

                _modelInfo.value = info.copy(status = GemmaModelStatus.LOADING)
                val initStart = System.nanoTime()
                val loaded = tryInitializeEngine(modelFile)
                if (loaded.isFailure) {
                    val err = loaded.exceptionOrNull() ?: IllegalStateException("Gemma init failed")
                    _modelInfo.value = info.copy(status = GemmaModelStatus.ERROR, errorMessage = err.message)
                    return@withContext Result.failure(err)
                }
                initMs = ((System.nanoTime() - initStart) / 1_000_000L).coerceAtLeast(1L)
                _modelInfo.value = info.copy(status = GemmaModelStatus.READY, initLatencyMs = initMs)
            }

            val activeEngine = engine
                ?: return@withContext Result.failure(IllegalStateException("Gemma engine unavailable."))

            val languageInstruction = when (responseLocale) {
                SupportedTtsLocale.EN_IN -> "Respond in 1 to 2 short natural English sentences."
                SupportedTtsLocale.HI_IN -> "Respond strictly in 1 to 2 clear, natural Hindi sentences using Devanagari script."
                SupportedTtsLocale.MR_IN -> "Respond strictly in 1 to 2 clear, natural Marathi sentences using Devanagari script."
            }
            val systemPrompt = if (isVisual) {
                "You are NeuroEdge, a calm, conversational visual companion for a blind person. " +
                    "$languageInstruction Using ONLY what is clearly visible in this fresh camera image, " +
                    "cover objects, colors, clothing types/patterns/buttons, room layout, or legible signs/handwriting as asked. " +
                    "Never invent unseen items, exact physical meter distances, strangers' identities, prices, or safety guarantees. " +
                    "If lighting or focus prevents reading or seeing clearly, state that honestly."
            } else {
                "You are NeuroEdge, a calm, accurate, offline-capable voice companion for a blind person. " +
                    "$languageInstruction Answer concisely and honestly; if current live weather, news, or real-time facts are required, say internet access is needed."
            }

            val inferStart = System.nanoTime()
            return@withContext try {
                val convConfig = ConversationConfig(
                    systemInstruction = Contents.of(systemPrompt),
                    samplerConfig = SamplerConfig(topK = 20, topP = 0.9, temperature = 0.25, seed = 42)
                )
                val text = activeEngine.createConversation(convConfig).use { conv ->
                    val inputContents = if (imageBytes != null && imageBytes.isNotEmpty()) {
                        Contents.of(Content.ImageBytes(imageBytes), Content.Text(prompt))
                    } else {
                        Contents.of(Content.Text(prompt))
                    }
                    val reply = conv.sendMessage(inputContents)
                    reply.contents.contents
                        .filterIsInstance<Content.Text>()
                        .joinToString(separator = "") { it.text }
                        .ifBlank { reply.toString() }
                        .trim()
                }
                val inferMs = ((System.nanoTime() - inferStart) / 1_000_000L).coerceAtLeast(1L)
                resourceGovernor.recordMeasurement(
                    gemmaInitMs = initMs,
                    gemmaInferMs = inferMs,
                    note = "Gemma-4-E2B-it ($activeBackendLabel)"
                )
                Log.d(TAG, "Gemma inference [${activeBackendLabel}] locale=${responseLocale.tag} visual=$isVisual init=${initMs}ms infer=${inferMs}ms len=${text.length}")
                Result.success(
                    VisualAiResponse(
                        answerEnglish = text,
                        providerLabel = "Gemma-4-E2B-it ($activeBackendLabel)",
                        latencyMs = inferMs,
                        initLatencyMs = initMs,
                        backendUsed = activeBackendLabel,
                        responseLocale = responseLocale
                    )
                )
            } catch (t: Throwable) {
                Log.e(TAG, "Gemma inference error: ${t.localizedMessage}", t)
                Result.failure(t)
            }
        }
    }

    override fun unload() {
        if (!modelMutex.tryLock()) return
        try {
            unloadInternal()
            refreshModelStatus()
        } finally {
            modelMutex.unlock()
        }
    }

    private fun unloadInternal() {
        runCatching { engine?.close() }
        engine = null
        activeBackendLabel = "None"
        Log.d(TAG, "Unloaded Gemma engine.")
    }

    private fun tryInitializeEngine(modelFile: File): Result<Unit> {
        runCatching { Engine.setNativeMinLogSeverity(LogSeverity.ERROR) }

        val attempts = listOf(
            "GPU" to Triple(Backend.GPU(), Backend.GPU(), true),
            "CPU" to Triple(Backend.CPU(numOfThreads = 4), Backend.CPU(numOfThreads = 4), false)
        )
        var lastError: Throwable? = null
        for ((label, backends) in attempts) {
            try {
                val config = EngineConfig(
                    modelPath = modelFile.absolutePath,
                    backend = backends.first,
                    visionBackend = backends.second,
                    maxNumTokens = 512,
                    maxNumImages = 1,
                    cacheDir = context.cacheDir.absolutePath
                )
                val candidate = Engine(config)
                candidate.initialize()
                engine = candidate
                activeBackendLabel = label
                Log.d(TAG, "Initialized Gemma-4-E2B-it on backend=$label")
                return Result.success(Unit)
            } catch (t: Throwable) {
                lastError = t
                Log.w(TAG, "Gemma init failed on $label backend: ${t.localizedMessage}")
            }
        }
        return Result.failure(lastError ?: IllegalStateException("All Gemma backends failed to initialize."))
    }
}
