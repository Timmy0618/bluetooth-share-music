package com.soundlink.app.transport

import android.content.Context
import android.util.Log
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import com.soundlink.app.model.DiscoveredPeer
import com.soundlink.app.model.PendingConnection
import com.soundlink.app.model.TransportMode
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream

class NearbyTransport(
    context: Context,
    private val listener: TransportListener
) : PeerTransport {

    companion object {
        private const val TAG = "NearbyTransport"
        private const val SERVICE_ID = "com.soundlink.app.NEARBY_AUDIO_V1"
        // 32KB avoids >1s bufferbloat over Bluetooth RFCOMM while still absorbing Wi-Fi Direct bursts
        private const val PIPE_BUFFER_SIZE = 32768

        fun isGmsAvailable(context: Context): Boolean {
            return try {
                GoogleApiAvailability.getInstance()
                    .isGooglePlayServicesAvailable(context.applicationContext) == ConnectionResult.SUCCESS
            } catch (_: Throwable) {
                false
            }
        }
    }

    override val mode: TransportMode = TransportMode.NEARBY

    private val appContext = context.applicationContext
    private val client: ConnectionsClient? by lazy {
        if (isGmsAvailable(appContext)) {
            try {
                Nearby.getConnectionsClient(appContext)
            } catch (e: Throwable) {
                Log.w(TAG, "Failed to initialize Nearby ConnectionsClient", e)
                null
            }
        } else {
            null
        }
    }
    private var connectedEndpointId: String? = null
    private var pendingPeerNames = mutableMapOf<String, String>()
    private var audioSendOutputStream: PipedOutputStream? = null

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            when (payload.type) {
                Payload.Type.BYTES -> {
                    val bytes = payload.asBytes() ?: return
                    listener.onControlReceived(String(bytes, Charsets.UTF_8))
                }
                Payload.Type.STREAM -> {
                    val stream = payload.asStream()?.asInputStream() ?: return
                    listener.onAudioStreamReceived(stream)
                }
            }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
            // Stream payloads continuously transfer until closed by sender.
        }
    }

    private val connectionLifecycleCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            pendingPeerNames[endpointId] = info.endpointName
            listener.onConnectionInitiated(
                PendingConnection(
                    endpointId = endpointId,
                    peerName = info.endpointName,
                    authDigits = info.authenticationDigits
                )
            )
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            when (result.status.statusCode) {
                ConnectionsStatusCodes.STATUS_OK -> {
                    connectedEndpointId = endpointId
                    stopDiscoveryAndAdvertising()
                    val name = pendingPeerNames[endpointId] ?: "Nearby 裝置"
                    listener.onConnected(endpointId, name, TransportMode.NEARBY)
                }
                ConnectionsStatusCodes.STATUS_CONNECTION_REJECTED -> {
                    pendingPeerNames.remove(endpointId)
                    listener.onError("對方拒絕了連線請求")
                    listener.onDisconnected("對方拒絕了連線請求")
                }
                else -> {
                    pendingPeerNames.remove(endpointId)
                    val codeName = ConnectionsStatusCodes.getStatusCodeString(result.status.statusCode)
                    listener.onError("Nearby 連線失敗：$codeName (${result.status.statusCode})")
                    listener.onDisconnected("Nearby 連線失敗：$codeName")
                }
            }
        }

        override fun onDisconnected(endpointId: String) {
            if (connectedEndpointId == endpointId) {
                closeAudioSendStream()
                connectedEndpointId = null
                listener.onDisconnected("Nearby 連線已中斷")
            }
        }
    }

    private val endpointDiscoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            listener.onPeerFound(
                DiscoveredPeer(
                    id = endpointId,
                    name = info.endpointName,
                    mode = TransportMode.NEARBY
                )
            )
        }

        override fun onEndpointLost(endpointId: String) {
            listener.onPeerLost(endpointId)
        }
    }

    override fun startDiscoveryAndAdvertising(deviceName: String) {
        val nearbyClient = client
        if (nearbyClient == null) {
            listener.onError("此裝置未安裝 Google Play 服務（GMS），無法使用 Google Nearby，請改用 QR Code、區域網或 Wi-Fi 直連")
            listener.onDisconnected("裝置不支援 Google Nearby")
            return
        }
        val advOptions = AdvertisingOptions.Builder()
            .setStrategy(Strategy.P2P_POINT_TO_POINT)
            .build()
        val discOptions = DiscoveryOptions.Builder()
            .setStrategy(Strategy.P2P_POINT_TO_POINT)
            .build()

        nearbyClient.startAdvertising(deviceName, SERVICE_ID, connectionLifecycleCallback, advOptions)
            .addOnFailureListener { e ->
                Log.w(TAG, "startAdvertising failed", e)
                listener.onError("無法啟動近場廣播：${e.localizedMessage ?: "模擬器不支援 Nearby"}")
            }

        nearbyClient.startDiscovery(SERVICE_ID, endpointDiscoveryCallback, discOptions)
            .addOnFailureListener { e ->
                Log.w(TAG, "startDiscovery failed", e)
                listener.onError("無法啟動近場掃描：${e.localizedMessage ?: "請改用區域網模式測試"}")
            }
    }

    override fun stopDiscoveryAndAdvertising() {
        client?.stopAdvertising()
        client?.stopDiscovery()
    }

    override fun connectToPeer(peerId: String, localDeviceName: String) {
        val nearbyClient = client
        if (nearbyClient == null) {
            listener.onError("此裝置未安裝 Google Play 服務（GMS），無法使用 Google Nearby")
            listener.onDisconnected("裝置不支援 Google Nearby")
            return
        }
        // Stop discovery & advertising before requesting connection to avoid BLE/Wi-Fi radio contention
        stopDiscoveryAndAdvertising()
        nearbyClient.requestConnection(localDeviceName, peerId, connectionLifecycleCallback)
            .addOnFailureListener { e ->
                Log.w(TAG, "requestConnection failed", e)
                listener.onError("發起連線失敗：${e.localizedMessage ?: "請確認兩台手機皆已開啟藍牙與定位"}")
                listener.onDisconnected("發起連線失敗")
            }
    }

    override fun acceptConnection(endpointId: String) {
        client?.acceptConnection(endpointId, payloadCallback)
            ?.addOnFailureListener { e ->
                listener.onError("接受連線失敗：${e.localizedMessage}")
            }
    }

    override fun rejectConnection(endpointId: String) {
        client?.rejectConnection(endpointId)
    }

    override fun disconnect() {
        closeAudioSendStream()
        connectedEndpointId?.let { client?.disconnectFromEndpoint(it) }
        connectedEndpointId = null
        stopDiscoveryAndAdvertising()
    }

    override fun sendControl(json: String) {
        val endpoint = connectedEndpointId ?: return
        val payload = Payload.fromBytes(json.toByteArray(Charsets.UTF_8))
        client?.sendPayload(endpoint, payload)
    }

    override fun openAudioSendStream(): OutputStream? {
        val nearbyClient = client ?: return null
        val endpoint = connectedEndpointId ?: return null
        closeAudioSendStream()
        return try {
            val pipedIn = PipedInputStream(PIPE_BUFFER_SIZE)
            // Pipe writes don't wake a blocked reader (it polls at 1s); flush() does.
            val pipedOut = object : PipedOutputStream(pipedIn) {
                override fun write(b: ByteArray, off: Int, len: Int) {
                    super.write(b, off, len)
                    flush()
                }
            }
            audioSendOutputStream = pipedOut
            nearbyClient.sendPayload(endpoint, Payload.fromStream(pipedIn))
            pipedOut
        } catch (e: Exception) {
            Log.e(TAG, "Failed to open Nearby audio stream", e)
            null
        }
    }

    override fun closeAudioSendStream() {
        try {
            audioSendOutputStream?.close()
        } catch (_: Exception) {
        }
        audioSendOutputStream = null
    }
}
