package com.example.blindassistcompanion.data.camera

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.model.CameraFrame
import com.example.blindassistcompanion.domain.model.CameraQualityProfile
import com.example.blindassistcompanion.domain.model.CameraSourceType
import com.example.blindassistcompanion.domain.model.Esp32LifecycleState
import com.example.blindassistcompanion.domain.performance.PipelineProfiler
import com.example.blindassistcompanion.domain.performance.PipelineStage
import com.example.blindassistcompanion.domain.performance.StandaloneDiagnosticLog
import com.example.blindassistcompanion.domain.repository.CameraSource
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Production local Wi-Fi HTTP CameraSource for DFRobot ESP32-S3 AI Camera (DFR1154 + OV3660).
 * Uses X-NeuroEdge-Token auth, adaptive resolution profiles, heartbeat supervision,
 * Wi-Fi socket binding (preserving cellular mobile data coexistence), and STANDBY power release.
 */
@Singleton
class Esp32HttpCameraSource @Inject constructor(
    @ApplicationContext private val context: Context,
    private val wifiConnector: Esp32WifiConnector
) : CameraSource {

    companion object {
        private const val TAG = "NeuroEdgeEsp32Cam"
        private const val PREFS_NAME = "neuroedge_esp32_prefs"
        private const val KEY_AUTH_TOKEN = "auth_token"
        private const val KEY_LAST_URL = "last_base_url"
        private const val DEFAULT_TOKEN = "NEURO-DFR1154-LOCAL"
        private const val HEADER_TOKEN = "X-NeuroEdge-Token"
        private const val SERVICE_TYPE = "_http._tcp."
        private const val SERVICE_PREFIX = "neuroedge-cam"
        private const val SOFT_AP_BASE_URL = "http://192.168.4.1"
        private const val HEARTBEAT_INTERVAL_MS = 12_000L
    }

    override val sourceType: CameraSourceType = CameraSourceType.ESP32_WIFI

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val baseClient: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(4, 30L, TimeUnit.SECONDS))
        .connectTimeout(2_800L, TimeUnit.MILLISECONDS)
        .readTimeout(5_000L, TimeUnit.MILLISECONDS)
        .build()

    private val captureMutex = Mutex()
    private val connectMutex = Mutex()
    private val hasShownConsentHint = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile
    private var cachedNetworkRef: Network? = null
    @Volatile
    private var cachedNetworkClient: OkHttpClient? = null
    @Volatile
    private var hasCompletedColdConnect: Boolean = false
    @Volatile
    private var mjpegStreamJob: Job? = null
    @Volatile
    private var activeMjpegCall: Call? = null
    @Volatile
    private var streamDesiredForMonitor: Boolean = false
    @Volatile
    private var latestStreamFrame: CameraFrame? = null

    private val _connectionState = MutableStateFlow<CameraConnectionState>(CameraConnectionState.Disconnected)
    override val connectionState: StateFlow<CameraConnectionState> = _connectionState.asStateFlow()

    private val _lifecycleState = MutableStateFlow(Esp32LifecycleState.DISCONNECTED)
    val lifecycleState: StateFlow<Esp32LifecycleState> = _lifecycleState.asStateFlow()

    private val _latestFrame = MutableStateFlow<CameraFrame?>(null)
    override val latestFrame: StateFlow<CameraFrame?> = _latestFrame.asStateFlow()

    private val _measuredFps = MutableStateFlow<Float?>(null)
    override val measuredFps: StateFlow<Float?> = _measuredFps.asStateFlow()

    private val _measuredLatencyMs = MutableStateFlow<Long?>(null)
    override val measuredLatencyMs: StateFlow<Long?> = _measuredLatencyMs.asStateFlow()

    private val _isUniqueTokenActive = MutableStateFlow(currentToken() != DEFAULT_TOKEN)
    val isUniqueTokenActive: StateFlow<Boolean> = _isUniqueTokenActive.asStateFlow()

    private val _consentPromptNotice = MutableStateFlow<String?>(null)
    val consentPromptNotice: StateFlow<String?> = _consentPromptNotice.asStateFlow()

    fun consumeConsentPromptNotice(): String? {
        val v = _consentPromptNotice.value
        _consentPromptNotice.value = null
        return v
    }

    @Volatile
    private var resolvedBaseUrl: String? = prefs.getString(KEY_LAST_URL, null)
    @Volatile
    private var lastFrameSeq: Long = -1L
    private var heartbeatJob: Job? = null

    private fun currentToken(): String = prefs.getString(KEY_AUTH_TOKEN, DEFAULT_TOKEN) ?: DEFAULT_TOKEN

    fun isPreviouslyPaired(): Boolean =
        resolvedBaseUrl != null || currentToken() != DEFAULT_TOKEN

    private fun clientForNetwork(net: Network?): OkHttpClient {
        if (net == null) return baseClient
        val existing = cachedNetworkClient
        if (existing != null && cachedNetworkRef == net) return existing
        val built = baseClient.newBuilder()
            .socketFactory(net.socketFactory)
            .build()
        cachedNetworkRef = net
        cachedNetworkClient = built
        return built
    }

    private fun clientForWifi(): OkHttpClient = clientForNetwork(wifiConnector.boundWifiNetwork.value)

    override suspend fun connect(): Result<Unit> = withContext(Dispatchers.IO) {
        connectMutex.withLock {
            if (_connectionState.value is CameraConnectionState.Connected && wifiConnector.isBoundToEsp32Ssid()) {
                return@withLock Result.success(Unit)
            }
            val connStartNs = PipelineProfiler.nowNs()
            val isCold = !hasCompletedColdConnect
            _connectionState.value = CameraConnectionState.Connecting
            _lifecycleState.value = Esp32LifecycleState.CONNECTING
            stopMjpegStreamInternal()

            if (!wifiConnector.isWifiEnabled()) {
                val errMsg = "Phone Wi-Fi is off. Turn on Wi-Fi to connect your glasses camera."
                StandaloneDiagnosticLog.log("ESP32", "Connect aborted: Wi-Fi radio disabled")
                _connectionState.value = CameraConnectionState.Error(errMsg)
                _lifecycleState.value = Esp32LifecycleState.DISCONNECTED
                return@withLock Result.failure(IllegalStateException(errMsg))
            }

            wifiConnector.registerCompanionWifiSuggestion()

            // Only probe direct socket without specifier if already bound to ESP32 AP or saved non-SoftAP LAN IP.
            if (wifiConnector.isBoundToEsp32Ssid()) {
                val fastCandidates = listOfNotNull(resolvedBaseUrl, SOFT_AP_BASE_URL).distinct()
                val fastUrl = tryConnectCandidates(fastCandidates, clientForWifi())
                if (fastUrl != null) {
                    recordConnectSuccess(connStartNs, isCold)
                    return@withLock Result.success(Unit)
                }
            } else {
                val passiveNet = wifiConnector.passiveWifiNetwork.value
                val savedLanUrl = resolvedBaseUrl?.takeIf { !it.startsWith("http://192.168.4.") }
                if (passiveNet != null && savedLanUrl != null) {
                    val lanUrl = tryConnectCandidates(listOf(savedLanUrl), clientForNetwork(passiveNet))
                    if (lanUrl != null) {
                        recordConnectSuccess(connStartNs, isCold)
                        return@withLock Result.success(Unit)
                    }
                }
            }

            val attemptStartNs = PipelineProfiler.nowNs()
            StandaloneDiagnosticLog.log("ESP32", "Requesting OS local Wi-Fi specifier for NeuroEdge-Cam")
            var boundNet = wifiConnector.requestAndAwaitLocalCameraWifi(
                timeoutMs = 18_000L,
                onWaitingForUserConsent = {
                    if (hasShownConsentHint.compareAndSet(false, true)) {
                        _consentPromptNotice.value =
                            "If a Connect to NeuroEdge-Cam popup appears on screen, tap Connect to link your glasses camera."
                    }
                }
            )
            if (boundNet == null && PipelineProfiler.elapsedMsSince(attemptStartNs) < 4_500L) {
                // Only retry immediately if OS scan aborted transiently right after Wi-Fi enable.
                delay(450L)
                boundNet = wifiConnector.requestAndAwaitLocalCameraWifi(timeoutMs = 15_000L)
            }
            if (boundNet != null) {
                val pairedUrl = tryConnectCandidates(listOf(SOFT_AP_BASE_URL), clientForNetwork(boundNet))
                if (pairedUrl != null) {
                    recordConnectSuccess(connStartNs, isCold)
                    return@withLock Result.success(Unit)
                }
            }

            val errMsg = "ESP32-S3 AI Camera (NeuroEdge-Cam) not reachable on local Wi-Fi."
            StandaloneDiagnosticLog.log("ESP32", "Connect failed after ${PipelineProfiler.elapsedMsSince(connStartNs)}ms")
            _connectionState.value = CameraConnectionState.Error(errMsg)
            _lifecycleState.value = Esp32LifecycleState.DISCONNECTED
            Result.failure(IllegalStateException(errMsg))
        }
    }

    private fun recordConnectSuccess(connStartNs: Long, isCold: Boolean) {
        val elapsedMs = PipelineProfiler.elapsedMsSince(connStartNs)
        PipelineProfiler.record(PipelineStage.ESP32_CONNECT, elapsedMs, isCold = isCold)
        if (isCold) {
            hasCompletedColdConnect = true
            PipelineProfiler.record(
                PipelineStage.APP_LAUNCH_TO_ESP32,
                PipelineProfiler.elapsedMsSinceProcessStart(),
                isCold = true
            )
        }
        Log.d("NeuroEdgeProf", "ESP32 connect completed in ${elapsedMs}ms (cold=$isCold)")
    }

    private fun tryConnectCandidates(candidates: List<String>, client: OkHttpClient): String? {
        for (baseUrl in candidates) {
            val healthOk = runCatching {
                val req = Request.Builder().url("$baseUrl/health").get().build()
                client.newCall(req).execute().use { it.isSuccessful }
            }.getOrDefault(false)

            if (healthOk) {
                _lifecycleState.value = Esp32LifecycleState.INITIALIZING
                var startCode = 0
                val startedOk = runCatching {
                    val startReq = Request.Builder()
                        .url("$baseUrl/camera/start?profile=${CameraQualityProfile.BALANCED.wireName}")
                        .addHeader(HEADER_TOKEN, currentToken())
                        .post(ByteArray(0).toRequestBody(null))
                        .build()
                    client.newCall(startReq).execute().use { resp ->
                        startCode = resp.code
                        if (resp.isSuccessful) {
                            parseAndApplyStatus(resp.body?.string())
                            true
                        } else {
                            false
                        }
                    }
                }.getOrDefault(false)

                if (startedOk) {
                    rotateToPerDeviceTokenIfDefault(baseUrl, client)
                    val frameVerified = verifyFreshAuthenticatedFrame(baseUrl, client)
                    if (!frameVerified) {
                        StandaloneDiagnosticLog.log("ESP32", "Fresh authenticated frame check failed at $baseUrl")
                        Log.w(TAG, "ESP32-S3 /start succeeded but fresh frame verification failed at $baseUrl")
                        continue
                    }
                    resolvedBaseUrl = baseUrl
                    prefs.edit().putString(KEY_LAST_URL, baseUrl).apply()
                    _connectionState.value = CameraConnectionState.Connected
                    if (_lifecycleState.value == Esp32LifecycleState.INITIALIZING) {
                        _lifecycleState.value = Esp32LifecycleState.READY
                    }
                    startHeartbeatLoop()
                    StandaloneDiagnosticLog.log("ESP32", "Connected & verified live frame at $baseUrl (uniqueAuth=${_isUniqueTokenActive.value})")
                    Log.d(
                        TAG,
                        "Connected & awakened ESP32-S3 DFR1154 at $baseUrl (uniqueAuth=${_isUniqueTokenActive.value})"
                    )
                    return baseUrl
                } else if (startCode == 401) {
                    StandaloneDiagnosticLog.log("ESP32", "Rejected auth token (401) at $baseUrl")
                    Log.w(TAG, "ESP32-S3 rejected auth token (401 Unauthorized) at $baseUrl")
                }
            }
        }
        return null
    }

    private fun verifyFreshAuthenticatedFrame(baseUrl: String, client: OkHttpClient): Boolean {
        return runCatching {
            val req = Request.Builder()
                .url("$baseUrl/capture?profile=${CameraQualityProfile.PERFORMANCE.wireName}")
                .addHeader(HEADER_TOKEN, currentToken())
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use false
                val bytes = resp.body?.bytes() ?: return@use false
                if (bytes.size < 120) return@use false
                val isJpeg = (bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xFF) == 0xD8
                if (!isJpeg) return@use false
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                bounds.outWidth > 0 && bounds.outHeight > 0
            }
        }.getOrDefault(false)
    }

    private fun rotateToPerDeviceTokenIfDefault(baseUrl: String, client: OkHttpClient) {
        val existing = currentToken()
        if (existing != DEFAULT_TOKEN) {
            _isUniqueTokenActive.value = true
            return
        }
        val randomBytes = ByteArray(16)
        java.security.SecureRandom().nextBytes(randomBytes)
        val hex = randomBytes.joinToString("") { "%02x".format(it) }.take(24)
        val generatedToken = "NEURO-DEV-$hex"
        runCatching {
            val pairReq = Request.Builder()
                .url("$baseUrl/pair?new_token=$generatedToken")
                .addHeader(HEADER_TOKEN, existing)
                .post(ByteArray(0).toRequestBody(null))
                .build()
            client.newCall(pairReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    prefs.edit().putString(KEY_AUTH_TOKEN, generatedToken).apply()
                    _isUniqueTokenActive.value = true
                    Log.d(TAG, "Paired ESP32-S3 with unique per-device credential (len=${generatedToken.length}).")
                }
            }
        }
    }

    fun isEsp32ApNearby(): Boolean = wifiConnector.isNeuroEdgeApVisible()

    suspend fun verifyUnauthorizedRejected(): Int? = withContext(Dispatchers.IO) {
        val baseUrl = resolvedBaseUrl ?: SOFT_AP_BASE_URL
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/status")
                .addHeader(HEADER_TOKEN, DEFAULT_TOKEN + "-INVALID-PROBE")
                .get()
                .build()
            clientForWifi().newCall(req).execute().use { it.code }
        }.getOrNull()
    }

    suspend fun fetchRawStatusJson(): String? = withContext(Dispatchers.IO) {
        val baseUrl = resolvedBaseUrl ?: return@withContext null
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/status")
                .addHeader(HEADER_TOKEN, currentToken())
                .get()
                .build()
            clientForWifi().newCall(req).execute().use { if (it.isSuccessful) it.body?.string() else null }
        }.getOrNull()
    }

    override suspend fun disconnect(): Result<Unit> = withContext(Dispatchers.IO) {
        streamDesiredForMonitor = false
        stopMjpegStreamInternal()
        heartbeatJob?.cancel()
        heartbeatJob = null
        val url = resolvedBaseUrl
        if (url != null) {
            runCatching {
                val req = Request.Builder()
                    .url("$url/camera/stop")
                    .addHeader(HEADER_TOKEN, currentToken())
                    .post(ByteArray(0).toRequestBody(null))
                    .build()
                clientForWifi().newCall(req).execute().close()
            }
        }
        _connectionState.value = CameraConnectionState.Disconnected
        _lifecycleState.value = Esp32LifecycleState.STANDBY
        _measuredFps.value = null
        _measuredLatencyMs.value = null
        Result.success(Unit)
    }

    fun setContinuousMonitorStreaming(enabled: Boolean) {
        streamDesiredForMonitor = enabled
        if (enabled) {
            ensureMjpegStreamRunning()
        } else {
            stopMjpegStreamInternal()
        }
    }

    private fun stopMjpegStreamInternal() {
        runCatching { activeMjpegCall?.cancel() }
        activeMjpegCall = null
        mjpegStreamJob?.cancel()
        mjpegStreamJob = null
    }

    private fun ensureMjpegStreamRunning() {
        if (!streamDesiredForMonitor || mjpegStreamJob?.isActive == true) return
        val baseUrl = resolvedBaseUrl ?: return
        if (_connectionState.value !is CameraConnectionState.Connected) return

        mjpegStreamJob = scope.launch {
            while (isActive && streamDesiredForMonitor && _connectionState.value is CameraConnectionState.Connected) {
                var streamCall: Call? = null
                try {
                    val streamClient = clientForWifi().newBuilder()
                        .readTimeout(0L, TimeUnit.MILLISECONDS)
                        .build()
                    val req = Request.Builder()
                        .url("$baseUrl/stream")
                        .addHeader(HEADER_TOKEN, currentToken())
                        .get()
                        .build()
                    streamCall = streamClient.newCall(req)
                    activeMjpegCall = streamCall
                    streamCall.execute().use { resp ->
                        if (!resp.isSuccessful) {
                            delay(300L)
                            return@use
                        }
                        val input = resp.body?.byteStream() ?: return@use
                        val buf = ByteArray(16 * 1024)
                        val frameAccum = ByteArrayOutputStream(32 * 1024)
                        var prevByte = -1
                        var inJpeg = false
                        var lastEmitNs = System.nanoTime()

                        while (isActive && streamDesiredForMonitor) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            for (i in 0 until n) {
                                val b = buf[i].toInt() and 0xFF
                                if (!inJpeg) {
                                    if (prevByte == 0xFF && b == 0xD8) {
                                        frameAccum.reset()
                                        frameAccum.write(0xFF)
                                        frameAccum.write(0xD8)
                                        inJpeg = true
                                    }
                                } else {
                                    frameAccum.write(b)
                                    if (prevByte == 0xFF && b == 0xD9) {
                                        val jpeg = frameAccum.toByteArray()
                                        inJpeg = false
                                        val nowMs = System.currentTimeMillis()
                                        val dtMs = ((System.nanoTime() - lastEmitNs) / 1_000_000L).coerceAtLeast(1L)
                                        lastEmitNs = System.nanoTime()
                                        val frame = CameraFrame(
                                            imageBytes = jpeg,
                                            width = CameraQualityProfile.PERFORMANCE.targetWidth,
                                            height = CameraQualityProfile.PERFORMANCE.targetHeight,
                                            capturedAtEpochMs = nowMs - 20L,
                                            receivedAtEpochMs = nowMs,
                                            sourceType = CameraSourceType.ESP32_WIFI,
                                            isTestSample = false,
                                            qualityProfile = CameraQualityProfile.PERFORMANCE
                                        )
                                        latestStreamFrame = frame
                                        _latestFrame.value = frame
                                        _measuredLatencyMs.value = dtMs
                                        _measuredFps.value = (1000f / dtMs.coerceAtLeast(16L).toFloat()).coerceAtMost(30f)
                                        PipelineProfiler.record(PipelineStage.IMAGE_TRANSFER, dtMs, isCold = false)
                                    } else if (frameAccum.size() > 512 * 1024) {
                                        inJpeg = false
                                        frameAccum.reset()
                                    }
                                }
                                prevByte = b
                            }
                        }
                    }
                } catch (_: Throwable) {
                    if (!streamDesiredForMonitor || !isActive) break
                    delay(200L)
                } finally {
                    if (activeMjpegCall == streamCall) activeMjpegCall = null
                }
            }
        }
    }

    suspend fun captureLatestMonitorFrame(): Result<CameraFrame> {
        val streamFrame = latestStreamFrame
        val now = System.currentTimeMillis()
        if (streamDesiredForMonitor && streamFrame != null && (now - streamFrame.receivedAtEpochMs) <= 1_200L) {
            ensureMjpegStreamRunning()
            return Result.success(streamFrame)
        }
        return captureFrameForProfile(CameraQualityProfile.PERFORMANCE)
    }

    override suspend fun captureFrame(): Result<CameraFrame> =
        captureFrameForProfile(CameraQualityProfile.PERFORMANCE)

    override suspend fun captureHighResStill(): Result<CameraFrame> =
        captureFrameForProfile(CameraQualityProfile.READING)

    override suspend fun captureFrameForProfile(profile: CameraQualityProfile): Result<CameraFrame> =
        withContext(Dispatchers.IO) {
            captureMutex.withLock {
                // Fast bounded stream check for continuous performance mode
                if (profile == CameraQualityProfile.PERFORMANCE && streamDesiredForMonitor) {
                    ensureMjpegStreamRunning()
                    val fresh = latestStreamFrame
                    if (fresh != null && (System.currentTimeMillis() - fresh.receivedAtEpochMs) <= 1_000L) {
                        return@withLock Result.success(fresh)
                    }
                }

                // Single-threaded ESP32 WebServer requires pausing active MJPEG stream cleanly before one-shot HTTP /capture
                val resumeStream = streamDesiredForMonitor
                if (activeMjpegCall != null || mjpegStreamJob?.isActive == true) {
                    stopMjpegStreamInternal()
                    delay(30L)
                }

                if (_connectionState.value !is CameraConnectionState.Connected || resolvedBaseUrl == null) {
                    val reconn = connect()
                    if (reconn.isFailure) {
                        return@withLock Result.failure(
                            reconn.exceptionOrNull() ?: IllegalStateException("ESP32 camera disconnected.")
                        )
                    }
                }
                val baseUrl = resolvedBaseUrl
                    ?: return@withLock Result.failure(IllegalStateException("ESP32 base URL unavailable."))
                val endpoint = "$baseUrl/capture?profile=${profile.wireName}"

                val res = try {
                    _lifecycleState.value = Esp32LifecycleState.CAPTURING
                    val reqStartNs = System.nanoTime()
                    val req = Request.Builder()
                        .url(endpoint)
                        .addHeader(HEADER_TOKEN, currentToken())
                        .get()
                        .build()

                    clientForWifi().newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            throw IllegalStateException("ESP32 HTTP ${resp.code}")
                        }
                        val bytes = resp.body?.bytes() ?: ByteArray(0)
                        if (bytes.isEmpty()) {
                            throw IllegalStateException("Empty JPEG payload from ESP32")
                        }
                        val frameSeq = resp.header("X-Frame-Seq")?.toLongOrNull()
                        if (frameSeq != null && frameSeq == lastFrameSeq && lastFrameSeq > 0L) {
                            throw IllegalStateException("Stale duplicate ESP32 frame sequence #$frameSeq")
                        }
                        if (frameSeq != null) lastFrameSeq = frameSeq

                        val camStateHdr = resp.header("X-Camera-State")
                        _lifecycleState.value = if (camStateHdr == "LOW_LIGHT") {
                            Esp32LifecycleState.LOW_LIGHT
                        } else {
                            Esp32LifecycleState.READY
                        }

                        val nowMs = System.currentTimeMillis()
                        val latencyMs = ((System.nanoTime() - reqStartNs) / 1_000_000L).coerceAtLeast(1L)
                        PipelineProfiler.record(PipelineStage.IMAGE_TRANSFER, latencyMs, isCold = false)
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                        val w = bounds.outWidth.coerceAtLeast(profile.targetWidth)
                        val h = bounds.outHeight.coerceAtLeast(profile.targetHeight)

                        val frame = CameraFrame(
                            imageBytes = bytes,
                            width = w,
                            height = h,
                            capturedAtEpochMs = nowMs - (latencyMs / 2L),
                            receivedAtEpochMs = nowMs,
                            sourceType = CameraSourceType.ESP32_WIFI,
                            isTestSample = false,
                            sequenceNumber = frameSeq,
                            qualityProfile = profile
                        )
                        _latestFrame.value = frame
                        _measuredLatencyMs.value = latencyMs
                        _measuredFps.value = (1000f / latencyMs.coerceAtLeast(16L).toFloat()).coerceAtMost(30f)
                        Result.success(frame)
                    }
                } catch (t: Throwable) {
                    heartbeatJob?.cancel()
                    heartbeatJob = null
                    _connectionState.value = CameraConnectionState.Error(t.localizedMessage ?: "ESP32 connection lost.")
                    _lifecycleState.value = Esp32LifecycleState.DISCONNECTED
                    Result.failure(t)
                }

                if (resumeStream && _connectionState.value is CameraConnectionState.Connected) {
                    ensureMjpegStreamRunning()
                }
                res
            }
        }

    suspend fun configureLowLight(enabled: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        val baseUrl = resolvedBaseUrl ?: return@withContext Result.failure(IllegalStateException("ESP32 disconnected"))
        return@withContext runCatching {
            val flag = if (enabled) "1" else "0"
            val req = Request.Builder()
                .url("$baseUrl/camera/config?low_light=$flag")
                .addHeader(HEADER_TOKEN, currentToken())
                .post(ByteArray(0).toRequestBody(null))
                .build()
            clientForWifi().newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("Config HTTP ${resp.code}")
                parseAndApplyStatus(resp.body?.string())
            }
        }
    }

    private fun startHeartbeatLoop() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            var consecutiveMisses = 0
            while (isActive && _connectionState.value is CameraConnectionState.Connected) {
                delay(HEARTBEAT_INTERVAL_MS)
                val url = resolvedBaseUrl ?: break
                val alive = runCatching {
                    val req = Request.Builder()
                        .url("$url/status")
                        .addHeader(HEADER_TOKEN, currentToken())
                        .get()
                        .build()
                    clientForWifi().newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            parseAndApplyStatus(resp.body?.string())
                            true
                        } else {
                            false
                        }
                    }
                }.getOrDefault(false)

                if (alive) {
                    consecutiveMisses = 0
                } else {
                    consecutiveMisses++
                    if (consecutiveMisses >= 3) {
                        StandaloneDiagnosticLog.log("ESP32", "Heartbeat lost after 3 misses")
                        _connectionState.value = CameraConnectionState.Error("ESP32 heartbeat lost.")
                        _lifecycleState.value = Esp32LifecycleState.DISCONNECTED
                        break
                    }
                }
            }
        }
    }

    private fun parseAndApplyStatus(jsonStr: String?) {
        if (jsonStr.isNullOrBlank()) return
        runCatching {
            val obj = JSONObject(jsonStr)
            val stateName = obj.optString("state", "READY")
            _lifecycleState.value = runCatching { Esp32LifecycleState.valueOf(stateName) }
                .getOrDefault(Esp32LifecycleState.READY)
        }
    }

    private suspend fun discoverEsp32BaseUrl(): String? = withTimeoutOrNull(1_600L) {
        suspendCancellableCoroutine { cont ->
            val nsd = runCatching { context.getSystemService(Context.NSD_SERVICE) as? NsdManager }.getOrNull()
            if (nsd == null) {
                if (cont.isActive) cont.resume(null)
                return@suspendCancellableCoroutine
            }
            var finished = false
            val listenerRef = java.util.concurrent.atomic.AtomicReference<NsdManager.DiscoveryListener?>()
            val discoveryListener = object : NsdManager.DiscoveryListener {
                override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
                    if (!finished && cont.isActive) {
                        finished = true
                        cont.resume(null)
                    }
                }
                override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
                override fun onDiscoveryStarted(serviceType: String?) {}
                override fun onDiscoveryStopped(serviceType: String?) {}
                override fun onServiceLost(serviceInfo: NsdServiceInfo?) {}
                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    if (finished || !serviceInfo.serviceName.startsWith(SERVICE_PREFIX, ignoreCase = true)) return
                    @Suppress("DEPRECATION")
                    nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(si: NsdServiceInfo?, errorCode: Int) {}
                        override fun onServiceResolved(resolved: NsdServiceInfo) {
                            @Suppress("DEPRECATION")
                            val host = resolved.host?.hostAddress ?: return
                            val url = "http://$host:${resolved.port}"
                            if (!finished && cont.isActive) {
                                finished = true
                                listenerRef.get()?.let { l -> runCatching { nsd.stopServiceDiscovery(l) } }
                                cont.resume(url)
                            }
                        }
                    })
                }
            }
            listenerRef.set(discoveryListener)
            runCatching { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener) }
                .onFailure {
                    if (!finished && cont.isActive) {
                        finished = true
                        cont.resume(null)
                    }
                }
            cont.invokeOnCancellation {
                runCatching { nsd.stopServiceDiscovery(discoveryListener) }
            }
        }
    }
}
