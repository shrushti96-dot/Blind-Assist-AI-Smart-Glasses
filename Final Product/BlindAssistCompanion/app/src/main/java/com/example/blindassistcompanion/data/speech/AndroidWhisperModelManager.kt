package com.example.blindassistcompanion.data.speech

import android.content.Context
import com.example.blindassistcompanion.domain.repository.WhisperModelManager
import com.example.blindassistcompanion.domain.speech.WhisperModelLifecycleState
import com.example.blindassistcompanion.domain.speech.WhisperModelState
import com.example.blindassistcompanion.domain.speech.WhisperModelVariant
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AndroidWhisperModelManager private constructor(
    private val modelsDir: File,
    private val httpClient: OkHttpClient
) : WhisperModelManager {

    @Inject
    constructor(@ApplicationContext context: Context) : this(
        modelsDir = File(context.filesDir, "whisper_models"),
        httpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    )

    // Secondary constructor for unit tests without Android Context
    constructor(modelsDir: File) : this(
        modelsDir = modelsDir,
        httpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    )

    private val downloadMutex = Mutex()
    private val downloadCancelled = AtomicBoolean(false)
    @Volatile
    private var activeCall: Call? = null
    @Volatile
    private var loadedVariant: WhisperModelVariant? = null
    private data class VerifiedFileStamp(val length: Long, val lastModified: Long, val sha256: String)
    private val verifiedCache = HashMap<WhisperModelVariant, VerifiedFileStamp>()

    private val _modelState = MutableStateFlow(WhisperModelState())
    override val modelState: StateFlow<WhisperModelState> = _modelState.asStateFlow()

    init {
        refreshInstalledModels()
    }

    override fun selectVariant(variant: WhisperModelVariant) {
        _modelState.update { current ->
            if (current.selectedVariant == variant) return@update current
            val updated = buildBaselineStateForVariant(
                variant = variant,
                installedVariants = scanVerifiedVariants()
            )
            if (loadedVariant == variant && current.lifecycleState == WhisperModelLifecycleState.READY) {
                updated.copy(
                    lifecycleState = WhisperModelLifecycleState.READY,
                    initLatencyMs = current.initLatencyMs
                )
            } else {
                updated
            }
        }
    }

    override fun refreshInstalledModels() {
        val installed = scanVerifiedVariants()
        _modelState.update { current ->
            val variant = current.selectedVariant
            val activeLoaded = loadedVariant == variant
            if (activeLoaded && (
                    current.lifecycleState == WhisperModelLifecycleState.READY ||
                        current.lifecycleState == WhisperModelLifecycleState.TRANSCRIBING
                    )
            ) {
                current.copy(installedVariants = installed)
            } else if (current.lifecycleState == WhisperModelLifecycleState.DOWNLOADING) {
                current.copy(installedVariants = installed)
            } else {
                buildBaselineStateForVariant(variant, installed)
            }
        }
    }

    override suspend fun downloadSelectedModel(): Result<File> = withContext(Dispatchers.IO) {
        downloadMutex.withLock {
            val variant = _modelState.value.selectedVariant
            if (!modelsDir.exists() && !modelsDir.mkdirs()) {
                val msg = "Failed to create Whisper model storage directory: ${modelsDir.absolutePath}"
                _modelState.update {
                    it.copy(lifecycleState = WhisperModelLifecycleState.DOWNLOAD_FAILED, errorMessage = msg)
                }
                return@withContext Result.failure(IOException(msg))
            }

            // If exact verified file is already present, return immediately without re-downloading.
            val existing = verifyModelFile(variant)
            if (existing.isSuccess) {
                refreshInstalledModels()
                return@withContext existing
            }

            downloadCancelled.set(false)
            val partFile = File(modelsDir, "${variant.fileName}.part")
            val finalFile = modelFileFor(variant)
            if (partFile.exists()) {
                partFile.delete()
            }

            _modelState.update {
                it.copy(
                    selectedVariant = variant,
                    lifecycleState = WhisperModelLifecycleState.DOWNLOADING,
                    downloadedBytes = 0L,
                    totalBytes = variant.expectedBytes,
                    errorMessage = null
                )
            }

            val request = Request.Builder()
                .url(variant.downloadUrl)
                .get()
                .build()

            val call = httpClient.newCall(request)
            activeCall = call

            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("HTTP ${response.code} downloading ${variant.fileName}")
                    }
                    val body = response.body ?: throw IOException("Empty response body for ${variant.fileName}")
                    val totalBytes = body.contentLength().takeIf { it > 0L } ?: variant.expectedBytes
                    val digest = MessageDigest.getInstance("SHA-256")
                    var downloaded = 0L
                    var lastUiUpdateBytes = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(partFile).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                if (downloadCancelled.get()) {
                                    throw IOException("Model download cancelled by user")
                                }
                                val read = input.read(buffer)
                                if (read < 0) break
                                if (read == 0) continue
                                output.write(buffer, 0, read)
                                digest.update(buffer, 0, read)
                                downloaded += read
                                if (downloaded - lastUiUpdateBytes >= 256 * 1024 || downloaded == totalBytes) {
                                    lastUiUpdateBytes = downloaded
                                    _modelState.update {
                                        it.copy(
                                            downloadedBytes = downloaded,
                                            totalBytes = totalBytes
                                        )
                                    }
                                }
                            }
                            output.flush()
                        }
                    }

                    val actualSha = digest.digest().toHexLower()
                    if (downloaded != variant.expectedBytes) {
                        partFile.delete()
                        throw IOException(
                            "Downloaded size mismatch for ${variant.fileName}: expected ${variant.expectedBytes} bytes, got $downloaded bytes"
                        )
                    }
                    if (!actualSha.equals(variant.sha256, ignoreCase = true)) {
                        partFile.delete()
                        throw IOException(
                            "SHA-256 verification failed for ${variant.fileName}: expected ${variant.sha256}, got $actualSha"
                        )
                    }

                    if (finalFile.exists()) {
                        finalFile.delete()
                    }
                    if (!partFile.renameTo(finalFile)) {
                        partFile.copyTo(finalFile, overwrite = true)
                        partFile.delete()
                    }

                    val installed = scanVerifiedVariants()
                    _modelState.update {
                        it.copy(
                            selectedVariant = variant,
                            lifecycleState = WhisperModelLifecycleState.MODEL_VERIFIED,
                            downloadedBytes = finalFile.length(),
                            totalBytes = variant.expectedBytes,
                            localFilePath = finalFile.absolutePath,
                            verifiedSha256 = actualSha,
                            errorMessage = null,
                            installedVariants = installed
                        )
                    }
                    Result.success(finalFile)
                }
            } catch (t: Throwable) {
                partFile.delete()
                val msg = t.message ?: "Model download failed"
                _modelState.update {
                    it.copy(
                        lifecycleState = WhisperModelLifecycleState.DOWNLOAD_FAILED,
                        downloadedBytes = 0L,
                        errorMessage = msg,
                        installedVariants = scanVerifiedVariants()
                    )
                }
                Result.failure(t)
            } finally {
                activeCall = null
            }
        }
    }

    override fun cancelDownload() {
        downloadCancelled.set(true)
        activeCall?.cancel()
    }

    override fun verifyModelFile(variant: WhisperModelVariant): Result<File> {
        val file = modelFileFor(variant)
        if (!file.exists() || !file.isFile) {
            synchronized(verifiedCache) { verifiedCache.remove(variant) }
            return Result.failure(IOException("Model file not downloaded: ${variant.fileName}"))
        }
        val size = file.length()
        if (size != variant.expectedBytes) {
            synchronized(verifiedCache) { verifiedCache.remove(variant) }
            return Result.failure(
                IOException("Model file size mismatch (${variant.fileName}): $size != ${variant.expectedBytes}")
            )
        }
        val lastModified = file.lastModified()
        val cached = synchronized(verifiedCache) { verifiedCache[variant] }
        if (cached != null &&
            cached.length == size &&
            cached.lastModified == lastModified &&
            cached.sha256.equals(variant.sha256, ignoreCase = true)
        ) {
            return Result.success(file)
        }
        val sha = computeSha256(file)
        if (!sha.equals(variant.sha256, ignoreCase = true)) {
            synchronized(verifiedCache) { verifiedCache.remove(variant) }
            return Result.failure(
                IOException("Model checksum mismatch (${variant.fileName}): $sha != ${variant.sha256}")
            )
        }
        synchronized(verifiedCache) {
            verifiedCache[variant] = VerifiedFileStamp(size, lastModified, sha)
        }
        return Result.success(file)
    }

    override fun deleteModel(variant: WhisperModelVariant): Result<Unit> {
        val file = modelFileFor(variant)
        val partFile = File(modelsDir, "${variant.fileName}.part")
        if (partFile.exists()) partFile.delete()
        val deleted = !file.exists() || file.delete()
        if (!deleted) {
            return Result.failure(IOException("Unable to delete ${file.absolutePath}"))
        }
        if (loadedVariant == variant) {
            loadedVariant = null
        }
        refreshInstalledModels()
        return Result.success(Unit)
    }

    override fun reportModelLoading(variant: WhisperModelVariant) {
        _modelState.update {
            it.copy(
                selectedVariant = variant,
                lifecycleState = WhisperModelLifecycleState.LOADING,
                errorMessage = null
            )
        }
    }

    override fun reportModelReady(variant: WhisperModelVariant, initLatencyMs: Long) {
        loadedVariant = variant
        _modelState.update {
            it.copy(
                selectedVariant = variant,
                lifecycleState = WhisperModelLifecycleState.READY,
                initLatencyMs = initLatencyMs,
                localFilePath = modelFileFor(variant).absolutePath,
                verifiedSha256 = variant.sha256,
                errorMessage = null,
                installedVariants = scanVerifiedVariants()
            )
        }
    }

    override fun reportModelTranscribing(variant: WhisperModelVariant) {
        loadedVariant = variant
        _modelState.update {
            it.copy(
                selectedVariant = variant,
                lifecycleState = WhisperModelLifecycleState.TRANSCRIBING,
                errorMessage = null
            )
        }
    }

    override fun reportModelUnloaded() {
        loadedVariant = null
        refreshInstalledModels()
    }

    override fun reportModelError(message: String) {
        loadedVariant = null
        _modelState.update {
            it.copy(
                lifecycleState = WhisperModelLifecycleState.ERROR,
                errorMessage = message,
                installedVariants = scanVerifiedVariants()
            )
        }
    }

    private fun modelFileFor(variant: WhisperModelVariant): File = File(modelsDir, variant.fileName)

    private fun scanVerifiedVariants(): Set<WhisperModelVariant> {
        if (!modelsDir.exists()) return emptySet()
        return WhisperModelVariant.entries.filterTo(linkedSetOf()) { variant ->
            val file = modelFileFor(variant)
            file.exists() && file.length() == variant.expectedBytes
        }
    }

    private fun buildBaselineStateForVariant(
        variant: WhisperModelVariant,
        installedVariants: Set<WhisperModelVariant>
    ): WhisperModelState {
        val file = modelFileFor(variant)
        val isPresentWithExpectedSize = file.exists() && file.length() == variant.expectedBytes
        return if (isPresentWithExpectedSize) {
            WhisperModelState(
                selectedVariant = variant,
                lifecycleState = WhisperModelLifecycleState.MODEL_VERIFIED,
                downloadedBytes = file.length(),
                totalBytes = variant.expectedBytes,
                localFilePath = file.absolutePath,
                verifiedSha256 = variant.sha256,
                installedVariants = installedVariants
            )
        } else {
            WhisperModelState(
                selectedVariant = variant,
                lifecycleState = WhisperModelLifecycleState.NOT_DOWNLOADED,
                downloadedBytes = 0L,
                totalBytes = variant.expectedBytes,
                installedVariants = installedVariants
            )
        }
    }

    companion object {
        fun computeSha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read > 0) digest.update(buffer, 0, read)
                }
            }
            return digest.digest().toHexLower()
        }

        private fun ByteArray.toHexLower(): String {
            val sb = StringBuilder(size * 2)
            for (b in this) {
                val i = b.toInt() and 0xFF
                sb.append("0123456789abcdef"[i ushr 4])
                sb.append("0123456789abcdef"[i and 0x0F])
            }
            return sb.toString()
        }
    }
}
