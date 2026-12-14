package com.soundlink.app.session

import com.soundlink.app.audio.AudioSink
import com.soundlink.app.audio.PcmFrameSource
import com.soundlink.app.model.AudioSourceType
import com.soundlink.app.model.ConnectionState
import com.soundlink.app.model.ControlCommand
import com.soundlink.app.model.PendingConnection
import com.soundlink.app.model.QrConnectionPayload
import com.soundlink.app.model.TransportMode
import com.soundlink.app.transport.PeerTransport
import com.soundlink.app.transport.QrConnectable
import com.soundlink.app.transport.QrHostInfo
import com.soundlink.app.transport.TransportListener
import com.soundlink.app.video.VideoPreset
import com.soundlink.app.video.VideoWireCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

class AudioSessionControllerTest {

    @Test
    fun deviceNameLoadsFromPrefsAndPersistsUpdates() {
        val prefs = FakePrefsPort(storedName = "TimmyPixel")
        val env = TestEnv(prefs = prefs)

        assertEquals("TimmyPixel", env.controller.uiState.value.deviceName)
        env.controller.setDeviceName("LivingRoomPhone")
        assertEquals("LivingRoomPhone", env.controller.uiState.value.deviceName)
        assertEquals("LivingRoomPhone", prefs.storedName)
    }

    @Test
    fun visibleNameIsWhatThePeerSeesInEachMode() {
        val env = TestEnv(prefs = FakePrefsPort(storedName = "AppName"))
        val c = env.controller

        c.setTransportMode(TransportMode.NEARBY)
        c.startSearching()
        assertEquals("AppName", c.uiState.value.visibleName)
        c.onLocalNameResolved("late Wi-Fi Direct callback")
        assertEquals("AppName", c.uiState.value.visibleName)

        c.setTransportMode(TransportMode.WIFI_DIRECT)
        c.startSearching()
        assertNull("Must not show the in-app name before the OS name is known", c.uiState.value.visibleName)
        c.onLocalNameResolved("Android_ab12")
        c.connectToPeer("aa:bb")
        assertEquals("Android_ab12", c.uiState.value.visibleName)
    }

    @Test
    fun pendingConfirmationMarksLocalAcceptedAndConnects() {
        val env = TestEnv()
        env.controller.startSearching()
        env.controller.onConnectionInitiated(PendingConnection("ep-1", "PhoneB", "4821"))

        val pendingBefore = (env.controller.uiState.value.connectionState as ConnectionState.PendingConfirmation).pending
        assertFalse(pendingBefore.localAccepted)

        env.controller.acceptPendingConnection()
        val pendingAfter = (env.controller.uiState.value.connectionState as ConnectionState.PendingConfirmation).pending
        assertTrue(pendingAfter.localAccepted)
        assertEquals(listOf("ep-1"), env.transport.acceptedEndpoints)

        env.controller.onConnected("ep-1", "PhoneB", TransportMode.NEARBY)
        assertTrue(env.controller.uiState.value.connectionState is ConnectionState.Connected)
        assertEquals(com.soundlink.app.audio.AudioCodec.ADPCM_LOW_BW, env.controller.uiState.value.audioCodec)
        assertTrue(env.pingScheduler.isRunning)
    }

    @Test
    fun pingPongMeasuresRttUsingClockAndRepliesToPeerPing() {
        var nowMs = 1000L
        val env = TestEnv(clock = { nowMs })
        env.controller.startSearching()
        env.controller.onConnected("peer-1", "PhoneB", TransportMode.LAN)

        // Trigger scheduled ping
        env.pingScheduler.tick()
        val sentPing = ControlCommand.parse(env.transport.sentControls.last()) as ControlCommand.Ping
        assertEquals(1000L, sentPing.sentAtMs)

        // Receive Pong 18ms later
        nowMs = 1018L
        env.controller.onControlReceived(ControlCommand.Pong(1000L).toJson())
        assertEquals(18L, env.controller.uiState.value.pingMs)

        // Receive peer's Ping -> must reply with Pong echoing same timestamp
        env.controller.onControlReceived(ControlCommand.Ping(7777L).toJson())
        val reply = ControlCommand.parse(env.transport.sentControls.last()) as ControlCommand.Pong
        assertEquals(7777L, reply.sentAtMs)
    }

    @Test
    fun localSpeakerMuteLifecycleAcrossShareToggleAndDisconnect() {
        val env = TestEnv()
        env.controller.startSearching()
        env.controller.onConnected("peer-1", "PhoneB", TransportMode.LAN)

        // User chooses NOT to play local speaker while sharing
        env.controller.setPlayLocalAudioWhileSharing(false)
        assertFalse("Should not mute before sharing starts", env.speaker.mutedState)

        env.controller.startSharingAudio(
            sourceType = AudioSourceType.SYSTEM_AUDIO,
            frameSource = IdleFrameSource(),
            detailLabel = "YouTube",
            includeMediaProjection = true
        )
        assertTrue("Must mute local speaker when sharing system audio", env.speaker.mutedState)

        // Toggle local audio back ON while sharing
        env.controller.setPlayLocalAudioWhileSharing(true)
        assertFalse(env.speaker.mutedState)

        // Toggle OFF again, then verify disconnect restores speaker
        env.controller.setPlayLocalAudioWhileSharing(false)
        assertTrue(env.speaker.mutedState)

        env.controller.disconnect()
        assertFalse("Disconnect must restore local speaker", env.speaker.mutedState)
        assertEquals(ConnectionState.Idle, env.controller.uiState.value.connectionState)
    }

