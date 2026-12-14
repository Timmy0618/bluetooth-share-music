package com.soundlink.app.transport

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import com.soundlink.app.model.DiscoveredPeer
import com.soundlink.app.model.TransportMode
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap

/**
 * Android NSD (mDNS / Bonjour) discovery for automatic zero-typing LAN / Hotspot peer discovery.
 */
class NsdDiscoveryManager(
    context: Context
) : NsdPort {
    companion object {
        private const val TAG = "NsdDiscoveryManager"
        private const val SERVICE_TYPE = "_soundlink._tcp."
    }

    private val nsdManager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var onPeerFoundCallback: ((DiscoveredPeer) -> Unit)? = null
    private var onPeerLostCallback: ((String) -> Unit)? = null
    private var registeredServiceName: String? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val serviceNameToPeerId = ConcurrentHashMap<String, String>()

    override fun start(
        deviceName: String,
        port: Int,
        onPeerFound: (DiscoveredPeer) -> Unit,
        onPeerLost: (String) -> Unit
    ) {
        stop()
        onPeerFoundCallback = onPeerFound
        onPeerLostCallback = onPeerLost
        registerService(deviceName, port)
        startDiscovery()
    }

    private fun registerService(deviceName: String, port: Int) {
        val info = NsdServiceInfo().apply {
            serviceName = deviceName.ifBlank { "SoundLink" }
            serviceType = SERVICE_TYPE
            setPort(port)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                registeredServiceName = serviceInfo.serviceName
                Log.i(TAG, "NSD registered: ${serviceInfo.serviceName}")
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "NSD registration failed: $errorCode")
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                registeredServiceName = null
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        registrationListener = listener
        try {
            nsdManager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            Log.w(TAG, "registerService error: ${e.message}")
        }
    }

    private fun startDiscovery() {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                Log.i(TAG, "NSD discovery started")
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceName == registeredServiceName) return
                resolveService(serviceInfo)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val peerId = serviceNameToPeerId.remove(serviceInfo.serviceName) ?: return
                onPeerLostCallback?.invoke(peerId)
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "NSD startDiscovery failed: $errorCode")
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        discoveryListener = listener
        try {
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            Log.w(TAG, "discoverServices error: ${e.message}")
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveService(serviceInfo: NsdServiceInfo) {
        try {
            nsdManager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    Log.w(TAG, "NSD resolve failed for ${info.serviceName}: $errorCode")
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    if (info.serviceName == registeredServiceName) return
                    val host = info.host
                    val ip = if (host is Inet4Address) host.hostAddress else host?.hostAddress
                    if (ip.isNullOrBlank()) return
                    // Our own service can resolve before onServiceRegistered tells us our name, so match by address
                    if (NetworkInterface.getByInetAddress(host) != null) return
                    val peerId = "$ip:${info.port}"
                    serviceNameToPeerId[info.serviceName] = peerId
                    onPeerFoundCallback?.invoke(
                        DiscoveredPeer(
                            id = peerId,
                            name = info.serviceName,
                            mode = TransportMode.LAN
                        )
                    )
                }
            })
        } catch (e: Exception) {
            Log.w(TAG, "resolveService error: ${e.message}")
        }
    }

    override fun stop() {
        onPeerFoundCallback = null
        onPeerLostCallback = null
        discoveryListener?.let {
            try {
                nsdManager.stopServiceDiscovery(it)
            } catch (_: Exception) {
            }
        }
        discoveryListener = null

        registrationListener?.let {
            try {
                nsdManager.unregisterService(it)
            } catch (_: Exception) {
            }
        }
        registrationListener = null
        registeredServiceName = null
        serviceNameToPeerId.clear()
    }
}
