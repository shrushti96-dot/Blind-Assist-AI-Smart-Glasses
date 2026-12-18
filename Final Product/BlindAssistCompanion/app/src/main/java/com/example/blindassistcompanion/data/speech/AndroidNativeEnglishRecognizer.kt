package com.example.blindassistcompanion.data.speech

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.blindassistcompanion.domain.repository.NoSpeechTimeoutException
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

data class NativeSttResult(
    val transcript: String,
    val confidence: Float? = null,
    val latencyMs: Long = 0L
)

interface NativeEnglishRecognizer {
    fun isOnDeviceAvailable(): Boolean
    suspend fun recognizeOnceEnIn(
        timeoutMs: Long = 7_000L,
        onReadyForSpeech: () -> Unit = {}
    ): Result<String>
    suspend fun recognizeOnceEnInDetailed(
        timeoutMs: Long = 7_000L,
        onReadyForSpeech: () -> Unit = {}
    ): Result<NativeSttResult> {
        val start = System.currentTimeMillis()
        return recognizeOnceEnIn(timeoutMs, onReadyForSpeech).map { text ->
            NativeSttResult(
                transcript = text,
                confidence = null,
                latencyMs = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            )
        }
    }
    fun cancel()
}

@Singleton
class AndroidNativeEnglishRecognizer @Inject constructor(
    @ApplicationContext private val context: Context
) : NativeEnglishRecognizer {

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var activeRecognizer: SpeechRecognizer? = null
    @Volatile
    private var activeContinuation: CancellableContinuation<Result<NativeSttResult>>? = null

    override fun isOnDeviceAvailable(): Boolean {
        val hasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) return false
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
    }

    override suspend fun recognizeOnceEnIn(
        timeoutMs: Long,
        onReadyForSpeech: () -> Unit
    ): Result<String> {
        return recognizeOnceEnInDetailed(timeoutMs, onReadyForSpeech).map { it.transcript }
    }

    override suspend fun recognizeOnceEnInDetailed(
        timeoutMs: Long,
        onReadyForSpeech: () -> Unit
    ): Result<NativeSttResult> {
        if (!isOnDeviceAvailable()) {
            return Result.failure(IllegalStateException("Android on-device English STT unavailable."))
        }

        val startMs = System.currentTimeMillis()
        val outcome = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                activeContinuation = cont
                cont.invokeOnCancellation {
                    cancel()
                }
                mainHandler.post {
                    try {
                        activeRecognizer?.destroy()
                    } catch (_: Exception) {
                    }
                    val recognizer = try {
                        SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                    } catch (e: Exception) {
                        activeContinuation = null
                        if (cont.isActive) {
                            cont.resume(Result.failure(e))
                        }
                        return@post
                    }
                    activeRecognizer = recognizer

                    recognizer.setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {
                            Log.d("NeuroEdgeNativeStt", "onReadyForSpeech (en-IN)")
                            onReadyForSpeech()
                        }
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {}
                        override fun onPartialResults(partialResults: Bundle?) {}
                        override fun onEvent(eventType: Int, params: Bundle?) {}

                        override fun onError(error: Int) {
                            val desc = SpeechErrorMapper.describeRecognitionError(error)
                            Log.w("NeuroEdgeNativeStt", "onError=$error ($desc)")
                            cleanupRecognizer(recognizer)
                            activeContinuation = null
                            if (cont.isActive) {
                                val errObj: Throwable = if (error == SpeechRecognizer.ERROR_NO_MATCH ||
                                    error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                                ) {
                                    NoSpeechTimeoutException(desc)
                                } else {
                                    IllegalStateException(desc)
                                }
                                cont.resume(Result.failure(errObj))
                            }
                        }

                        override fun onResults(results: Bundle?) {
                            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()
                                ?.trim()
                            val conf = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                                ?.firstOrNull()
                                ?.takeIf { !it.isNaN() && it in 0.0f..1.0f }
                            val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                            Log.d("NeuroEdgeNativeStt", "onResults text=${text ?: "<empty>"} conf=$conf latency=${elapsed}ms")
                            cleanupRecognizer(recognizer)
                            activeContinuation = null
                            if (cont.isActive) {
                                if (text.isNullOrBlank()) {
                                    cont.resume(Result.failure(IllegalStateException("Native EN STT returned empty text.")))
                                } else {
                                    cont.resume(
                                        Result.success(
                                            NativeSttResult(
                                                transcript = text,
                                                confidence = conf,
                                                latencyMs = elapsed
                                            )
                                        )
                                    )
                                }
                            }
                        }
                    })

                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    }
                    try {
                        recognizer.startListening(intent)
                    } catch (e: Exception) {
                        cleanupRecognizer(recognizer)
                        activeContinuation = null
                        if (cont.isActive) {
                            cont.resume(Result.failure(e))
                        }
                    }
                }
            }
        }

        if (outcome == null) {
            cancel()
            return Result.failure(NoSpeechTimeoutException("Native English recognition timed out."))
        }
        return outcome
    }

    override fun cancel() {
        mainHandler.post {
            activeRecognizer?.let { rec ->
                try {
                    rec.stopListening()
                    rec.destroy()
                } catch (_: Exception) {
                }
            }
            activeRecognizer = null
        }
        activeContinuation?.let { cont ->
            if (cont.isActive) {
                cont.resume(Result.failure(InterruptedException("Native speech recognition cancelled.")))
            }
        }
        activeContinuation = null
    }

    private fun cleanupRecognizer(recognizer: SpeechRecognizer) {
        try {
            recognizer.destroy()
        } catch (_: Exception) {
        }
        if (activeRecognizer === recognizer) {
            activeRecognizer = null
        }
    }
}
