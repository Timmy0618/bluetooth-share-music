package com.soundlink.app.transport

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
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
    context: Context,
    private val port: Int = LanTcpTransport.DEFAULT_PORT,
    private val listener: TransportListener
) : PeerTransport {

    companion object {
        private const val TAG = "WifiDirectTransport"
        private const val CLIENT_CONNECT_MAX_ATTEMPTS = 4
        private const val CLIENT_CONNECT_RETRY_DELAY_MS = 450L
    }

    override val mode: TransportMode = TransportMode.WIFI_DIRECT
    override val supportsVideo: Boolean = true

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val p2pManager = appContext.getSystemService(Context.WIFI_P2P_SERVICE) as WifiP2pManager
    private val channel: WifiP2pManager.Channel = p2pManager.initialize(appContext, Looper.getMainLooper(), null)

    private val receiverRegistered = AtomicBoolean(false)
    private val tcpStarted = AtomicBoolean(false)
    private val clearingStaleGroup = AtomicBoolean(false)
    private val disconnected = AtomicBoolean(false)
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
            override fun onVideoFrameReceived(packet: ByteArray) = listener.onVideoFrameReceived(packet)
            override fun onVideoStopped() = listener.onVideoStopped()
            override fun onVideoSendCongested() = listener.onVideoSendCongested()
            override fun onError(message: String) = listener.onError(message)
        }
    )

    private val broadcastReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context, intent: Intent) {
            if (disconnected.get()) return
            when (intent.action) {
                // Sticky before Android 10, so this also delivers the initial name there
                WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION -> {
                    @Suppress("DEPRECATION")
                    reportLocalName(intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_DEVICE))
                }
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
                    // Ignore sticky broadcasts while we are still clearing a stale P2P group from the previous session
                    if (clearingStaleGroup.get()) return

                    p2pManager.requestConnectionInfo(channel) { info ->
                        if (disconnected.get() || clearingStaleGroup.get()) return@requestConnectionInfo

                        if (info != null && info.groupFormed) {
                            // Stop active Wi-Fi P2P scanning once group forms to save radio power & avoid jitter
                            p2pManager.stopPeerDiscovery(channel, null)
                            logGroupFrequency()
                            if (tcpStarted.compareAndSet(false, true)) {
                                if (info.isGroupOwner) {
                                    Log.i(TAG, "Wi-Fi Direct Group Owner ready, listening on $port")
                                    lanTransport.startDiscoveryAndAdvertising(localDeviceName)
                                } else {
                                    val ownerIp = info.groupOwnerAddress?.hostAddress
                                    if (!ownerIp.isNullOrBlank()) {
                                        Log.i(TAG, "Wi-Fi Direct Client connecting to $ownerIp:$port")
                                        connectClientWithRetry(ownerIp, attempt = 1)
                                    }
                                }
                            }
                        } else if (tcpStarted.compareAndSet(true, false)) {
                            // Group was torn down by OS or peer -> immediately close TCP so UI never hangs in zombie Connected state
                            Log.i(TAG, "Wi-Fi Direct group dissolved, tearing down TCP socket")
                            lanTransport.disconnect()
                        }
                    }
                }
            }
        }
    }

    /** 2.4 GHz groups often can't sustain video; this tells link limits apart from app bugs in logcat. */
    @SuppressLint("MissingPermission")
    private fun logGroupFrequency() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        p2pManager.requestGroupInfo(channel) { group ->
            if (group != null) Log.i(TAG, "Wi-Fi Direct group frequency: ${group.frequency} MHz")
        }
    }

    private fun reportLocalName(device: WifiP2pDevice?) {
        device?.deviceName?.takeIf { it.isNotBlank() }?.let(listener::onLocalNameResolved)
    }

    private fun connectClientWithRetry(ownerIp: String, attempt: Int) {
        if (disconnected.get() || !tcpStarted.get()) return
        lanTransport.connectToPeerOnNetwork(
            host = ownerIp,
            port = port,
            localDeviceName = localDeviceName,
            socketFactory = null,
            timeoutMs = 2500,
            onFailure = { err ->
                if (!disconnected.get() && tcpStarted.get() && attempt < CLIENT_CONNECT_MAX_ATTEMPTS) {
                    Log.w(TAG, "Wi-Fi Direct TCP attempt $attempt failed, retrying in ${CLIENT_CONNECT_RETRY_DELAY_MS}ms...")
                    mainHandler.postDelayed(
                        { connectClientWithRetry(ownerIp, attempt + 1) },
                        CLIENT_CONNECT_RETRY_DELAY_MS
                    )
                } else if (!disconnected.get()) {
                    listener.onError("Wi-Fi Direct 音訊通道建立失敗：${err.localizedMessage}")
                    listener.onDisconnected("Wi-Fi Direct 連線失敗")
                }
            }
        )
    }

    @SuppressLint("MissingPermission")
    override fun startDiscoveryAndAdvertising(deviceName: String) {
        disconnected.set(false)
        localDeviceName = deviceName
        tcpStarted.set(false)
        clearingStaleGroup.set(true)

        // Always clear any stale/cached P2P group from a previous session BEFORE registering receiver & discovering
        p2pManager.removeGroup(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                Log.i(TAG, "Cleared stale Wi-Fi Direct group before discovery")
                beginDiscoveryAfterClear()
            }

            override fun onFailure(reason: Int) {
                // Usually means no previous group existed; safe to proceed
                beginDiscoveryAfterClear()
            }
        })
    }

    @SuppressLint("MissingPermission")
    private fun beginDiscoveryAfterClear() {
        if (disconnected.get()) {
            clearingStaleGroup.set(false)
            return
        }
        // Small settle delay so any sticky group-dissolve broadcast passes before we accept new group events
        mainHandler.postDelayed({
            if (disconnected.get()) {
                clearingStaleGroup.set(false)
                return@postDelayed
            }
            clearingStaleGroup.set(false)
            registerReceiverIfNeeded()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                p2pManager.requestDeviceInfo(channel) { reportLocalName(it) }
            }
            p2pManager.discoverPeers(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    Log.i(TAG, "Wi-Fi Direct peer discovery started")
                }

                override fun onFailure(reasonCode: Int) {
                    listener.onError("無法啟動 Wi-Fi Direct 掃描 (錯誤碼 $reasonCode)，請確認 Wi-Fi 與定位已開啟")
                }
            })
        }, 250L)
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
        disconnected.set(false)
        clearingStaleGroup.set(false)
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
    override fun sendVideoFrame(packet: ByteArray) = lanTransport.sendVideoFrame(packet)
    override fun sendVideoStop() = lanTransport.sendVideoStop()

    @SuppressLint("MissingPermission")
    override fun disconnect() {
        disconnected.set(true)
        clearingStaleGroup.set(false)
        tcpStarted.set(false)
        mainHandler.removeCallbacksAndMessages(null)
        lanTransport.disconnect()
        p2pManager.stopPeerDiscovery(channel, null)
        p2pManager.cancelConnect(channel, null)
        p2pManager.removeGroup(channel, null)
        unregisterReceiverIfNeeded()
    }

    private fun registerReceiverIfNeeded() {
        if (!receiverRegistered.compareAndSet(false, true)) return
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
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
