package com.example.blindassistcompanion.data.camera

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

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

    private val _boundWifiNetwork = MutableStateFlow<Network?>(null)
    val boundWifiNetwork: StateFlow<Network?> = _boundWifiNetwork.asStateFlow()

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
                    _boundWifiNetwork.value = network
                    Log.d(TAG, "Local Wi-Fi network available for ESP32 socket binding.")
                }

                override fun onLost(network: Network) {
                    if (_boundWifiNetwork.value == network) {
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
    }
}
