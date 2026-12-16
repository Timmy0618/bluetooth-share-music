package com.soundlink.app.transport

import com.soundlink.app.model.DiscoveredPeer
import com.soundlink.app.model.PendingConnection
import com.soundlink.app.model.QrConnectionPayload
import com.soundlink.app.model.TransportMode
import java.io.InputStream
import java.io.OutputStream

/**
 * Deep LAN connectivity module consolidating framed TCP sockets, NSD (mDNS) discovery,
 * LocalOnlyHotspot hosting/joining, and Smart QR 1.8s LAN-to-hotspot fallback behind one seam.
 */
class LanConnectivityTransport(
    private val listenPort: Int = LanTcpTransport.DEFAULT_PORT,
    private val listener: TransportListener,
    private val nsdPort: NsdPort,
    private val hotspotPort: HotspotPort,
    private val localIpProvider: () -> String,
    private val lanFallbackTimeoutMs: Int = 1800
) : PeerTransport, QrConnectable {

    override val mode: TransportMode = TransportMode.LAN
    override val supportsVideo: Boolean = true

    private val tcpTransport = LanTcpTransport(
        listenPort = listenPort,
        listener = object : TransportListener {
            override fun onPeerFound(peer: DiscoveredPeer) = listener.onPeerFound(peer)
            override fun onPeerLost(peerId: String) = listener.onPeerLost(peerId)
            override fun onConnectionInitiated(pending: PendingConnection) = listener.onConnectionInitiated(pending)
            override fun onConnected(peerId: String, peerName: String, mode: TransportMode) {
                // Stop mDNS broadcasts once connected to save radio & battery
                nsdPort.stop()
                listener.onConnected(peerId, peerName, mode)
            }
            override fun onDisconnected(reason: String?) {
                nsdPort.stop()
                hotspotPort.releaseAll()
                listener.onDisconnected(reason)
            }
            override fun onControlReceived(json: String) = listener.onControlReceived(json)
            override fun onAudioStreamReceived(inputStream: InputStream) = listener.onAudioStreamReceived(inputStream)
            override fun onVideoFrameReceived(packet: ByteArray) = listener.onVideoFrameReceived(packet)
            override fun onVideoStopped() = listener.onVideoStopped()
            override fun onVideoSendCongested() = listener.onVideoSendCongested()
            override fun onError(message: String) = listener.onError(message)
        }
    )

    override fun startDiscoveryAndAdvertising(deviceName: String) {
        tcpTransport.startDiscoveryAndAdvertising(deviceName)
        nsdPort.start(
            deviceName = deviceName,
            port = listenPort,
            onPeerFound = { peer -> listener.onPeerFound(peer) },
            onPeerLost = { peerId -> listener.onPeerLost(peerId) }
        )
    }

    override fun stopDiscoveryAndAdvertising() {
        nsdPort.stop()
        tcpTransport.stopDiscoveryAndAdvertising()
    }

    override fun connectToPeer(peerId: String, localDeviceName: String) {
        tcpTransport.connectToPeer(peerId, localDeviceName)
    }

    override fun acceptConnection(endpointId: String) = tcpTransport.acceptConnection(endpointId)
    override fun rejectConnection(endpointId: String) = tcpTransport.rejectConnection(endpointId)
    override fun sendControl(json: String) = tcpTransport.sendControl(json)
    override fun openAudioSendStream(): OutputStream? = tcpTransport.openAudioSendStream()
    override fun closeAudioSendStream() = tcpTransport.closeAudioSendStream()
    override fun sendVideoFrame(packet: ByteArray) = tcpTransport.sendVideoFrame(packet)
    override fun sendVideoStop() = tcpTransport.sendVideoStop()

    override fun disconnect() {
        nsdPort.stop()
        hotspotPort.releaseAll()
        tcpTransport.disconnect()
    }

    override fun prepareQrHost(
        deviceName: String,
        withLocalHotspot: Boolean,
        onUpdated: (QrHostInfo, statusMessage: String?) -> Unit
    ) {
        startDiscoveryAndAdvertising(deviceName)
        val lanIp = localIpProvider()
        val baseQr = QrConnectionPayload(
            name = deviceName,
            lanIp = lanIp,
            port = listenPort
        ).toQrString()

        onUpdated(
            QrHostInfo(
                localIp = lanIp,
                qrPayloadString = baseQr,
                isLocalHotspotActive = false
            ),
            null
        )

        if (withLocalHotspot) {
            hotspotPort.startLocalHotspot(
                onStarted = { ssid, pass ->
                    val updatedIp = localIpProvider()
                    val hybridQr = QrConnectionPayload(
                        name = deviceName,
                        lanIp = lanIp,
                        port = listenPort,
                        hotspotSsid = ssid,
                        hotspotPass = pass,
                        hotspotIp = if (updatedIp != "未知") updatedIp else "192.168.43.1"
                    ).toQrString()
                    onUpdated(
                        QrHostInfo(
                            localIp = updatedIp,
                            qrPayloadString = hybridQr,
                            hotspotSsid = ssid,
                            hotspotPassphrase = pass,
                            isLocalHotspotActive = true
                        ),
                        "已開啟離線本地熱點 ($ssid)，另一台直接掃碼即可秒連"
                    )
                },
                onError = { err ->
                    onUpdated(
                        QrHostInfo(
                            localIp = lanIp,
                            qrPayloadString = baseQr,
                            isLocalHotspotActive = false
                        ),
                        err
                    )
                }
            )
        }
    }

    override fun stopLocalHotspot(deviceName: String, onUpdated: (QrHostInfo) -> Unit) {
        hotspotPort.stopLocalHotspot()
        val lanIp = localIpProvider()
        val qr = QrConnectionPayload(
            name = deviceName,
            lanIp = lanIp,
            port = listenPort
        ).toQrString()
        onUpdated(
            QrHostInfo(
                localIp = lanIp,
                qrPayloadString = qr,
                isLocalHotspotActive = false
            )
        )
    }

    override fun connectViaQrCode(
        payload: QrConnectionPayload,
        localDeviceName: String,
        onStatus: (String) -> Unit
    ) {
        val hasLan = !payload.lanIp.isNullOrBlank()
        val hasHotspot = !payload.hotspotSsid.isNullOrBlank() && !payload.hotspotPass.isNullOrBlank()

        if (hasLan) {
            onStatus("正在優先嘗試區域網極速直連 ${payload.lanIp}…")
            tcpTransport.connectToPeerOnNetwork(
                host = payload.lanIp!!,
                port = payload.port,
                localDeviceName = localDeviceName,
                socketFactory = null,
                timeoutMs = lanFallbackTimeoutMs,
                onFailure = {
                    if (hasHotspot) {
                        connectViaHotspotFallback(payload, localDeviceName, onStatus)
                    } else {
                        listener.onError("區域網直連失敗：兩台手機不在同一個 Wi-Fi，請主機端開啟「離線熱點模式」再掃碼")
                        listener.onDisconnected("區域網連線失敗")
                    }
                }
            )
        } else if (hasHotspot) {
            connectViaHotspotFallback(payload, localDeviceName, onStatus)
        } else {
            listener.onError("QR Code 內沒有可用的連線位址")
            listener.onDisconnected("QR Code 內容無效")
        }
    }

    private fun connectViaHotspotFallback(
        payload: QrConnectionPayload,
        localDeviceName: String,
        onStatus: (String) -> Unit
    ) {
        val ssid = payload.hotspotSsid ?: return
        val pass = payload.hotspotPass ?: return
        val targetIp = payload.hotspotIp ?: "192.168.43.1"

        onStatus("區域網無法直連，自動切換至主機離線熱點 ($ssid)…")
        hotspotPort.joinHotspotWifi(
            ssid = ssid,
            passphrase = pass,
            onConnected = { socketFactory ->
                onStatus("已連上離線熱點，正在建立低延遲音訊通道…")
                tcpTransport.connectToPeerOnNetwork(
                    host = targetIp,
                    port = payload.port,
                    localDeviceName = localDeviceName,
                    socketFactory = socketFactory,
                    timeoutMs = 5000,
                    onFailure = { err ->
                        listener.onError("已連上熱點但無法連接音訊埠：${err.localizedMessage}")
                        listener.onDisconnected("熱點連線失敗")
                    }
                )
            },
            onFailed = { err ->
                listener.onError(err)
                listener.onDisconnected("離線熱點連線失敗")
            }
        )
    }
}