    @Test
    fun onDisconnectedDoesNotWriteToDeadTransportAndCleansUpState() {
        val env = TestEnv()
        env.controller.startSearching()
        env.controller.onConnected("peer-1", "PhoneB", TransportMode.LAN)
        env.controller.startSharingAudio(
            sourceType = AudioSourceType.SYSTEM_AUDIO,
            frameSource = IdleFrameSource(),
            detailLabel = "全部系統聲音",
            includeMediaProjection = true
        )
        val controlsBeforeDrop = env.transport.sentControls.size

        // Simulate unexpected peer drop
        env.controller.onDisconnected("連線已中斷")

        assertEquals(
            "onDisconnected must NOT send ShareState(false) to dead transport",
            controlsBeforeDrop,
            env.transport.sentControls.size
        )
        assertFalse(env.controller.uiState.value.isSharingMyAudio)
        assertNull(env.controller.uiState.value.pingMs)
        assertEquals(ConnectionState.Idle, env.controller.uiState.value.connectionState)
        assertFalse(env.foreground.isForeground)
    }

    @Test
    fun invalidQrCodeReportsStatusWithoutCrashing() {
        val env = TestEnv()
        env.controller.connectViaQrCode("not-a-soundlink-qr")
        assertEquals("無效的 SoundLink QR Code", env.controller.uiState.value.statusMessage)
        assertEquals(ConnectionState.Idle, env.controller.uiState.value.connectionState)
    }

    @Test
    fun screenShareLifecycleHandlesKeyFrameRequestsAndCleanup() {
        val videoSink = FakeVideoSink()
        val env = TestEnv(videoSink = videoSink)
        env.controller.startSearching()
        env.controller.onConnected("peer-1", "PhoneB", TransportMode.LAN)

        env.controller.setShareScreenWithAudio(true)
        env.controller.setVideoPreset(VideoPreset.FHD_1080_30)
        assertTrue(env.controller.uiState.value.shareScreenWithAudio)
        assertEquals(VideoPreset.FHD_1080_30, env.controller.uiState.value.videoPreset)

        val encoder = FakeVideoEncoder()
        var projectionStopped = false
        env.controller.startSharingAudio(
            sourceType = AudioSourceType.SYSTEM_AUDIO,
            frameSource = IdleFrameSource(),
            detailLabel = "全部系統聲音",
            includeMediaProjection = true,
            videoEncoder = encoder,
            onStopped = { projectionStopped = true }
        )
        assertTrue(env.controller.uiState.value.isSharingMyScreen)

        // Peer requests keyframe -> encoder must receive requestSyncFrame()
        env.controller.onControlReceived(ControlCommand.RequestKeyFrame.toJson())
        assertEquals(1, encoder.syncFrameRequests)

        // Peer pauses watching -> canSendVideoToPeer() becomes false to save power
        env.controller.onControlReceived(ControlCommand.WatchVideoState(false).toJson())
        assertFalse(env.controller.canSendVideoToPeer())

        // Peer resumes watching -> triggers sync frame & resumes sending
        env.controller.onControlReceived(ControlCommand.WatchVideoState(true).toJson())
        assertTrue(env.controller.canSendVideoToPeer())
        assertEquals(2, encoder.syncFrameRequests)

        // Incoming peer video frame updates resolution and forwards to sink
        val incoming = VideoWireCodec.encode(VideoWireCodec.FLAG_KEY_FRAME, 720, 1280, 100L, byteArrayOf(1, 2, 3))
        env.controller.onVideoFrameReceived(incoming)
        assertTrue(env.controller.uiState.value.isPeerSharingScreen)
        assertEquals(720, env.controller.uiState.value.peerVideoWidth)
        assertEquals(1280, env.controller.uiState.value.peerVideoHeight)
        assertEquals(1, videoSink.receivedFrames)

        // Disconnect must stop encoder, invoke projection cleanup, and stop video sink
        env.controller.disconnect()
        assertTrue(encoder.stopped)
        assertTrue(projectionStopped)
        assertTrue(env.transport.videoStopSent)
        assertEquals(1, videoSink.stopCount)
        assertFalse(env.controller.uiState.value.isSharingMyScreen)
        assertFalse(env.controller.uiState.value.isPeerSharingScreen)
    }

    @Test
    fun nearbyModeRejectsScreenShareDueToLowBandwidth() {
        val env = TestEnv(transportSupportsVideo = false)
        env.controller.startSearching()
        env.controller.onConnected("ep-1", "PhoneB", TransportMode.NEARBY)

        env.controller.setShareScreenWithAudio(true)
        assertFalse(env.controller.uiState.value.shareScreenWithAudio)
        assertTrue(env.controller.uiState.value.statusMessage?.contains("藍牙") == true)
    }

