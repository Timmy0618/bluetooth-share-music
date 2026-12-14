package com.soundlink.app.transport

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import javax.net.SocketFactory

/**
 * Manages Android LocalOnlyHotspot (Host side, offline Wi-Fi without cellular data)
 * and WifiNetworkSpecifier (Guest side, auto-joining Host's hotspot after scanning QR code).
 */
class LocalHotspotHelper(context: Context) : HotspotPort {

    companion object {
        private const val TAG = "LocalHotspotHelper"
    }

    private val appContext = context.applicationContext
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private var hotspotReservation: WifiManager.LocalOnlyHotspotReservation? = null
    private var activeNetworkCallback: ConnectivityManager.NetworkCallback? = null

    @SuppressLint("MissingPermission")
    override fun startLocalHotspot(
        onStarted: (ssid: String, passphrase: String) -> Unit,
        onError: (String) -> Unit
    ) {
        stopLocalHotspot()
        try {
            wifiManager.startLocalOnlyHotspot(object : WifiManager.LocalOnlyHotspotCallback() {
                override fun onStarted(reservation: WifiManager.LocalOnlyHotspotReservation) {
                    hotspotReservation = reservation
                    val (ssid, pass) = extractCredentials(reservation)
                    if (ssid != null && pass != null) {
                        Log.i(TAG, "LocalOnlyHotspot started: $ssid")
                        onStarted(ssid, pass)
                    } else {
                        onError("無法取得本地熱點帳號密碼")
                    }
                }

                override fun onStopped() {
                    hotspotReservation = null
                }

                override fun onFailed(reason: Int) {
                    hotspotReservation = null
                    onError("啟動本地熱點失敗 (錯誤碼 $reason)，請確認 Wi-Fi 與定位權限已開啟")
                }
            }, Handler(Looper.getMainLooper()))
        } catch (e: Exception) {
            onError("啟動本地熱點失敗：${e.localizedMessage}")
        }
    }

    @Suppress("DEPRECATION")
    private fun extractCredentials(reservation: WifiManager.LocalOnlyHotspotReservation): Pair<String?, String?> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val config = reservation.softApConfiguration
            val ssid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                config.wifiSsid?.bytes?.toString(Charsets.UTF_8)
            } else {
                config.ssid
            }
            ssid to config.passphrase
        } else {
            val config = reservation.wifiConfiguration
            config?.SSID to config?.preSharedKey
        }
    }

    override fun stopLocalHotspot() {
        try {
            hotspotReservation?.close()
        } catch (_: Exception) {
        }
        hotspotReservation = null
    }

    override fun joinHotspotWifi(
        ssid: String,
        passphrase: String,
        onConnected: (SocketFactory) -> Unit,
        onFailed: (String) -> Unit
    ) {
        releaseJoinedNetwork()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            onFailed("Android 8 / 9 不支援自動切換熱點，請手動連上 Wi-Fi「$ssid」（密碼：$passphrase）後重試，或改用同 Wi-Fi / Wi-Fi Direct")
            return
        }
        try {
            val specifier = WifiNetworkSpecifier.Builder()
                .setSsid(ssid)
                .setWpa2Passphrase(passphrase)
                .build()

            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(specifier)
                .build()

            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    Log.i(TAG, "Joined local hotspot Wi-Fi: $ssid")
                    onConnected(network.socketFactory)
                }

                override fun onUnavailable() {
                    onFailed("無法連上對方的本地熱點（使用者取消或訊號逾時）")
                }
            }
            activeNetworkCallback = callback
            connectivityManager.requestNetwork(request, callback, 20_000)
        } catch (e: Exception) {
            onFailed("切換至熱點失敗：${e.localizedMessage}")
        }
    }

    fun releaseJoinedNetwork() {
        activeNetworkCallback?.let {
            try {
                connectivityManager.unregisterNetworkCallback(it)
            } catch (_: Exception) {
            }
        }
        activeNetworkCallback = null
    }

    override fun releaseAll() {
        stopLocalHotspot()
        releaseJoinedNetwork()
    }
}
