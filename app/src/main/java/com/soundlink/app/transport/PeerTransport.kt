package com.soundlink.app.transport

import com.soundlink.app.model.DiscoveredPeer
import com.soundlink.app.model.PendingConnection
import com.soundlink.app.model.TransportMode
import java.io.InputStream
import java.io.OutputStream

interface TransportListener {
    fun onPeerFound(peer: DiscoveredPeer)
    fun onPeerLost(peerId: String)
    fun onConnectionInitiated(pending: PendingConnection)
    fun onConnected(peerId: String, peerName: String, mode: TransportMode)
    fun onDisconnected(reason: String?)
    fun onControlReceived(json: String)
    fun onAudioStreamReceived(inputStream: InputStream)
    fun onError(message: String)
}

interface PeerTransport {
    val mode: TransportMode
    fun startDiscoveryAndAdvertising(deviceName: String)
    fun stopDiscoveryAndAdvertising()
    fun connectToPeer(peerId: String, localDeviceName: String)
    fun acceptConnection(endpointId: String)
    fun rejectConnection(endpointId: String)
    fun disconnect()
    fun sendControl(json: String)
    fun openAudioSendStream(): OutputStream?
    fun closeAudioSendStream()
}
