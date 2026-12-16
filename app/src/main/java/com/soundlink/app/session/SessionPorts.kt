package com.soundlink.app.session

import com.soundlink.app.model.TransportMode
import com.soundlink.app.transport.PeerTransport
import com.soundlink.app.transport.TransportListener

interface TransportFactory {
    fun create(mode: TransportMode, lanPort: Int, listener: TransportListener): PeerTransport
}

interface LocalSpeakerPort {
    fun setMuted(muted: Boolean)
    fun restoreIfMuted()
}

interface DevicePrefsPort {
    fun loadDeviceName(defaultName: String): String
    fun saveDeviceName(name: String)
}

interface ForegroundHostPort {
    fun ensureForeground(includeMediaProjection: Boolean)
    fun updateNotification()
    fun stopForeground()
}

interface PingSchedulerPort {
    fun start(initialDelayMs: Long, periodMs: Long, action: () -> Unit)
    fun stop()
    fun shutdown()
}

interface VideoEncoderHandle {
    fun requestSyncFrame()
    /** Link is slower than the stream: lower the bitrate and restart from a keyframe. */
    fun onCongestion() = requestSyncFrame()
    fun stop()
}

interface VideoFrameSinkPort {
    fun onVideoFrame(packet: ByteArray)
    fun onVideoStopped()
}
