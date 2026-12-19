package com.example.blindassistcompanion.data.camera

import android.content.Context
import android.graphics.BitmapFactory
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import com.example.blindassistcompanion.domain.model.CameraConnectionState
import com.example.blindassistcompanion.domain.model.CameraFrame
import com.example.blindassistcompanion.domain.model.CameraSourceType
import com.example.blindassistcompanion.domain.repository.CameraSource
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Local Wi-Fi HTTP CameraSource for DFRobot ESP32-S3 AI Camera (DFR1154 v1.1 + OV3660).
 * Discovers "neuroedge-cam" automatically via mDNS (NsdManager) or SoftAP gateway (192.168.4.1),
 * captures JPEG stills with measured latency, and cleanly reports Disconnected/Error when absent
 * so CameraRepositoryImpl seamlessly falls back to PhoneCameraSource.
 */
@Singleton
class Esp32HttpCameraSource @Inject constructor(
    @ApplicationContext private val context: Context
) : CameraSource {

    companion object {
        private const val TAG = "NeuroEdgeEsp32Cam"
        private const val SERVICE_TYPE = "_http._tcp."
        private const val SERVICE_PREFIX = "neuroedge-cam"
        private const val SOFT_AP_BASE_URL = "http://192.168.4.1"
    }

    override val sourceType: CameraSourceType = CameraSourceType.ESP32_WIFI

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(2_500L, TimeUnit.MILLISECONDS)
        .readTimeout(4_000L, TimeUnit.MILLISECONDS)
        .build()

    private val _connectionState = MutableStateFlow<CameraConnectionState>(CameraConnectionState.Disconnected)
    override val connectionState: StateFlow<CameraConnectionState> = _connectionState.asStateFlow()

    private val _latestFrame = MutableStateFlow<CameraFrame?>(null)
    override val latestFrame: StateFlow<CameraFrame?> = _latestFrame.asStateFlow()

    private val _measuredFps = MutableStateFlow<Float?>(null)
    override val measuredFps: StateFlow<Float?> = _measuredFps.asStateFlow()

    private val _measuredLatencyMs = MutableStateFlow<Long?>(null)
    override val measuredLatencyMs: StateFlow<Long?> = _measuredLatencyMs.asStateFlow()

    @Volatile
    private var resolvedBaseUrl: String? = null

    override suspend fun connect(): Result<Unit> = withContext(Dispatchers.IO) {
        _connectionState.value = CameraConnectionState.Connecting
        val discovered = discoverEsp32BaseUrl()
        val candidates = listOfNotNull(discovered, resolvedBaseUrl, SOFT_AP_BASE_URL).distinct()

        for (baseUrl in candidates) {
            val ok = runCatching {
                val req = Request.Builder().url("$baseUrl/health").get().build()
                client.newCall(req).execute().use { resp -> resp.isSuccessful }
            }.getOrDefault(false)
            if (ok) {
                resolvedBaseUrl = baseUrl
                _connectionState.value = CameraConnectionState.Connected
                Log.d(TAG, "Connected to ESP32-S3 DFR1154 at $baseUrl")
                return@withContext Result.success(Unit)
            }
        }

        val errMsg = "ESP32-S3 AI Camera (neuroedge-cam) not reachable on local Wi-Fi."
        _connectionState.value = CameraConnectionState.Error(errMsg)
        Result.failure(IllegalStateException(errMsg))
    }

    override suspend fun disconnect(): Result<Unit> {
        _connectionState.value = CameraConnectionState.Disconnected
        _measuredFps.value = null
        _measuredLatencyMs.value = null
        return Result.success(Unit)
    }

    override suspend fun captureFrame(): Result<CameraFrame> = fetchJpegFrame(highRes = false)

    override suspend fun captureHighResStill(): Result<CameraFrame> = fetchJpegFrame(highRes = true)

    private suspend fun fetchJpegFrame(highRes: Boolean): Result<CameraFrame> = withContext(Dispatchers.IO) {
        if (_connectionState.value !is CameraConnectionState.Connected || resolvedBaseUrl == null) {
            val reconn = connect()
            if (reconn.isFailure) {
                return@withContext Result.failure(reconn.exceptionOrNull() ?: IllegalStateException("ESP32 camera disconnected."))
            }
        }
        val baseUrl = resolvedBaseUrl ?: return@withContext Result.failure(IllegalStateException("ESP32 base URL unavailable."))
        val endpoint = if (highRes) "$baseUrl/capture?still=1" else "$baseUrl/capture"

        return@withContext try {
            val reqStartNs = System.nanoTime()
            val req = Request.Builder().url(endpoint).get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("ESP32 HTTP ${resp.code}")
                }
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                if (bytes.isEmpty()) {
                    throw IllegalStateException("Empty JPEG payload from ESP32")
                }
                val nowMs = System.currentTimeMillis()
                val latencyMs = ((System.nanoTime() - reqStartNs) / 1_000_000L).coerceAtLeast(1L)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                val w = bounds.outWidth.coerceAtLeast(1)
                val h = bounds.outHeight.coerceAtLeast(1)

                val frame = CameraFrame(
                    imageBytes = bytes,
                    width = w,
                    height = h,
                    capturedAtEpochMs = nowMs - (latencyMs / 2L),
                    receivedAtEpochMs = nowMs,
                    sourceType = CameraSourceType.ESP32_WIFI,
                    isTestSample = false
                )
                _latestFrame.value = frame
                _measuredLatencyMs.value = latencyMs
                Result.success(frame)
            }
        } catch (t: Throwable) {
            _connectionState.value = CameraConnectionState.Error(t.localizedMessage ?: "ESP32 connection lost.")
            Result.failure(t)
        }
    }

    private suspend fun discoverEsp32BaseUrl(): String? = withTimeoutOrNull(1_800L) {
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
