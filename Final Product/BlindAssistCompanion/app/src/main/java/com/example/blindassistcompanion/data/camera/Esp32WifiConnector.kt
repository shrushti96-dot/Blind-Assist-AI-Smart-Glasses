package com.example.blindassistcompanion.data.camera

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.util.Log
import com.example.blindassistcompanion.domain.performance.StandaloneDiagnosticLog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Coordinates local Wi-Fi socket binding so ESP32-S3 camera traffic routes directly
 * over the local Wi-Fi Network without overriding Android's cellular mobile data route
 * for Sarvam STT and Google Maps.
 */
@Singleton
class Esp32WifiConnector @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val TAG = "NeuroEdgeEsp32Wifi"
        const val DEFAULT_SOFTAP_SSID = "NeuroEdge-Cam"
        const val DEFAULT_SOFTAP_PASS = "neuroedge123"
    }

    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val connectorScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val suggestionRegistered = AtomicBoolean(false)

    private val _boundWifiNetwork = MutableStateFlow<Network?>(null)
    val boundWifiNetwork: StateFlow<Network?> = _boundWifiNetwork.asStateFlow()

    private val _passiveWifiNetwork = MutableStateFlow<Network?>(null)
    val passiveWifiNetwork: StateFlow<Network?> = _passiveWifiNetwork.asStateFlow()

    private val _isSpecifierBound = MutableStateFlow(false)
    val isSpecifierBound: StateFlow<Boolean> = _isSpecifierBound.asStateFlow()

    private val _isCellularAvailable = MutableStateFlow(false)
    val isCellularAvailable: StateFlow<Boolean> = _isCellularAvailable.asStateFlow()

    private var wifiCallback: ConnectivityManager.NetworkCallback? = null
    private var specifierCallback: ConnectivityManager.NetworkCallback? = null
    private var cellularCallback: ConnectivityManager.NetworkCallback? = null

    init {
        startPassiveNetworkTracking()
    }

    private fun startPassiveNetworkTracking() {
        val manager = cm ?: return
        runCatching {
            val wifiReq = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()
            val wCb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    _passiveWifiNetwork.value = network
                    if (isNetworkEsp32Candidate(network)) {
                        _boundWifiNetwork.value = network
                        StandaloneDiagnosticLog.log("WIFI", "Passive Wi-Fi matched ESP32/no-internet candidate")
                        Log.d(TAG, "Local ESP32 Wi-Fi network available for socket binding.")
                    } else {
                        Log.d(TAG, "Passive internet Wi-Fi detected (not treating home Wi-Fi as ESP32 AP).")
                    }
                }

                override fun onLost(network: Network) {
                    if (_passiveWifiNetwork.value == network) {
                        _passiveWifiNetwork.value = null
                    }
                    if (!_isSpecifierBound.value && _boundWifiNetwork.value == network) {
                        _boundWifiNetwork.value = null
                    }
                }
            }
            manager.registerNetworkCallback(wifiReq, wCb)
            wifiCallback = wCb

            val cellReq = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            val cCb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    _isCellularAvailable.value = true
                }

                override fun onLost(network: Network) {
                    _isCellularAvailable.value = false
                }
            }
            manager.registerNetworkCallback(cellReq, cCb)
            cellularCallback = cCb
        }.onFailure { t ->
            Log.w(TAG, "Passive network callback unavailable: ${t.localizedMessage}")
        }
    }

    @Suppress("DEPRECATION")
    private fun isNetworkEsp32Candidate(network: Network): Boolean {
        val caps = runCatching { cm?.getNetworkCapabilities(network) }.getOrNull() ?: return false
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val info = caps.transportInfo as? WifiInfo
            val ssid = info?.ssid?.trim('"').orEmpty()
            if (ssid == DEFAULT_SOFTAP_SSID) return true
        }
        val wifiMgr = runCatching {
            context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        }.getOrNull()
        val currentSsid = runCatching { wifiMgr?.connectionInfo?.ssid?.trim('"') }.getOrNull()
        if (currentSsid == DEFAULT_SOFTAP_SSID) return true
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun isBoundToEsp32Ssid(): Boolean {
        if (_isSpecifierBound.value && _boundWifiNetwork.value != null) return true
        val net = _boundWifiNetwork.value ?: return false
        return isNetworkEsp32Candidate(net)
    }

    fun registerCompanionWifiSuggestion(
        ssid: String = DEFAULT_SOFTAP_SSID,
        passphrase: String = DEFAULT_SOFTAP_PASS
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        if (!suggestionRegistered.compareAndSet(false, true)) return
        runCatching {
            val wifiMgr = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                ?: return
            val suggestion = WifiNetworkSuggestion.Builder()
                .setSsid(ssid)
                .setWpa2Passphrase(passphrase)
                .apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        setIsAppInteractionRequired(false)
                    }
                }
                .build()
            val status = wifiMgr.addNetworkSuggestions(listOf(suggestion))
            StandaloneDiagnosticLog.log("WIFI", "Registered WifiNetworkSuggestion status=$status")
        }.onFailure { t ->
            Log.w(TAG, "addNetworkSuggestions skipped: ${t.localizedMessage}")
        }
    }

    /**
     * Initiates Android's standard OS-managed local Wi-Fi specifier request (no internet capability)
     * so mobile data stays active on the default network while ESP32 sockets use Wi-Fi.
     */
    fun requestLocalCameraWifi(
        ssid: String = DEFAULT_SOFTAP_SSID,
        passphrase: String = DEFAULT_SOFTAP_PASS
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val manager = cm ?: return
        releaseSpecifierRequest()
        runCatching {
            val specifier = WifiNetworkSpecifier.Builder()
                .setSsid(ssid)
                .setWpa2Passphrase(passphrase)
                .build()
            val req = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(specifier)
                .build()
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    _boundWifiNetwork.value = network
                    Log.d(TAG, "Paired ESP32 Wi-Fi network bound (mobile data remains untouched).")
                }

                override fun onUnavailable() {
                    Log.w(TAG, "ESP32 Wi-Fi specifier request unavailable or declined.")
                }

                override fun onLost(network: Network) {
                    if (_boundWifiNetwork.value == network) {
                        _boundWifiNetwork.value = null
                    }
                }
            }
            specifierCallback = cb
            manager.requestNetwork(req, cb)
        }.onFailure { t ->
            Log.w(TAG, "requestLocalCameraWifi failed: ${t.localizedMessage}")
        }
    }

    fun releaseSpecifierRequest() {
        val manager = cm ?: return
        specifierCallback?.let { cb ->
            runCatching { manager.unregisterNetworkCallback(cb) }
        }
        specifierCallback = null
        _isSpecifierBound.value = false
    }

    @Suppress("DEPRECATION")
    fun isWifiEnabled(): Boolean {
        val wifiMgr = runCatching {
            context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        }.getOrNull() ?: return false
        return wifiMgr.isWifiEnabled
    }

    @Suppress("DEPRECATION")
    fun isNeuroEdgeApVisible(ssid: String = DEFAULT_SOFTAP_SSID): Boolean {
        val wifiMgr = runCatching {
            context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        }.getOrNull() ?: return false
        if (!wifiMgr.isWifiEnabled) return false
        val currentSsid = runCatching { wifiMgr.connectionInfo?.ssid?.trim('"') }.getOrNull()
        if (currentSsid == ssid) return true
        val scans = runCatching { wifiMgr.scanResults }.getOrNull().orEmpty()
        return scans.any { result ->
            val found = result.SSID?.trim('"').orEmpty()
            found.equals(ssid, ignoreCase = false)
        }
    }

    suspend fun requestAndAwaitLocalCameraWifi(
        ssid: String = DEFAULT_SOFTAP_SSID,
        passphrase: String = DEFAULT_SOFTAP_PASS,
        timeoutMs: Long = 18_000L,
        onWaitingForUserConsent: (() -> Unit)? = null
    ): Network? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return _boundWifiNetwork.value
        val manager = cm ?: return null
        releaseSpecifierRequest()

        val consentHintJob = onWaitingForUserConsent?.let { cb ->
            connectorScope.launch {
                delay(4_800L)
                if (!_isSpecifierBound.value) {
                    cb.invoke()
                }
            }
        }

        val acquired = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                var localCb: ConnectivityManager.NetworkCallback? = null
                val callbackResult = runCatching {
                    val specifier = WifiNetworkSpecifier.Builder()
                        .setSsid(ssid)
                        .setWpa2Passphrase(passphrase)
                        .build()
                    val req = NetworkRequest.Builder()
                        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                        .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        .setNetworkSpecifier(specifier)
                        .build()
                    val cb = object : ConnectivityManager.NetworkCallback() {
                        override fun onAvailable(network: Network) {
                            _isSpecifierBound.value = true
                            _boundWifiNetwork.value = network
                            StandaloneDiagnosticLog.log("WIFI", "Specifier network bound cleanly")
                            Log.d(TAG, "Paired ESP32 Wi-Fi network bound (mobile data remains untouched).")
                            if (cont.isActive) cont.resume(network)
                        }

                        override fun onUnavailable() {
                            _isSpecifierBound.value = false
                            StandaloneDiagnosticLog.log("WIFI", "Specifier onUnavailable (user declined or AP absent)")
                            Log.w(TAG, "ESP32 Wi-Fi specifier request unavailable or declined.")
                            if (cont.isActive) cont.resume(null)
                        }

                        override fun onLost(network: Network) {
                            if (_boundWifiNetwork.value == network) {
                                _boundWifiNetwork.value = null
                                _isSpecifierBound.value = false
                                StandaloneDiagnosticLog.log("WIFI", "Specifier network lost")
                            }
                        }
                    }
                    localCb = cb
                    specifierCallback = cb
                    manager.requestNetwork(req, cb)
                }
                cont.invokeOnCancellation {
                    if (specifierCallback == localCb && _boundWifiNetwork.value == null) {
                        releaseSpecifierRequest()
                    }
                }
                if (callbackResult.isFailure && cont.isActive) {
                    cont.resume(null)
                }
            }
        }
        consentHintJob?.cancel()
        if (acquired == null) {
            _isSpecifierBound.value = false
            releaseSpecifierRequest()
        }
        return acquired
    }
}
