package com.soundlink.app.transport

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import android.util.Log
import com.soundlink.app.model.DiscoveredPeer
import com.soundlink.app.model.PendingConnection
import com.soundlink.app.model.TransportMode
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Native Android Wi-Fi Direct (WifiP2pManager) transport.
 * Forms a direct P2P Wi-Fi group without external Wi-Fi or Google Nearby,
 * then runs our low-latency framed TCP audio engine directly over the group socket.
 */
class WifiDirectTransport(
    private val context: Context,
    private val port: Int = LanTcpTransport.DEFAULT_PORT,
    private val listener: TransportListener
) : PeerTransport {

    companion object {
        private const val TAG = "WifiDirectTransport"
    }

    override val mode: TransportMode = TransportMode.WIFI_DIRECT

    private val appContext = context.applicationContext
    private val p2pManager = appContext.getSystemService(Context.WIFI_P2P_SERVICE) as WifiP2pManager
    private val channel: WifiP2pManager.Channel = p2pManager.initialize(appContext, Looper.getMainLooper(), null)

    private val receiverRegistered = AtomicBoolean(false)
    private val tcpStarted = AtomicBoolean(false)
    private var localDeviceName: String = "Android"

    private val lanTransport = LanTcpTransport(
        listenPort = port,
        listener = object : TransportListener {
            override fun onPeerFound(peer: DiscoveredPeer) = listener.onPeerFound(peer)
            override fun onPeerLost(peerId: String) = listener.onPeerLost(peerId)
            override fun onConnectionInitiated(pending: PendingConnection) = listener.onConnectionInitiated(pending)
            override fun onConnected(peerId: String, peerName: String, mode: TransportMode) {
                listener.onConnected(peerId, peerName, TransportMode.WIFI_DIRECT)
            }
            override fun onDisconnected(reason: String?) = listener.onDisconnected(reason)
            override fun onControlReceived(json: String) = listener.onControlReceived(json)
            override fun onAudioStreamReceived(inputStream: InputStream) = listener.onAudioStreamReceived(inputStream)
            override fun onError(message: String) = listener.onError(message)
        }
    )

    private val broadcastReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    p2pManager.requestPeers(channel) { peerList ->
                        peerList.deviceList.forEach { device ->
                            val addr = device.deviceAddress ?: return@forEach
                            val name = device.deviceName?.ifBlank { addr } ?: addr
                            listener.onPeerFound(
                                DiscoveredPeer(
                                    id = addr,
                                    name = name,
                                    mode = TransportMode.WIFI_DIRECT
                                )
                            )
                        }
                    }
                }
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    p2pManager.requestConnectionInfo(channel) { info ->
                        if (info != null && info.groupFormed) {
                            // Stop active Wi-Fi P2P scanning once group forms to save radio power & avoid jitter
                            p2pManager.stopPeerDiscovery(channel, null)
                            if (tcpStarted.compareAndSet(false, true)) {
                                if (info.isGroupOwner) {
                                    Log.i(TAG, "Wi-Fi Direct Group Owner ready, listening on $port")
                                    lanTransport.startDiscoveryAndAdvertising(localDeviceName)
                                } else {
                                    val ownerIp = info.groupOwnerAddress?.hostAddress
                                    if (!ownerIp.isNullOrBlank()) {
                                        Log.i(TAG, "Wi-Fi Direct Client connecting to $ownerIp:$port")
                                        lanTransport.connectToPeer("$ownerIp:$port", localDeviceName)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun startDiscoveryAndAdvertising(deviceName: String) {
        localDeviceName = deviceName
        tcpStarted.set(false)
        registerReceiverIfNeeded()

        p2pManager.discoverPeers(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                Log.i(TAG, "Wi-Fi Direct peer discovery started")
            }

            override fun onFailure(reasonCode: Int) {
                listener.onError("無法啟動 Wi-Fi Direct 掃描 (錯誤碼 $reasonCode)，請確認 Wi-Fi 與定位已開啟")
            }
        })
    }

    @SuppressLint("MissingPermission")
    override fun stopDiscoveryAndAdvertising() {
        p2pManager.stopPeerDiscovery(channel, null)
        if (!tcpStarted.get()) {
            unregisterReceiverIfNeeded()
        }
    }

    @SuppressLint("MissingPermission")
    override fun connectToPeer(peerId: String, localDeviceName: String) {
        this.localDeviceName = localDeviceName
        registerReceiverIfNeeded()
        val config = WifiP2pConfig().apply {
            deviceAddress = peerId
        }
        p2pManager.connect(channel, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                Log.i(TAG, "Wi-Fi Direct connect initiated to $peerId")
            }

            override fun onFailure(reasonCode: Int) {
                listener.onError("Wi-Fi Direct 連線失敗 (錯誤碼 $reasonCode)")
                listener.onDisconnected("Wi-Fi Direct 連線失敗")
            }
        })
    }

    override fun acceptConnection(endpointId: String) = Unit
    override fun rejectConnection(endpointId: String) = disconnect()

    override fun sendControl(json: String) = lanTransport.sendControl(json)
    override fun openAudioSendStream(): OutputStream? = lanTransport.openAudioSendStream()
    override fun closeAudioSendStream() = lanTransport.closeAudioSendStream()

    @SuppressLint("MissingPermission")
    override fun disconnect() {
        tcpStarted.set(false)
        lanTransport.disconnect()
        p2pManager.stopPeerDiscovery(channel, null)
        p2pManager.removeGroup(channel, null)
        unregisterReceiverIfNeeded()
    }

    private fun registerReceiverIfNeeded() {
        if (!receiverRegistered.compareAndSet(false, true)) return
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(broadcastReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            appContext.registerReceiver(broadcastReceiver, filter)
        }
    }

    private fun unregisterReceiverIfNeeded() {
        if (!receiverRegistered.compareAndSet(true, false)) return
        try {
            appContext.unregisterReceiver(broadcastReceiver)
        } catch (_: Exception) {
        }
    }
}
