package com.example.blindassistcompanion.data.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.example.blindassistcompanion.data.performance.SystemResourceGovernor
import com.example.blindassistcompanion.domain.performance.PipelineProfiler
import com.example.blindassistcompanion.domain.performance.PipelineStage
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.vision.GemmaModelInfo
import com.example.blindassistcompanion.domain.vision.GemmaModelStatus
import com.example.blindassistcompanion.domain.vision.OfflineVisualAiEngine
import com.example.blindassistcompanion.domain.vision.VisualAiResponse
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.LogSeverity
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max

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
    @Volatile
    private var activeConversation: Conversation? = null
    @Volatile
    private var hasMeasuredColdInfer: Boolean = false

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

    override suspend fun preInitializeInBackground(): Result<Unit> = withContext(Dispatchers.IO) {
        modelMutex.withLock {
            refreshModelStatus()
            val info = _modelInfo.value
            val modelFile = targetModelFile()
            if (engine != null) return@withLock Result.success(Unit)
            if (info.status != GemmaModelStatus.READY || !modelFile.exists()) {
                return@withLock Result.failure(IllegalStateException("Gemma model not imported."))
            }
            val (allowed, reason) = resourceGovernor.canLoadHeavyVisualModel()
            if (!allowed) {
                return@withLock Result.failure(IllegalStateException(reason ?: "Memory/thermal guard deferred pre-init."))
            }
            _modelInfo.value = info.copy(status = GemmaModelStatus.LOADING)
            val initStartNs = PipelineProfiler.nowNs()
            val loaded = tryInitializeEngine(modelFile)
            if (loaded.isFailure) {
                val err = loaded.exceptionOrNull() ?: IllegalStateException("Gemma pre-init failed")
                _modelInfo.value = info.copy(status = GemmaModelStatus.READY, errorMessage = err.message)
                return@withLock Result.failure(err)
            }
            val initMs = PipelineProfiler.elapsedMsSince(initStartNs)
            PipelineProfiler.record(PipelineStage.MODEL_INIT, initMs, isCold = true)
            resourceGovernor.recordMeasurement(gemmaInitMs = initMs, note = "Gemma Pre-Init ($activeBackendLabel)")
            _modelInfo.value = info.copy(status = GemmaModelStatus.READY, initLatencyMs = initMs)
            Log.d(TAG, "Background pre-initialized Gemma-4-E2B-it in ${initMs}ms [$activeBackendLabel]")
            Result.success(Unit)
        }
    }

    override fun cancelActiveGeneration() {
        runCatching { activeConversation?.cancelProcess() }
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
            isVisual = true,
            maxOutputTokens = 220,
            onSentenceChunk = null
        )
    }

    override suspend fun askVisualQuestionStreaming(
        imageBytes: ByteArray,
        englishPrompt: String,
        responseLocale: SupportedTtsLocale,
        maxOutputTokens: Int,
        onSentenceChunk: suspend (String) -> Unit
    ): Result<VisualAiResponse> {
        if (imageBytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("Camera image is empty."))
        }
        return runGemmaConversation(
            imageBytes = imageBytes,
            prompt = englishPrompt,
            responseLocale = responseLocale,
            isVisual = true,
            maxOutputTokens = maxOutputTokens,
            onSentenceChunk = onSentenceChunk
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
            isVisual = false,
            maxOutputTokens = 160,
            onSentenceChunk = null
        )
    }

    private suspend fun runGemmaConversation(
        imageBytes: ByteArray?,
        prompt: String,
        responseLocale: SupportedTtsLocale,
        isVisual: Boolean,
        maxOutputTokens: Int = 220,
        onSentenceChunk: (suspend (String) -> Unit)? = null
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
                PipelineProfiler.record(PipelineStage.MODEL_INIT, initMs, isCold = true)
                _modelInfo.value = info.copy(status = GemmaModelStatus.READY, initLatencyMs = initMs)
            }

            val activeEngine = engine
                ?: return@withContext Result.failure(IllegalStateException("Gemma engine unavailable."))

            val optimizedImage = if (imageBytes != null && imageBytes.isNotEmpty()) {
                resizeJpegForVision(imageBytes)
            } else {
                null
            }

            val languageInstruction = when (responseLocale) {
                SupportedTtsLocale.EN_IN -> "Respond naturally in crisp English."
                SupportedTtsLocale.HI_IN ->
                    "आपका उत्तर केवल सरल हिंदी और देवनागरी लिपि (उदाहरण: 'आपके सामने एक मेज और बाईं ओर दरवाजा है।') में ही होना चाहिए। अंग्रेजी में बिल्कुल न लिखें।"
                SupportedTtsLocale.MR_IN ->
                    "तुमचे उत्तर फक्त सोप्या मराठी भाषेत आणि देवनागरी लिपीत (उदाहरण: 'तुमच्या समोर एक टेबल आणि डाव्या बाजूला दरवाजा आहे.') द्या. इंग्रजीत अजिबात लिहू नका."
            }
            val systemPrompt = if (isVisual) {
                "You are NeuroEdge, a clear visual assistant for a blind user. $languageInstruction " +
                    "Use ONLY details clearly visible in this fresh image. Describe environment, objects ahead/left/right, " +
                    "people or activities, furniture, garment type/colour/pattern, or readable text when relevant. " +
                    "Never invent unseen objects, meter distances, identities, or claim route safety; state uncertainty honestly."
            } else {
                "You are NeuroEdge, a calm offline voice companion for a blind user. $languageInstruction " +
                    "Keep answers concise (1 to 2 sentences); state honestly when live internet is needed."
            }

            val inferStartNs = PipelineProfiler.nowNs()
            val isColdInfer = !hasMeasuredColdInfer
            var firstTokenMs: Long? = null
            var firstSentenceMs: Long? = null
            return@withContext try {
                val convConfig = ConversationConfig(
                    systemInstruction = Contents.of(systemPrompt),
                    samplerConfig = SamplerConfig(topK = 20, topP = 0.9, temperature = 0.25, seed = 42)
                )
                val fullText = activeEngine.createConversation(convConfig).use { conv ->
                    activeConversation = conv
                    val inputContents = if (optimizedImage != null && optimizedImage.isNotEmpty()) {
                        Contents.of(Content.ImageBytes(optimizedImage), Content.Text(prompt))
                    } else {
                        Contents.of(Content.Text(prompt))
                    }
                    val totalBuilder = StringBuilder()
                    val sentenceBuf = StringBuilder()
                    val thinkingOff = ThinkingConfig(false)

                    conv.sendMessageAsync(
                        inputContents,
                        emptyMap(),
                        null,
                        null,
                        null,
                        Integer.valueOf(maxOutputTokens),
                        thinkingOff
                    ).collect { chunkMsg ->
                        val rawPiece = chunkMsg.contents.contents
                            .filterIsInstance<Content.Text>()
                            .joinToString(separator = "") { it.text }
                        if (rawPiece.isEmpty()) return@collect

                        if (firstTokenMs == null) {
                            firstTokenMs = PipelineProfiler.elapsedMsSince(inferStartNs)
                            PipelineProfiler.record(PipelineStage.FIRST_TOKEN, firstTokenMs!!, isCold = isColdInfer)
                        }

                        // Support both delta emissions and cumulative snapshot emissions safely.
                        val currentFull = totalBuilder.toString()
                        val delta = if (currentFull.isNotEmpty() && rawPiece.startsWith(currentFull)) {
                            rawPiece.substring(currentFull.length)
                        } else {
                            rawPiece
                        }
                        if (delta.isEmpty()) return@collect
                        totalBuilder.append(delta)
                        sentenceBuf.append(delta)

                        if (onSentenceChunk != null) {
                            while (true) {
                                val nextSentence = extractSpeakableSentence(sentenceBuf) ?: break
                                if (firstSentenceMs == null) {
                                    firstSentenceMs = PipelineProfiler.elapsedMsSince(inferStartNs)
                                    PipelineProfiler.record(PipelineStage.FIRST_SENTENCE, firstSentenceMs!!, isCold = isColdInfer)
                                }
                                onSentenceChunk.invoke(nextSentence)
                            }
                        }
                    }

                    val tail = sentenceBuf.toString().trim()
                    if (tail.isNotEmpty() && onSentenceChunk != null) {
                        if (firstSentenceMs == null) {
                            firstSentenceMs = PipelineProfiler.elapsedMsSince(inferStartNs)
                            PipelineProfiler.record(PipelineStage.FIRST_SENTENCE, firstSentenceMs!!, isCold = isColdInfer)
                        }
                        onSentenceChunk.invoke(tail)
                    }
                    totalBuilder.toString().trim()
                }
                activeConversation = null
                hasMeasuredColdInfer = true

                val inferMs = PipelineProfiler.elapsedMsSince(inferStartNs)
                PipelineProfiler.record(PipelineStage.AI_INFER, inferMs, isCold = isColdInfer)
                resourceGovernor.recordMeasurement(
                    gemmaInitMs = initMs,
                    gemmaInferMs = inferMs,
                    note = "Gemma-4-E2B-it ($activeBackendLabel)"
                )
                Log.d(
                    TAG,
                    "Gemma [$activeBackendLabel] locale=${responseLocale.tag} visual=$isVisual init=${initMs}ms ttfb=${firstTokenMs}ms firstSent=${firstSentenceMs}ms infer=${inferMs}ms len=${fullText.length}"
                )
                Result.success(
                    VisualAiResponse(
                        answerEnglish = fullText,
                        providerLabel = "Gemma-4-E2B-it ($activeBackendLabel)",
                        latencyMs = inferMs,
                        initLatencyMs = initMs,
                        backendUsed = activeBackendLabel,
                        responseLocale = responseLocale,
                        firstTokenLatencyMs = firstTokenMs,
                        firstSentenceLatencyMs = firstSentenceMs
                    )
                )
            } catch (t: Throwable) {
                activeConversation = null
                Log.e(TAG, "Gemma inference error: ${t.localizedMessage}", t)
                Result.failure(t)
            }
        }
    }

    private fun extractSpeakableSentence(buf: StringBuilder): String? {
        val text = buf.toString()
        for (i in text.indices) {
            val ch = text[i]
            val isTerminator = (ch == '.' || ch == '?' || ch == '!' || ch == '।' || ch == '\n')
            if (isTerminator && i >= 16) {
                val nextIsBoundary = (i + 1 >= text.length) || text[i + 1].isWhitespace()
                if (nextIsBoundary) {
                    val sentence = text.substring(0, i + 1).trim()
                    buf.delete(0, i + 1)
                    if (sentence.isNotEmpty()) return sentence
                }
            }
        }
        return null
    }

    private fun resizeJpegForVision(imageBytes: ByteArray, maxDim: Int = 768, quality: Int = 85): ByteArray {
        val decodeStart = PipelineProfiler.nowNs()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, bounds)
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        if (srcW <= 0 || srcH <= 0 || max(srcW, srcH) <= maxDim) {
            return imageBytes
        }
        var sampleSize = 1
        while (max(srcW / sampleSize, srcH / sampleSize) > maxDim * 2) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, opts) ?: return imageBytes
        PipelineProfiler.record(PipelineStage.JPEG_DECODE, PipelineProfiler.elapsedMsSince(decodeStart), isCold = false)

        val prepStart = PipelineProfiler.nowNs()
        return try {
            val curMax = max(decoded.width, decoded.height)
            val targetBmp = if (curMax > maxDim) {
                val scale = maxDim.toFloat() / curMax.toFloat()
                val nw = (decoded.width * scale).toInt().coerceAtLeast(1)
                val nh = (decoded.height * scale).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(decoded, nw, nh, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }
            val out = ByteArrayOutputStream(36 * 1024)
            targetBmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
            targetBmp.recycle()
            PipelineProfiler.record(PipelineStage.IMAGE_PREPROCESS, PipelineProfiler.elapsedMsSince(prepStart), isCold = false)
            out.toByteArray()
        } catch (_: Throwable) {
            runCatching { decoded.recycle() }
            imageBytes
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
                    maxNumTokens = 1024,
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
