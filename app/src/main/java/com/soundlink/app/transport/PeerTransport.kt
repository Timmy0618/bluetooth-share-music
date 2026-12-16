package com.soundlink.app.transport

import com.soundlink.app.model.DiscoveredPeer
import com.soundlink.app.model.PendingConnection
import com.soundlink.app.model.QrConnectionPayload
import com.soundlink.app.model.TransportMode
import java.io.InputStream
import java.io.OutputStream
import javax.net.SocketFactory

interface TransportListener {
    fun onPeerFound(peer: DiscoveredPeer)
    fun onPeerLost(peerId: String)
    /** The OS reported the name peers see for this device (Wi-Fi Direct ignores the in-app name). */
    fun onLocalNameResolved(name: String) {}
    fun onConnectionInitiated(pending: PendingConnection)
    fun onConnected(peerId: String, peerName: String, mode: TransportMode)
    fun onDisconnected(reason: String?)
    fun onControlReceived(json: String)
    fun onAudioStreamReceived(inputStream: InputStream)
    fun onVideoFrameReceived(packet: ByteArray) {}
    fun onVideoStopped() {}
    /** The link can't keep up and outgoing frames were dropped; the encoder must back off and send an IDR. */
    fun onVideoSendCongested() {}
    fun onError(message: String)
}

interface PeerTransport {
    val mode: TransportMode
    val supportsVideo: Boolean get() = false
    fun startDiscoveryAndAdvertising(deviceName: String)
    fun stopDiscoveryAndAdvertising()
    fun connectToPeer(peerId: String, localDeviceName: String)
    fun acceptConnection(endpointId: String)
    fun rejectConnection(endpointId: String)
    fun disconnect()
    fun sendControl(json: String)
    fun openAudioSendStream(): OutputStream?
    fun closeAudioSendStream()
    fun sendVideoFrame(packet: ByteArray) {}
    fun sendVideoStop() {}
}

data class QrHostInfo(
    val localIp: String,
    val qrPayloadString: String,
    val hotspotSsid: String? = null,
    val hotspotPassphrase: String? = null,
    val isLocalHotspotActive: Boolean = false
)

interface QrConnectable {
    fun prepareQrHost(
        deviceName: String,
        withLocalHotspot: Boolean,
        onUpdated: (QrHostInfo, statusMessage: String?) -> Unit
    )

    fun stopLocalHotspot(deviceName: String, onUpdated: (QrHostInfo) -> Unit)

    fun connectViaQrCode(
        payload: QrConnectionPayload,
        localDeviceName: String,
        onStatus: (String) -> Unit
    )
}

interface NsdPort {
    fun start(
        deviceName: String,
        port: Int,
        onPeerFound: (DiscoveredPeer) -> Unit,
        onPeerLost: (String) -> Unit
    )

    fun stop()
}

interface HotspotPort {
    fun startLocalHotspot(
        onStarted: (ssid: String, passphrase: String) -> Unit,
        onError: (String) -> Unit
    )

    fun stopLocalHotspot()

    fun joinHotspotWifi(
        ssid: String,
        passphrase: String,
        onConnected: (SocketFactory) -> Unit,
        onFailed: (String) -> Unit
    )

    fun releaseAll()
}