    private class TestEnv(
        val prefs: FakePrefsPort = FakePrefsPort(),
        val clock: () -> Long = { 1000L },
        val videoSink: VideoFrameSinkPort? = null,
        transportSupportsVideo: Boolean = true
    ) {
        val transport = FakeQrTransport(supportsVideo = transportSupportsVideo)
        val speaker = FakeSpeakerPort()
        val foreground = FakeForegroundPort()
        val pingScheduler = FakePingScheduler()

        val controller = AudioSessionController(
            defaultDeviceName = "TestPhone",
            transportFactory = object : TransportFactory {
                override fun create(mode: TransportMode, lanPort: Int, listener: TransportListener): PeerTransport =
                    transport
            },
            localSpeakerPort = speaker,
            devicePrefsPort = prefs,
            foregroundHostPort = foreground,
            pingSchedulerPort = pingScheduler,
            audioSinkFactory = { NoOpSink() },
            localIpProvider = { "192.168.1.10" },
            elapsedRealtimeMs = clock,
            videoFrameSink = videoSink
        )
    }

    private class FakePrefsPort(var storedName: String? = null) : DevicePrefsPort {
        override fun loadDeviceName(defaultName: String): String = storedName ?: defaultName
        override fun saveDeviceName(name: String) {
            storedName = name
        }
    }

    private class FakeSpeakerPort : LocalSpeakerPort {
        var mutedState = false
        override fun setMuted(muted: Boolean) {
            mutedState = muted
        }
        override fun restoreIfMuted() {
            mutedState = false
        }
    }

    private class FakeForegroundPort : ForegroundHostPort {
        var isForeground = false
        override fun ensureForeground(includeMediaProjection: Boolean) {
            isForeground = true
        }
        override fun updateNotification() = Unit
        override fun stopForeground() {
            isForeground = false
        }
    }

    private class FakePingScheduler : PingSchedulerPort {
        var isRunning = false
        private var action: (() -> Unit)? = null
        override fun start(initialDelayMs: Long, periodMs: Long, action: () -> Unit) {
            this.action = action
            isRunning = true
        }
        fun tick() {
            action?.invoke()
        }
        override fun stop() {
            isRunning = false
            action = null
        }
        override fun shutdown() = stop()
    }

    private class FakeQrTransport(
        override val supportsVideo: Boolean = true
    ) : PeerTransport, QrConnectable {
        override val mode: TransportMode = TransportMode.LAN
        val sentControls = mutableListOf<String>()
        val acceptedEndpoints = mutableListOf<String>()
        var disconnected = false
        var videoStopSent = false

        override fun startDiscoveryAndAdvertising(deviceName: String) = Unit
        override fun stopDiscoveryAndAdvertising() = Unit
        override fun connectToPeer(peerId: String, localDeviceName: String) = Unit
        override fun acceptConnection(endpointId: String) {
            acceptedEndpoints.add(endpointId)
        }
        override fun rejectConnection(endpointId: String) = Unit
        override fun disconnect() {
            disconnected = true
        }
        override fun sendControl(json: String) {
            sentControls.add(json)
        }
        override fun openAudioSendStream(): OutputStream = ByteArrayOutputStream()
        override fun closeAudioSendStream() = Unit
        override fun sendVideoStop() {
            videoStopSent = true
        }

        override fun prepareQrHost(
            deviceName: String,
            withLocalHotspot: Boolean,
            onUpdated: (QrHostInfo, String?) -> Unit
        ) {
            onUpdated(QrHostInfo("192.168.1.10", "{}"), null)
        }
        override fun stopLocalHotspot(deviceName: String, onUpdated: (QrHostInfo) -> Unit) = Unit
        override fun connectViaQrCode(payload: QrConnectionPayload, localDeviceName: String, onStatus: (String) -> Unit) = Unit
    }

    private class IdleFrameSource : PcmFrameSource {
        private val closed = AtomicBoolean(false)
        override fun readFrame(dest: ByteArray, isRunning: () -> Boolean): Boolean {
            if (closed.get() || !isRunning()) return false
            try {
                Thread.sleep(20)
            } catch (_: InterruptedException) {
                return false
            }
            return false
        }
        override fun close() {
            closed.set(true)
        }
    }

    private class NoOpSink : AudioSink {
        override fun write(pcm: ByteArray, offset: Int, length: Int) = Unit
        override fun play() = Unit
        override fun pauseAndFlush() = Unit
        override fun setVolume(volume: Float) = Unit
    }

    private class FakeVideoEncoder : VideoEncoderHandle {
        var syncFrameRequests = 0
        var stopped = false
        override fun requestSyncFrame() {
            syncFrameRequests++
        }
        override fun stop() {
            stopped = true
        }
    }

    private class FakeVideoSink : VideoFrameSinkPort {
        var receivedFrames = 0
        var stopCount = 0
        override fun onVideoFrame(packet: ByteArray) {
            receivedFrames++
        }
        override fun onVideoStopped() {
            stopCount++
        }
    }
}
