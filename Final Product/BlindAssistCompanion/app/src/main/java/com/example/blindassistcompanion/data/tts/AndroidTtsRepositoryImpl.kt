package com.example.blindassistcompanion.data.tts

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.example.blindassistcompanion.domain.repository.TtsPreferencesRepository
import com.example.blindassistcompanion.domain.repository.TtsRepository
import com.example.blindassistcompanion.domain.speech.OfflineVoiceAvailability
import com.example.blindassistcompanion.domain.speech.OfflineVoiceSelector
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.TtsVoiceInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Primary offline-first speech synthesis engine using Android native TextToSpeech.
 * Explicitly selects installed non-network voices for en-IN, hi-IN, and mr-IN,
 * applies user language/rate/pitch preferences, and reports missing offline voices
 * without silent online fallback.
 */
@Singleton
class AndroidTtsRepositoryImpl @Inject constructor(
    @ApplicationContext context: Context,
    private val ttsPreferencesRepository: TtsPreferencesRepository
) : TtsRepository, TextToSpeech.OnInitListener {

    companion object {
        private const val TAG = "NeuroEdgeTts"
    }

    private var tts: TextToSpeech? = null
    @Volatile
    private var isInitialized = false
    @Volatile
    private var initDeferred = CompletableDeferred<Boolean>()
    private val utteranceWaiters = ConcurrentHashMap<String, CancellableContinuation<Unit>>()
    @Volatile
    private var interruptedByStop = false

    private val _offlineAvailability = MutableStateFlow<Map<String, OfflineVoiceAvailability>>(emptyMap())
    val offlineAvailability: StateFlow<Map<String, OfflineVoiceAvailability>> = _offlineAvailability.asStateFlow()

    private val _lastMissingVoiceWarning = MutableStateFlow<String?>(null)
    val lastMissingVoiceWarning: StateFlow<String?> = _lastMissingVoiceWarning.asStateFlow()

    init {
        tts = TextToSpeech(context, this)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val attrs = AudioAttributes.Builder()
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .build()
            tts?.setAudioAttributes(attrs)
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    utteranceId?.let { utteranceWaiters.remove(it)?.resume(Unit) }
                }

                override fun onStop(utteranceId: String?, interrupted: Boolean) {
                    if (interrupted) interruptedByStop = true
                    utteranceId?.let { utteranceWaiters.remove(it)?.resume(Unit) }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    utteranceId?.let { utteranceWaiters.remove(it)?.resume(Unit) }
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    utteranceId?.let { utteranceWaiters.remove(it)?.resume(Unit) }
                }
            })
            isInitialized = true
            refreshOfflineAvailability()
            applyPreferencesForLocale(ttsPreferencesRepository.preferences.value.preferredLocale.tag)
            initDeferred.complete(true)
            Log.d(TAG, "Android TTS initialized successfully.")
        } else {
            initDeferred.complete(false)
            Log.w(TAG, "Android TTS initialization failed status=$status")
        }
    }

    fun refreshOfflineAvailability(): Map<String, OfflineVoiceAvailability> {
        val engine = tts
        if (engine == null || !isInitialized) {
            return emptyMap()
        }
        val voiceInfos = enumerateVoiceInfos(engine)
        val availability = SupportedTtsLocale.entries.associate { locale ->
            val langAvail = try {
                engine.isLanguageAvailable(Locale.forLanguageTag(locale.tag)) >= TextToSpeech.LANG_AVAILABLE
            } catch (_: Exception) {
                false
            }
            locale.tag to OfflineVoiceSelector.evaluateAvailability(voiceInfos, locale, langAvail)
        }
        _offlineAvailability.value = availability
        return availability
    }

    override fun speak(text: String) {
        val preferredTag = ttsPreferencesRepository.preferences.value.preferredLocale.tag
        speakInLocale(text, preferredTag)
    }

    override fun speakInLocale(text: String, localeTag: String) {
        enqueueUtterance(text, localeTag, utteranceId = "tts_${System.currentTimeMillis()}")
    }

    override suspend fun speakAndAwait(text: String, localeTag: String?) {
        speakInternal(text, localeTag, flushQueue = true, settleBuffer = true)
    }

    override suspend fun speakQueuedAndAwait(text: String, localeTag: String?, flushQueue: Boolean) {
        speakInternal(text, localeTag, flushQueue = flushQueue, settleBuffer = false)
    }

    private suspend fun speakInternal(
        text: String,
        localeTag: String?,
        flushQueue: Boolean,
        settleBuffer: Boolean
    ) {
        val targetTag = localeTag ?: ttsPreferencesRepository.preferences.value.preferredLocale.tag
        if (text.isBlank()) return
        if (!isInitialized) {
            Log.d(TAG, "Waiting for TTS engine initialization before speaking...")
            val ready = withTimeoutOrNull(2_000L) { initDeferred.await() } == true
            if (!ready) {
                Log.w(TAG, "TTS engine did not finish initializing within 2000ms.")
                return
            }
        }
        tts ?: return
        interruptedByStop = false
        val utteranceId = "tts_await_${System.nanoTime()}"
        val awaitTimeoutMs = maxOf(6_000L, minOf(20_000L, text.length * 140L))
        withTimeoutOrNull(awaitTimeoutMs) {
            suspendCancellableCoroutine { cont ->
                utteranceWaiters[utteranceId] = cont
                cont.invokeOnCancellation { utteranceWaiters.remove(utteranceId) }
                val queued = enqueueUtterance(text, targetTag, utteranceId, flushQueue = flushQueue)
                if (!queued) {
                    utteranceWaiters.remove(utteranceId)
                    if (cont.isActive) cont.resume(Unit)
                }
            }
        }
        // Acoustic settle buffer ONLY after normal natural completion; barge-in interrupts must return at once.
        if (settleBuffer && !interruptedByStop) {
            delay(120L)
        }
    }

    private fun enqueueUtterance(
        text: String,
        localeTag: String,
        utteranceId: String,
        flushQueue: Boolean = true
    ): Boolean {
        val engine = tts ?: return false
        if (!isInitialized || text.isBlank()) return false

        val prefs = ttsPreferencesRepository.preferences.value.normalized()
        engine.setSpeechRate(prefs.speechRate)
        engine.setPitch(prefs.pitch)

        val offlineVoice = applyPreferencesForLocale(localeTag)
        if (offlineVoice == null) {
            val warn = "Offline voice pack missing for $localeTag; online TTS fallback disabled."
            _lastMissingVoiceWarning.value = warn
            Log.w(TAG, warn)
            return false
        }

        _lastMissingVoiceWarning.value = null
        @Suppress("DEPRECATION")
        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS, "false")
        }
        val mode = if (flushQueue) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val rc = engine.speak(text, mode, params, utteranceId)
        if (rc != TextToSpeech.SUCCESS) {
            Log.w(TAG, "engine.speak failed rc=$rc locale=$localeTag")
        } else {
            Log.d(TAG, "Queued offline TTS [$localeTag mode=${if (flushQueue) "FLUSH" else "ADD"}]: ${text.take(60)}")
        }
        return rc == TextToSpeech.SUCCESS
    }

    override fun stop() {
        interruptedByStop = true
        utteranceWaiters.keys.forEach { key ->
            utteranceWaiters.remove(key)?.resume(Unit)
        }
        if (isInitialized) {
            tts?.stop()
        }
    }

    override fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        isInitialized = false
    }

    private fun applyPreferencesForLocale(localeTag: String): Voice? {
        val engine = tts ?: return null
        val locale = Locale.forLanguageTag(localeTag)
        val langAvail = try {
            engine.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE
        } catch (_: Exception) {
            false
        }
        if (!langAvail) return null

        val voiceInfos = enumerateVoiceInfos(engine)
        val bestInfo = OfflineVoiceSelector.selectBestOfflineVoice(voiceInfos, localeTag) ?: return null
        val bestVoice = engine.voices?.firstOrNull {
            it.name == bestInfo.name && !it.isNetworkConnectionRequired
        } ?: return null

        engine.voice = bestVoice
        return bestVoice
    }

    private fun enumerateVoiceInfos(engine: TextToSpeech): List<TtsVoiceInfo> {
        val rawVoices = try {
            engine.voices.orEmpty()
        } catch (_: Exception) {
            emptySet()
        }
        return rawVoices.map { voice ->
            val notInstalled = voice.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true
            TtsVoiceInfo(
                name = voice.name,
                localeTag = voice.locale.toLanguageTag(),
                requiresNetwork = voice.isNetworkConnectionRequired,
                isInstalled = !notInstalled,
                quality = voice.quality,
                latency = voice.latency
            )
        }
    }
}
