package com.example.blindassistcompanion.data.camera

import android.content.Context
import android.graphics.BitmapFactory
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.model.CameraFrame
import com.example.blindassistcompanion.domain.model.CameraQualityProfile
import com.example.blindassistcompanion.domain.model.CameraSourceType
import com.example.blindassistcompanion.domain.model.Esp32LifecycleState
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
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
        .connectTimeout(2_500L, TimeUnit.MILLISECONDS)
        .readTimeout(4_500L, TimeUnit.MILLISECONDS)
        .build()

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

    @Volatile
    private var resolvedBaseUrl: String? = prefs.getString(KEY_LAST_URL, null)
    @Volatile
    private var lastFrameSeq: Long = -1L
    private var heartbeatJob: Job? = null

    private fun currentToken(): String = prefs.getString(KEY_AUTH_TOKEN, DEFAULT_TOKEN) ?: DEFAULT_TOKEN

    private fun clientForWifi(): OkHttpClient {
        val net = wifiConnector.boundWifiNetwork.value ?: return baseClient
        return baseClient.newBuilder()
            .socketFactory(net.socketFactory)
            .build()
    }

    override suspend fun connect(): Result<Unit> = withContext(Dispatchers.IO) {
        _connectionState.value = CameraConnectionState.Connecting
        _lifecycleState.value = Esp32LifecycleState.CONNECTING

        val discovered = discoverEsp32BaseUrl()
        val candidates = listOfNotNull(discovered, resolvedBaseUrl, SOFT_AP_BASE_URL).distinct()
        val client = clientForWifi()

        for (baseUrl in candidates) {
            val healthOk = runCatching {
                val req = Request.Builder().url("$baseUrl/health").get().build()
                client.newCall(req).execute().use { it.isSuccessful }
            }.getOrDefault(false)

            if (healthOk) {
                _lifecycleState.value = Esp32LifecycleState.INITIALIZING
                val startedOk = runCatching {
                    val startReq = Request.Builder()
                        .url("$baseUrl/camera/start?profile=${CameraQualityProfile.BALANCED.wireName}")
                        .addHeader(HEADER_TOKEN, currentToken())
                        .post(ByteArray(0).toRequestBody(null))
                        .build()
                    client.newCall(startReq).execute().use { resp ->
                        if (resp.isSuccessful) {
                            parseAndApplyStatus(resp.body?.string())
                            true
                        } else {
                            false
                        }
                    }
                }.getOrDefault(false)

                if (startedOk) {
                    resolvedBaseUrl = baseUrl
                    prefs.edit().putString(KEY_LAST_URL, baseUrl).apply()
                    _connectionState.value = CameraConnectionState.Connected
                    if (_lifecycleState.value == Esp32LifecycleState.INITIALIZING) {
                        _lifecycleState.value = Esp32LifecycleState.READY
                    }
                    startHeartbeatLoop()
                    Log.d(TAG, "Connected & awakened ESP32-S3 DFR1154 at $baseUrl")
                    return@withContext Result.success(Unit)
                }
            }
        }

        val errMsg = "ESP32-S3 AI Camera (neuroedge-cam) not reachable on local Wi-Fi."
        _connectionState.value = CameraConnectionState.Error(errMsg)
        _lifecycleState.value = Esp32LifecycleState.DISCONNECTED
        Result.failure(IllegalStateException(errMsg))
    }

    override suspend fun disconnect(): Result<Unit> = withContext(Dispatchers.IO) {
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

    override suspend fun captureFrame(): Result<CameraFrame> =
        captureFrameForProfile(CameraQualityProfile.PERFORMANCE)

    override suspend fun captureHighResStill(): Result<CameraFrame> =
        captureFrameForProfile(CameraQualityProfile.READING)

    override suspend fun captureFrameForProfile(profile: CameraQualityProfile): Result<CameraFrame> =
        withContext(Dispatchers.IO) {
            if (_connectionState.value !is CameraConnectionState.Connected || resolvedBaseUrl == null) {
                val reconn = connect()
                if (reconn.isFailure) {
                    return@withContext Result.failure(
                        reconn.exceptionOrNull() ?: IllegalStateException("ESP32 camera disconnected.")
                    )
                }
            }
            val baseUrl = resolvedBaseUrl
                ?: return@withContext Result.failure(IllegalStateException("ESP32 base URL unavailable."))
            val endpoint = "$baseUrl/capture?profile=${profile.wireName}"

            return@withContext try {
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
                    if (camStateHdr == "LOW_LIGHT") {
                        _lifecycleState.value = Esp32LifecycleState.LOW_LIGHT
                    } else {
                        _lifecycleState.value = Esp32LifecycleState.READY
                    }

                    val nowMs = System.currentTimeMillis()
                    val latencyMs = ((System.nanoTime() - reqStartNs) / 1_000_000L).coerceAtLeast(1L)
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

                if (!alive) {
                    _connectionState.value = CameraConnectionState.Error("ESP32 heartbeat lost.")
                    _lifecycleState.value = Esp32LifecycleState.DISCONNECTED
                    break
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
