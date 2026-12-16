package com.example.blindassistcompanion.data.speech

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import com.example.blindassistcompanion.domain.repository.SpeechDiagnosticsRepository
import com.example.blindassistcompanion.domain.repository.TtsPreferencesRepository
import com.example.blindassistcompanion.domain.speech.BluetoothAudioInspection
import com.example.blindassistcompanion.domain.speech.LocaleSpeechCheck
import com.example.blindassistcompanion.domain.speech.OfflineVoiceSelector
import com.example.blindassistcompanion.domain.speech.RecognitionPhase
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.TtsLocaleTestResult
import com.example.blindassistcompanion.domain.speech.TtsVoiceInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

object SpeechErrorMapper {
    fun describeRecognitionError(errorCode: Int): String = when (errorCode) {
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "ERROR_NETWORK_TIMEOUT ($errorCode): Network operation timed out"
        SpeechRecognizer.ERROR_NETWORK -> "ERROR_NETWORK ($errorCode): Network error"
        SpeechRecognizer.ERROR_AUDIO -> "ERROR_AUDIO ($errorCode): Audio recording error"
        SpeechRecognizer.ERROR_SERVER -> "ERROR_SERVER ($errorCode): Server sends error status"
        SpeechRecognizer.ERROR_CLIENT -> "ERROR_CLIENT ($errorCode): Client side error"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "ERROR_SPEECH_TIMEOUT ($errorCode): No speech input"
        SpeechRecognizer.ERROR_NO_MATCH -> "ERROR_NO_MATCH ($errorCode): No recognition result matched"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "ERROR_RECOGNIZER_BUSY ($errorCode): RecognitionService busy"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "ERROR_INSUFFICIENT_PERMISSIONS ($errorCode): Insufficient permissions"
        10 -> "ERROR_TOO_MANY_REQUESTS (10): Too many requests from client"
        11 -> "ERROR_SERVER_DISCONNECTED (11): Server disconnected"
        12 -> "ERROR_LANGUAGE_NOT_SUPPORTED (12): Requested language not supported"
        13 -> "ERROR_LANGUAGE_UNAVAILABLE (13): Requested language pack not downloaded/unavailable offline"
        14 -> "ERROR_CANNOT_CHECK_SUPPORT (14): Service cannot check support"
        15 -> "ERROR_CANNOT_LISTEN_TO_DOWNLOAD_EVENTS (15): Cannot listen to download events"
        else -> "UNKNOWN_ERROR ($errorCode)"
    }

    fun phaseForRecognitionError(errorCode: Int?): RecognitionPhase = when (errorCode) {
        12, 13 -> RecognitionPhase.LANGUAGE_UNAVAILABLE
        else -> RecognitionPhase.RECOGNITION_FAILED
    }

    fun describeTtsLanguageStatus(status: Int): String = when (status) {
        TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE -> "Available (country + variant)"
        TextToSpeech.LANG_COUNTRY_AVAILABLE -> "Available (country)"
        TextToSpeech.LANG_AVAILABLE -> "Available (language)"
        TextToSpeech.LANG_MISSING_DATA -> "Missing offline voice data"
        TextToSpeech.LANG_NOT_SUPPORTED -> "Not supported"
        else -> "Unknown status ($status)"
    }
}

@Singleton
class AndroidSpeechDiagnosticsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val ttsPreferencesRepository: TtsPreferencesRepository
) : SpeechDiagnosticsRepository, TextToSpeech.OnInitListener {

    companion object {
        const val SUPPORT_CHECK_TIMEOUT_MS = 5_000L
        const val STOP_RESULT_TIMEOUT_MS = 3_000L

        val DIAGNOSTIC_LOCALES = linkedMapOf(
            "en-IN" to "English (India)",
            "hi-IN" to "Hindi (India)",
            "mr-IN" to "Marathi (India)"
        )
        private val TEST_PHRASES = mapOf(
            "en-IN" to "NeuroEdge offline speech test in Indian English.",
            "hi-IN" to "न्यूरोएज ऑफलाइन हिंदी आवाज परीक्षण।",
            "mr-IN" to "न्यूरोएज ऑफलाइन मराठी आवाज चाचणी."
        )
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _isRecognitionServiceAvailable = MutableStateFlow(false)
    override val isRecognitionServiceAvailable: StateFlow<Boolean> = _isRecognitionServiceAvailable.asStateFlow()

    private val _isOnDeviceRecognitionAvailable = MutableStateFlow(false)
    override val isOnDeviceRecognitionAvailable: StateFlow<Boolean> = _isOnDeviceRecognitionAvailable.asStateFlow()

    private val _microphonePermissionGranted = MutableStateFlow(false)
    override val microphonePermissionGranted: StateFlow<Boolean> = _microphonePermissionGranted.asStateFlow()

    private val _recognitionPhase = MutableStateFlow(RecognitionPhase.READY)
    override val recognitionPhase: StateFlow<RecognitionPhase> = _recognitionPhase.asStateFlow()

    private val _localeChecks = MutableStateFlow(
        DIAGNOSTIC_LOCALES.mapValues { (tag, label) ->
            LocaleSpeechCheck(localeTag = tag, displayName = label)
        }
    )
    override val localeChecks: StateFlow<Map<String, LocaleSpeechCheck>> = _localeChecks.asStateFlow()

    private val _isListeningOffline = MutableStateFlow(false)
    override val isListeningOffline: StateFlow<Boolean> = _isListeningOffline.asStateFlow()

    private val _activeListeningLocale = MutableStateFlow<String?>(null)
    override val activeListeningLocale: StateFlow<String?> = _activeListeningLocale.asStateFlow()

    private val _lastTranscript = MutableStateFlow<String?>(null)
    override val lastTranscript: StateFlow<String?> = _lastTranscript.asStateFlow()

    private val _lastRecognitionLatencyMs = MutableStateFlow<Long?>(null)
    override val lastRecognitionLatencyMs: StateFlow<Long?> = _lastRecognitionLatencyMs.asStateFlow()

    private val _lastRecognitionErrorCode = MutableStateFlow<Int?>(null)
    override val lastRecognitionErrorCode: StateFlow<Int?> = _lastRecognitionErrorCode.asStateFlow()

    private val _lastRecognitionErrorMessage = MutableStateFlow<String?>(null)
    override val lastRecognitionErrorMessage: StateFlow<String?> = _lastRecognitionErrorMessage.asStateFlow()

    private val _callbackSequence = MutableStateFlow<List<String>>(emptyList())
    override val callbackSequence: StateFlow<List<String>> = _callbackSequence.asStateFlow()

    private val _isTtsReady = MutableStateFlow(false)
    override val isTtsReady: StateFlow<Boolean> = _isTtsReady.asStateFlow()

    private val _installedTtsVoices = MutableStateFlow<List<TtsVoiceInfo>>(emptyList())
    override val installedTtsVoices: StateFlow<List<TtsVoiceInfo>> = _installedTtsVoices.asStateFlow()

    private val _ttsLocaleResults = MutableStateFlow(
        DIAGNOSTIC_LOCALES.mapValues { (tag, label) ->
            TtsLocaleTestResult(localeTag = tag, displayName = label)
        }
    )
    override val ttsLocaleResults: StateFlow<Map<String, TtsLocaleTestResult>> = _ttsLocaleResults.asStateFlow()

    private val _bluetoothAudioInspection = MutableStateFlow(BluetoothAudioInspection())
    override val bluetoothAudioInspection: StateFlow<BluetoothAudioInspection> = _bluetoothAudioInspection.asStateFlow()

    private var activeSpeechRecognizer: SpeechRecognizer? = null
    private var diagnosticTts: TextToSpeech? = null
    private var activeFocusRequest: AudioFocusRequest? = null
    private val pendingLocaleChecks = ArrayDeque<String>()
    private var isSupportCheckRunning = false
    private var activeSupportTimeoutRunnable: Runnable? = null
    private var activeStopTimeoutRunnable: Runnable? = null
    private var recognitionStartElapsedMs: Long = 0L
    private var speechEndElapsedMs: Long = 0L

    init {
        refreshEnvironmentStatus()
        diagnosticTts = TextToSpeech(context, this)
    }

    override fun refreshEnvironmentStatus() {
        _isRecognitionServiceAvailable.value = SpeechRecognizer.isRecognitionAvailable(context)
        _isOnDeviceRecognitionAvailable.value =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

        _microphonePermissionGranted.value =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED

        val btGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .filter { isBluetoothDeviceType(it.type) }
            .map { "${it.productName} (${describeAudioDeviceType(it.type)})" }
        val inputs = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .filter { isBluetoothDeviceType(it.type) }
            .map { "${it.productName} (${describeAudioDeviceType(it.type)})" }

        _bluetoothAudioInspection.value = BluetoothAudioInspection(
            bluetoothPermissionGranted = btGranted,
            connectedAudioOutputs = outputs,
            connectedAudioInputs = inputs
        )
    }

    override fun checkAllOnDeviceLocaleSupport() {
        refreshEnvironmentStatus()
        mainHandler.post {
            activeSupportTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            activeSupportTimeoutRunnable = null
            isSupportCheckRunning = false
            pendingLocaleChecks.clear()
            DIAGNOSTIC_LOCALES.keys.forEach { pendingLocaleChecks.addLast(it) }
            _callbackSequence.value = listOf("checkAllOnDeviceLocaleSupport(en-IN, hi-IN, mr-IN)")
            runNextQueuedSupportCheck()
        }
    }

    override fun checkOnDeviceLocaleSupport(localeTag: String) {
        refreshEnvironmentStatus()
        mainHandler.post {
            if (!pendingLocaleChecks.contains(localeTag)) {
                pendingLocaleChecks.addLast(localeTag)
            }
            if (!isSupportCheckRunning) {
                runNextQueuedSupportCheck()
            }
        }
    }

    private fun runNextQueuedSupportCheck() {
        val localeTag = pendingLocaleChecks.removeFirstOrNull()
        if (localeTag == null) {
            isSupportCheckRunning = false
            if (!_isListeningOffline.value && _recognitionPhase.value == RecognitionPhase.CHECKING_SUPPORT) {
                _recognitionPhase.value = RecognitionPhase.READY
            }
            return
        }
        isSupportCheckRunning = true
        _recognitionPhase.value = RecognitionPhase.CHECKING_SUPPORT
        val label = DIAGNOSTIC_LOCALES[localeTag] ?: localeTag

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            _localeChecks.update { current ->
                current + (localeTag to LocaleSpeechCheck(
                    localeTag = localeTag,
                    displayName = label,
                    isChecking = false,
                    isOnDeviceSupported = false,
                    errorMessage = "RecognitionSupport API requires Android 13 (API 33)+."
                ))
            }
            appendCallback("checkSupport($localeTag) -> unsupported (API < 33)")
            runNextQueuedSupportCheck()
            return
        }

        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            _localeChecks.update { current ->
                current + (localeTag to LocaleSpeechCheck(
                    localeTag = localeTag,
                    displayName = label,
                    isChecking = false,
                    isOnDeviceSupported = false,
                    errorMessage = "On-device recognition service unavailable on device (online fallback disabled)."
                ))
            }
            appendCallback("checkSupport($localeTag) -> isOnDeviceRecognitionAvailable=false")
            runNextQueuedSupportCheck()
            return
        }

        _localeChecks.update { current ->
            current + (localeTag to LocaleSpeechCheck(
                localeTag = localeTag,
                displayName = label,
                isChecking = true
            ))
        }

        val checker = try {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } catch (e: Exception) {
            _localeChecks.update { current ->
                current + (localeTag to LocaleSpeechCheck(
                    localeTag = localeTag,
                    displayName = label,
                    isChecking = false,
                    isOnDeviceSupported = false,
                    errorMessage = "Failed creating on-device recognizer: ${e.localizedMessage}"
                ))
            }
            appendCallback("checkSupport($localeTag) -> createOnDeviceSpeechRecognizer threw ${e.javaClass.simpleName}")
            runNextQueuedSupportCheck()
            return
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }

        val completed = AtomicBoolean(false)
        val timeoutRunnable = Runnable {
            if (completed.compareAndSet(false, true)) {
                _localeChecks.update { current ->
                    current + (localeTag to LocaleSpeechCheck(
                        localeTag = localeTag,
                        displayName = label,
                        isChecking = false,
                        isOnDeviceSupported = false,
                        timedOut = true,
                        errorMessage = "Support check timed out after ${SUPPORT_CHECK_TIMEOUT_MS} ms (callback not received)."
                    ))
                }
                appendCallback("checkSupport($localeTag) -> TIMEOUT (${SUPPORT_CHECK_TIMEOUT_MS}ms)")
                try {
                    checker.destroy()
                } catch (_: Exception) {
                }
                activeSupportTimeoutRunnable = null
                runNextQueuedSupportCheck()
            }
        }
        activeSupportTimeoutRunnable = timeoutRunnable
        mainHandler.postDelayed(timeoutRunnable, SUPPORT_CHECK_TIMEOUT_MS)

        checker.checkRecognitionSupport(
            intent,
            ContextCompat.getMainExecutor(context),
            object : RecognitionSupportCallback {
                override fun onSupportResult(recognitionSupport: RecognitionSupport) {
                    if (!completed.compareAndSet(false, true)) return
                    mainHandler.removeCallbacks(timeoutRunnable)
                    activeSupportTimeoutRunnable = null

                    val installed = recognitionSupport.installedOnDeviceLanguages
                    val supported = recognitionSupport.supportedOnDeviceLanguages
                    val pending = recognitionSupport.pendingOnDeviceLanguages
                    val isLocaleInstalled = installed.any { it.equals(localeTag, ignoreCase = true) }
                    val isLocalePending = pending.any { it.equals(localeTag, ignoreCase = true) }
                    val isLocaleSupported = isLocaleInstalled ||
                        supported.any { it.equals(localeTag, ignoreCase = true) }
                    val note = when {
                        isLocaleInstalled -> null
                        isLocalePending -> "Offline language pack download pending."
                        isLocaleSupported -> "Supported offline, but language pack is not installed yet."
                        installed.isNotEmpty() -> "Not in installedOnDeviceLanguages (installed: ${installed.joinToString()})."
                        else -> "Not listed in installed/supported on-device languages."
                    }
                    _localeChecks.update { current ->
                        current + (localeTag to LocaleSpeechCheck(
                            localeTag = localeTag,
                            displayName = label,
                            isChecking = false,
                            isOnDeviceSupported = isLocaleInstalled,
                            timedOut = false,
                            installedLanguages = installed,
                            supportedLanguages = supported,
                            errorMessage = note
                        ))
                    }
                    appendCallback(
                        "checkSupport($localeTag) -> onSupportResult(installed=${installed.size}, supported=${supported.size}, match=$isLocaleInstalled)"
                    )
                    try {
                        checker.destroy()
                    } catch (_: Exception) {
                    }
                    runNextQueuedSupportCheck()
                }

                override fun onError(error: Int) {
                    if (!completed.compareAndSet(false, true)) return
                    mainHandler.removeCallbacks(timeoutRunnable)
                    activeSupportTimeoutRunnable = null

                    _localeChecks.update { current ->
                        current + (localeTag to LocaleSpeechCheck(
                            localeTag = localeTag,
                            displayName = label,
                            isChecking = false,
                            isOnDeviceSupported = false,
                            timedOut = false,
                            errorCode = error,
                            errorMessage = SpeechErrorMapper.describeRecognitionError(error)
                        ))
                    }
                    appendCallback("checkSupport($localeTag) -> onError($error)")
                    try {
                        checker.destroy()
                    } catch (_: Exception) {
                    }
                    runNextQueuedSupportCheck()
                }
            }
        )
    }

    override fun startOfflineRecognitionTest(localeTag: String) {
        refreshEnvironmentStatus()
        stopTts()
        _callbackSequence.value = listOf("startOfflineRecognitionTest($localeTag)")
        _lastRecognitionErrorCode.value = null
        _lastRecognitionErrorMessage.value = null
        _lastRecognitionLatencyMs.value = null

        if (!_microphonePermissionGranted.value) {
            _recognitionPhase.value = RecognitionPhase.RECOGNITION_FAILED
            _lastRecognitionErrorCode.value = SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
            _lastRecognitionErrorMessage.value =
                SpeechErrorMapper.describeRecognitionError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
            appendCallback("aborted: RECORD_AUDIO permission denied")
            return
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        ) {
            _recognitionPhase.value = RecognitionPhase.LANGUAGE_UNAVAILABLE
            _lastRecognitionErrorCode.value = null
            _lastRecognitionErrorMessage.value =
                "On-device SpeechRecognizer unavailable (no silent fallback to online recognition)."
            appendCallback("aborted: isOnDeviceRecognitionAvailable=false")
            return
        }

        if (!requestAudioFocus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)) {
            _recognitionPhase.value = RecognitionPhase.RECOGNITION_FAILED
            _lastRecognitionErrorMessage.value = "Failed to acquire audio focus for speech recognition."
            appendCallback("aborted: AudioFocus denied")
            return
        }

        mainHandler.post {
            activeStopTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            activeStopTimeoutRunnable = null
            try {
                activeSpeechRecognizer?.destroy()
            } catch (_: Exception) {
            }

            val recognizer = try {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } catch (e: Exception) {
                abandonAudioFocus()
                _recognitionPhase.value = RecognitionPhase.RECOGNITION_FAILED
                _lastRecognitionErrorMessage.value = "createOnDeviceSpeechRecognizer failed: ${e.localizedMessage}"
                appendCallback("createOnDeviceSpeechRecognizer threw ${e.javaClass.simpleName}")
                return@post
            }
            activeSpeechRecognizer = recognizer
            val loggedFirstRms = AtomicBoolean(false)

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    val delta = (SystemClock.elapsedRealtime() - recognitionStartElapsedMs).coerceAtLeast(0L)
                    _isListeningOffline.value = true
                    _activeListeningLocale.value = localeTag
                    _recognitionPhase.value = RecognitionPhase.LISTENING
                    speechEndElapsedMs = 0L
                    appendCallback("onReadyForSpeech(+${delta}ms)")
                }

                override fun onBeginningOfSpeech() {
                    val delta = (SystemClock.elapsedRealtime() - recognitionStartElapsedMs).coerceAtLeast(0L)
                    appendCallback("onBeginningOfSpeech(+${delta}ms)")
                }

                override fun onRmsChanged(rmsdB: Float) {
                    if (loggedFirstRms.compareAndSet(false, true)) {
                        appendCallback("onRmsChanged(first=${"%.1f".format(Locale.US, rmsdB)}dB)")
                    }
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    speechEndElapsedMs = SystemClock.elapsedRealtime()
                    _isListeningOffline.value = false
                    _recognitionPhase.value = RecognitionPhase.PROCESSING
                    val delta = (speechEndElapsedMs - recognitionStartElapsedMs).coerceAtLeast(0L)
                    appendCallback("onEndOfSpeech(+${delta}ms)")
                }

                override fun onError(error: Int) {
                    activeStopTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
                    activeStopTimeoutRunnable = null
                    val ref = if (speechEndElapsedMs > 0L) speechEndElapsedMs else recognitionStartElapsedMs
                    val latency = if (ref > 0L) (SystemClock.elapsedRealtime() - ref).coerceAtLeast(0L) else null
                    _lastRecognitionLatencyMs.value = latency
                    _isListeningOffline.value = false
                    _activeListeningLocale.value = null
                    _lastRecognitionErrorCode.value = error
                    _lastRecognitionErrorMessage.value = SpeechErrorMapper.describeRecognitionError(error)
                    _recognitionPhase.value = SpeechErrorMapper.phaseForRecognitionError(error)
                    appendCallback("onError($error, latency=${latency ?: -1}ms)")
                    abandonAudioFocus()
                    try {
                        recognizer.destroy()
                    } catch (_: Exception) {
                    }
                    if (activeSpeechRecognizer === recognizer) {
                        activeSpeechRecognizer = null
                    }
                }

                override fun onResults(results: Bundle?) {
                    activeStopTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
                    activeStopTimeoutRunnable = null
                    val ref = if (speechEndElapsedMs > 0L) speechEndElapsedMs else recognitionStartElapsedMs
                    val latency = if (ref > 0L) (SystemClock.elapsedRealtime() - ref).coerceAtLeast(0L) else null
                    _lastRecognitionLatencyMs.value = latency
                    _isListeningOffline.value = false
                    _activeListeningLocale.value = null
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val transcript = matches?.firstOrNull()
                    if (transcript.isNullOrBlank()) {
                        _lastTranscript.value = null
                        _recognitionPhase.value = RecognitionPhase.RECOGNITION_FAILED
                        _lastRecognitionErrorMessage.value = "Recognizer returned empty transcript."
                        appendCallback("onResults(empty, latency=${latency ?: -1}ms)")
                    } else {
                        _lastTranscript.value = transcript
                        _recognitionPhase.value = RecognitionPhase.TRANSCRIPT_RECEIVED
                        appendCallback("onResults(len=${transcript.length}, latency=${latency ?: -1}ms)")
                    }
                    abandonAudioFocus()
                    try {
                        recognizer.destroy()
                    } catch (_: Exception) {
                    }
                    if (activeSpeechRecognizer === recognizer) {
                        activeSpeechRecognizer = null
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                    if (!partial.isNullOrBlank()) {
                        appendCallback("onPartialResults(len=${partial.length})")
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {
                    appendCallback("onEvent($eventType)")
                }
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            }
            recognitionStartElapsedMs = SystemClock.elapsedRealtime()
            speechEndElapsedMs = 0L
            _recognitionPhase.value = RecognitionPhase.LISTENING
            _isListeningOffline.value = true
            _activeListeningLocale.value = localeTag
            appendCallback("startListening($localeTag, EXTRA_PREFER_OFFLINE=true)")
            recognizer.startListening(intent)
        }
    }

    override fun stopOfflineRecognitionTest() {
        mainHandler.post {
            val recognizer = activeSpeechRecognizer ?: run {
                _isListeningOffline.value = false
                _activeListeningLocale.value = null
                abandonAudioFocus()
                return@post
            }

            _isListeningOffline.value = false
            _recognitionPhase.value = RecognitionPhase.PROCESSING
            appendCallback("stopListening() -> awaiting onResults/onError")
            try {
                recognizer.stopListening()
            } catch (_: Exception) {
            }

            // Give the on-device recognizer a bounded window to deliver onResults before cleanup.
            activeStopTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            val stopTimeout = Runnable {
                if (activeSpeechRecognizer === recognizer) {
                    appendCallback("stopTimeout(${STOP_RESULT_TIMEOUT_MS}ms) -> destroy()")
                    if (_recognitionPhase.value == RecognitionPhase.PROCESSING) {
                        _recognitionPhase.value = RecognitionPhase.RECOGNITION_FAILED
                        _lastRecognitionErrorMessage.value = "Recognizer stopped without delivering results."
                    }
                    _activeListeningLocale.value = null
                    try {
                        recognizer.destroy()
                    } catch (_: Exception) {
                    }
                    activeSpeechRecognizer = null
                    abandonAudioFocus()
                }
            }
            activeStopTimeoutRunnable = stopTimeout
            mainHandler.postDelayed(stopTimeout, STOP_RESULT_TIMEOUT_MS)
        }
    }

    private fun appendCallback(entry: String) {
        _callbackSequence.update { (it + entry).takeLast(12) }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val tts = diagnosticTts ?: return
            tts.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .build()
            )
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    val localeTag = utteranceId ?: return
                    updateTtsLocaleResult(localeTag) { it.copy(lastSynthesisStatus = "Speaking offline...", lastErrorCode = null) }
                }

                override fun onDone(utteranceId: String?) {
                    abandonAudioFocus()
                    val localeTag = utteranceId ?: return
                    updateTtsLocaleResult(localeTag) { it.copy(lastSynthesisStatus = "Completed offline synthesis", lastErrorCode = null) }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    abandonAudioFocus()
                    val localeTag = utteranceId ?: return
                    updateTtsLocaleResult(localeTag) { it.copy(lastSynthesisStatus = "TTS synthesis failed") }
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    abandonAudioFocus()
                    val localeTag = utteranceId ?: return
                    updateTtsLocaleResult(localeTag) {
                        it.copy(
                            lastSynthesisStatus = "TTS error code=$errorCode",
                            lastErrorCode = errorCode
                        )
                    }
                }
            })
            _isTtsReady.value = true
            refreshTtsVoices()
        } else {
            _isTtsReady.value = false
        }
    }

    override fun refreshTtsVoices() {
        val tts = diagnosticTts ?: return
        if (!_isTtsReady.value) return

        val voices = try {
            tts.voices.orEmpty()
        } catch (_: Exception) {
            emptySet()
        }.map { voice ->
            val notInstalled = voice.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true
            TtsVoiceInfo(
                name = voice.name,
                localeTag = voice.locale.toLanguageTag(),
                requiresNetwork = voice.isNetworkConnectionRequired,
                isInstalled = !notInstalled,
                quality = voice.quality,
                latency = voice.latency
            )
        }.sortedWith(compareBy({ it.localeTag }, { it.requiresNetwork }, { it.name }))

        _installedTtsVoices.value = voices

        val updatedLocaleMap = DIAGNOSTIC_LOCALES.mapValues { (tag, label) ->
            val locale = Locale.forLanguageTag(tag)
            val availCode = try {
                tts.isLanguageAvailable(locale)
            } catch (_: Exception) {
                TextToSpeech.LANG_NOT_SUPPORTED
            }
            val matchingOffline = findBestOfflineVoice(voices, locale)
            val previous = _ttsLocaleResults.value[tag]
            TtsLocaleTestResult(
                localeTag = tag,
                displayName = label,
                languageAvailabilityCode = availCode,
                languageAvailabilityLabel = SpeechErrorMapper.describeTtsLanguageStatus(availCode),
                offlineVoiceAvailable = matchingOffline != null && availCode >= TextToSpeech.LANG_AVAILABLE,
                selectedVoiceName = matchingOffline?.name,
                lastSynthesisStatus = previous?.lastSynthesisStatus ?: "Not tested",
                lastErrorCode = previous?.lastErrorCode
            )
        }
        _ttsLocaleResults.value = updatedLocaleMap
    }

    private fun findBestOfflineVoice(voices: List<TtsVoiceInfo>, targetLocale: Locale): TtsVoiceInfo? {
        return OfflineVoiceSelector.selectBestOfflineVoice(voices, targetLocale.toLanguageTag())
    }

    override fun testOfflineTtsSynthesis(localeTag: String, customText: String?) {
        val tts = diagnosticTts
        if (tts == null || !_isTtsReady.value) {
            updateTtsLocaleResult(localeTag) { it.copy(lastSynthesisStatus = "TTS engine not initialized") }
            return
        }

        refreshTtsVoices()
        val locale = Locale.forLanguageTag(localeTag)
        val availCode = tts.isLanguageAvailable(locale)
        val supportedLocale = SupportedTtsLocale.fromTag(localeTag)
        val availability = OfflineVoiceSelector.evaluateAvailability(
            voices = _installedTtsVoices.value,
            locale = supportedLocale,
            isLanguageAvailableInEngine = availCode >= TextToSpeech.LANG_AVAILABLE
        )

        if (!availability.hasInstalledOfflineVoice) {
            updateTtsLocaleResult(localeTag) {
                it.copy(
                    languageAvailabilityCode = availCode,
                    languageAvailabilityLabel = SpeechErrorMapper.describeTtsLanguageStatus(availCode),
                    offlineVoiceAvailable = false,
                    lastSynthesisStatus = "Blocked: ${availability.missingReason} (no online fallback)"
                )
            }
            return
        }

        val offlineVoiceObj = availability.selectedVoiceName?.let { name ->
            tts.voices?.firstOrNull { it.name == name && !it.isNetworkConnectionRequired }
        }

        if (offlineVoiceObj == null) {
            updateTtsLocaleResult(localeTag) {
                it.copy(
                    offlineVoiceAvailable = false,
                    lastSynthesisStatus = "Blocked: No installed non-network voice for $localeTag (online fallback disabled)"
                )
            }
            return
        }

        if (!requestAudioFocus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)) {
            updateTtsLocaleResult(localeTag) {
                it.copy(lastSynthesisStatus = "Audio focus denied for TTS playback")
            }
            return
        }

        val prefs = ttsPreferencesRepository.preferences.value.normalized()
        tts.setSpeechRate(prefs.speechRate)
        tts.setPitch(prefs.pitch)
        tts.voice = offlineVoiceObj
        @Suppress("DEPRECATION")
        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS, "false")
        }
        val phrase = customText?.takeIf { it.isNotBlank() }
            ?: TEST_PHRASES[localeTag]
            ?: "Offline speech test."
        val speakResult = tts.speak(phrase, TextToSpeech.QUEUE_FLUSH, params, localeTag)
        if (speakResult == TextToSpeech.ERROR) {
            abandonAudioFocus()
            updateTtsLocaleResult(localeTag) {
                it.copy(
                    selectedVoiceName = offlineVoiceObj.name,
                    lastSynthesisStatus = "TextToSpeech.speak returned ERROR",
                    lastErrorCode = TextToSpeech.ERROR
                )
            }
        } else {
            updateTtsLocaleResult(localeTag) {
                it.copy(
                    offlineVoiceAvailable = true,
                    selectedVoiceName = offlineVoiceObj.name,
                    lastSynthesisStatus = "Queued offline voice: ${offlineVoiceObj.name} (rate=${prefs.speechRate}, pitch=${prefs.pitch})"
                )
            }
        }
    }

    override fun stopTts() {
        diagnosticTts?.stop()
        abandonAudioFocus()
    }

    override fun release() {
        mainHandler.post {
            activeSupportTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            activeSupportTimeoutRunnable = null
            activeStopTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            activeStopTimeoutRunnable = null
            try {
                activeSpeechRecognizer?.destroy()
            } catch (_: Exception) {
            }
            activeSpeechRecognizer = null
            _isListeningOffline.value = false
            _activeListeningLocale.value = null
            abandonAudioFocus()
        }
        stopTts()
        diagnosticTts?.shutdown()
        diagnosticTts = null
        _isTtsReady.value = false
    }

    private fun updateTtsLocaleResult(
        localeTag: String,
        transform: (TtsLocaleTestResult) -> TtsLocaleTestResult
    ) {
        _ttsLocaleResults.update { current ->
            val existing = current[localeTag] ?: TtsLocaleTestResult(
                localeTag = localeTag,
                displayName = DIAGNOSTIC_LOCALES[localeTag] ?: localeTag
            )
            current + (localeTag to transform(existing))
        }
    }

    private fun requestAudioFocus(focusGain: Int): Boolean {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val request = AudioFocusRequest.Builder(focusGain)
            .setAudioAttributes(attrs)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener {}
            .build()
        val res = audioManager.requestAudioFocus(request)
        return if (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            activeFocusRequest = request
            true
        } else {
            false
        }
    }

    private fun abandonAudioFocus() {
        activeFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        activeFocusRequest = null
    }

    private fun isBluetoothDeviceType(type: Int): Boolean {
        return type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_HEADSET)
    }

    private fun describeAudioDeviceType(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "BT SCO"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "BT A2DP"
        AudioDeviceInfo.TYPE_BLE_HEADSET -> "BLE Headset"
        else -> "Type $type"
    }
}
