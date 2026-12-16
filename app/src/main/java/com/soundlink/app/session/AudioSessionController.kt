package com.soundlink.app.session

import com.soundlink.app.audio.AudioCodec
import com.soundlink.app.audio.AudioPlaybackSession
import com.soundlink.app.audio.AudioSink
import com.soundlink.app.audio.AudioStreamSender
import com.soundlink.app.audio.PcmFrameSource
import com.soundlink.app.audio.TestToneFrameSource
import com.soundlink.app.model.AudioSourceType
import com.soundlink.app.model.ConnectionState
import com.soundlink.app.model.ControlCommand
import com.soundlink.app.model.DiscoveredPeer
import com.soundlink.app.model.PendingConnection
import com.soundlink.app.model.QrConnectionPayload
import com.soundlink.app.model.SessionUiState
import com.soundlink.app.model.ShareableApp
import com.soundlink.app.model.TransportMode
import com.soundlink.app.transport.PeerTransport
import com.soundlink.app.transport.QrConnectable
import com.soundlink.app.transport.TransportListener
import com.soundlink.app.video.VideoPreset
import com.soundlink.app.video.VideoStats
import com.soundlink.app.video.VideoWireCodec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.InputStream

/**
 * Deep, pure-JVM session controller owning session state transitions, control protocol,
 * ping/pong RTT, audio send/receive coordination, and local speaker mute policy.
 */
class AudioSessionController(
    private val defaultDeviceName: String,
    private val transportFactory: TransportFactory,
    private val localSpeakerPort: LocalSpeakerPort,
    private val devicePrefsPort: DevicePrefsPort,
    private val foregroundHostPort: ForegroundHostPort,
    private val pingSchedulerPort: PingSchedulerPort,
    private val audioSinkFactory: () -> AudioSink,
    private val localIpProvider: () -> String,
    private val elapsedRealtimeMs: () -> Long,
    private val audioThreadPriorityHook: () -> Unit = {},
    private val videoFrameSink: VideoFrameSinkPort? = null
) : TransportListener {

    private val _uiState = MutableStateFlow(
        SessionUiState(
            deviceName = devicePrefsPort.loadDeviceName(defaultDeviceName),
            localIpAddress = localIpProvider()
        )
    )
    val uiState: StateFlow<SessionUiState> = _uiState.asStateFlow()

    // Isolated 12.5 Hz meter flows so SessionScreen never recomposes on meter ticks
    private val _txLevel = MutableStateFlow(0f)
    val txLevel: StateFlow<Float> = _txLevel.asStateFlow()

    private val _rxLevel = MutableStateFlow(0f)
    val rxLevel: StateFlow<Float> = _rxLevel.asStateFlow()

    // Isolated 1 Hz video decode telemetry flow (FPS / decode ms / drops)
    private val _videoStats = MutableStateFlow(VideoStats())
    val videoStats: StateFlow<VideoStats> = _videoStats.asStateFlow()

    fun updateVideoStats(stats: VideoStats) {
        _videoStats.value = stats
    }

    @Volatile
    private var isPeerListening = false

    @Volatile
    private var isPeerWatchingVideo = true

    @Volatile
    private var activeTransport: PeerTransport? = null

    @Volatile
    private var activeVideoEncoder: VideoEncoderHandle? = null

    @Volatile
    private var onStopSharingCleanup: (() -> Unit)? = null

    private var isForegroundActive = false

    private val audioSender = AudioStreamSender(onLevel = { _txLevel.value = it })
    private val playbackSession = AudioPlaybackSession(onLevel = { _rxLevel.value = it })

    fun setTransportMode(mode: TransportMode) {
        if (_uiState.value.connectionState is ConnectionState.Connected) return
        stopSearching()
        _uiState.update {
            it.copy(
                transportMode = mode,
                discoveredPeers = emptyList(),
                localIpAddress = localIpProvider(),
                statusMessage = null
            )
        }
    }

    fun setDeviceName(name: String) {
        val cleaned = name.take(24)
        _uiState.update { it.copy(deviceName = cleaned) }
        devicePrefsPort.saveDeviceName(cleaned)
    }

    fun setSelectedShareApps(apps: List<ShareableApp>) {
        _uiState.update { it.copy(selectedShareApps = apps) }
    }

    fun setPlayLocalAudioWhileSharing(playLocal: Boolean) {
        _uiState.update { it.copy(playLocalAudioWhileSharing = playLocal) }
        if (_uiState.value.isSharingMyAudio && _uiState.value.myAudioSource == AudioSourceType.SYSTEM_AUDIO) {
            localSpeakerPort.setMuted(!playLocal)
        }
    }

    fun setAudioCodec(codec: AudioCodec) {
        _uiState.update { it.copy(audioCodec = codec) }
    }

    fun setShareScreenWithAudio(enabled: Boolean) {
        val conn = _uiState.value.connectionState as? ConnectionState.Connected
        if (enabled && conn != null && !(activeTransport?.supportsVideo ?: (conn.mode != TransportMode.NEARBY))) {
            _uiState.update {
                it.copy(
                    shareScreenWithAudio = false,
                    statusMessage = "藍牙/近場模式頻寬不足，請使用區域網、QR Code 或 Wi-Fi Direct 分享畫面"
                )
            }
            return
        }
        _uiState.update { it.copy(shareScreenWithAudio = enabled) }
    }

    fun setVideoPreset(preset: VideoPreset) {
        _uiState.update { it.copy(videoPreset = preset) }
    }

    fun setWatchingPeerScreen(watching: Boolean) {
        _uiState.update { it.copy(isWatchingPeerScreen = watching) }
        activeTransport?.sendControl(ControlCommand.WatchVideoState(watching).toJson())
        if (watching) {
            activeTransport?.sendControl(ControlCommand.RequestKeyFrame.toJson())
        } else {
            videoFrameSink?.onVideoStopped()
        }
    }

    fun requestPeerKeyFrame() {
        val state = _uiState.value
        if (state.connectionState is ConnectionState.Connected && state.isPeerSharingScreen && state.isWatchingPeerScreen) {
            activeTransport?.sendControl(ControlCommand.RequestKeyFrame.toJson())
        }
    }

    fun canSendVideoToPeer(): Boolean =
        isPeerWatchingVideo && _uiState.value.connectionState is ConnectionState.Connected

    fun sendEncodedVideoPacket(packet: ByteArray) {
        if (!canSendVideoToPeer()) return
        activeTransport?.sendVideoFrame(packet)
    }

    fun reportStatusMessage(message: String) {
        _uiState.update { it.copy(statusMessage = message) }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun startSearching() {
        stopSearching()
        ensureForeground(includeMediaProjection = false)

        val state = _uiState.value
        val transport = transportFactory.create(state.transportMode, state.lanPort, this)
        activeTransport = transport
        val localIp = localIpProvider()
        val myName = resolvedDeviceName()

        _uiState.update {
            it.copy(
                connectionState = ConnectionState.Searching,
                // Wi-Fi Direct advertises the OS name; wait for onLocalNameResolved instead of showing a wrong one
                visibleName = myName.takeIf { state.transportMode != TransportMode.WIFI_DIRECT },
                discoveredPeers = emptyList(),
                localIpAddress = localIp,
                statusMessage = when (state.transportMode) {
                    TransportMode.LAN -> "已開啟區域網自動探索與等待連線（Port ${state.lanPort}）"
                    TransportMode.WIFI_DIRECT -> "正在透過原生 Wi-Fi Direct 掃描附近裝置..."
                    TransportMode.NEARBY -> "正在透過近場無網路（Nearby）探索附近裝置..."
                }
            )
        }
        transport.startDiscoveryAndAdvertising(myName)
        if (transport is QrConnectable) {
            transport.prepareQrHost(myName, withLocalHotspot = false) { info, _ ->
                _uiState.update {
                    it.copy(
                        localIpAddress = info.localIp,
                        qrPayloadString = info.qrPayloadString
                    )
                }
            }
        }
    }

    fun stopSearching() {
        if (_uiState.value.connectionState !is ConnectionState.Connected) {
            activeTransport?.stopDiscoveryAndAdvertising()
            activeTransport = null
            _uiState.update {
                it.copy(
                    connectionState = ConnectionState.Idle,
                    discoveredPeers = emptyList(),
                    qrPayloadString = null
                )
            }
            stopForegroundIfIdle()
        }
    }

    fun prepareQrHost(withLocalHotspot: Boolean) {
        ensureForeground(includeMediaProjection = false)
        if (_uiState.value.transportMode != TransportMode.LAN) {
            setTransportMode(TransportMode.LAN)
        }
        if (activeTransport !is QrConnectable || _uiState.value.connectionState !is ConnectionState.Searching) {
            startSearching()
        }
        val qrTransport = activeTransport as? QrConnectable ?: return
        if (withLocalHotspot) {
            _uiState.update { it.copy(statusMessage = "正在啟動免流量本地熱點...") }
        }
        val myName = resolvedDeviceName()
        qrTransport.prepareQrHost(myName, withLocalHotspot) { info, status ->
            _uiState.update {
                it.copy(
                    visibleName = myName,
                    localIpAddress = info.localIp,
                    qrPayloadString = info.qrPayloadString,
                    hotspotSsid = info.hotspotSsid,
                    hotspotPassphrase = info.hotspotPassphrase,
                    isLocalHotspotActive = info.isLocalHotspotActive,
                    statusMessage = status ?: it.statusMessage
                )
            }
        }
    }

    fun stopLocalHotspot() {
        val qrTransport = activeTransport as? QrConnectable ?: return
        qrTransport.stopLocalHotspot(resolvedDeviceName()) { info ->
            _uiState.update {
                it.copy(
                    localIpAddress = info.localIp,
                    qrPayloadString = info.qrPayloadString,
                    hotspotSsid = null,
                    hotspotPassphrase = null,
                    isLocalHotspotActive = false
                )
            }
        }
    }

    fun connectViaQrCode(rawQr: String) {
        val payload = QrConnectionPayload.parse(rawQr)
        if (payload == null) {
            reportStatusMessage("無效的 SoundLink QR Code")
            return
        }
        stopSearching()
        ensureForeground(includeMediaProjection = false)

        val transport = transportFactory.create(TransportMode.LAN, payload.port, this)
        activeTransport = transport
        val qrTransport = transport as? QrConnectable
        if (qrTransport == null) {
            reportStatusMessage("目前傳輸模式不支援 QR Code 連線")
            return
        }

        val myName = resolvedDeviceName()
        _uiState.update {
            it.copy(
                transportMode = TransportMode.LAN,
                visibleName = myName,
                connectionState = ConnectionState.Connecting(
                    peerId = payload.lanIp ?: payload.hotspotSsid ?: "QR",
                    peerName = payload.name
                ),
                statusMessage = "正在自動選擇最佳方式連線至 ${payload.name}..."
            )
        }
        qrTransport.connectViaQrCode(payload, myName) { status ->
            reportStatusMessage(status)
        }
    }

    fun connectToPeer(peerId: String) {
        ensureForeground(includeMediaProjection = false)
        val state = _uiState.value
        val peerName = state.discoveredPeers.firstOrNull { it.id == peerId }?.name ?: peerId
        val transport = activeTransport ?: transportFactory.create(state.transportMode, state.lanPort, this).also {
            activeTransport = it
        }
        val myName = resolvedDeviceName()
        _uiState.update {
            it.copy(
                connectionState = ConnectionState.Connecting(peerId, peerName),
                visibleName = if (state.transportMode == TransportMode.WIFI_DIRECT) it.visibleName else myName,
                statusMessage = "正在連線至 $peerName..."
            )
        }
        transport.connectToPeer(peerId, myName)
    }

    fun acceptPendingConnection() {
        val pending = (_uiState.value.connectionState as? ConnectionState.PendingConfirmation)?.pending ?: return
        _uiState.update {
            it.copy(
                connectionState = ConnectionState.PendingConfirmation(pending.copy(localAccepted = true)),
                statusMessage = "已同意配對，等待對方確認..."
            )
        }
        activeTransport?.acceptConnection(pending.endpointId)
    }

    fun rejectPendingConnection() {
        val pending = (_uiState.value.connectionState as? ConnectionState.PendingConfirmation)?.pending ?: return
        activeTransport?.rejectConnection(pending.endpointId)
        _uiState.update {
            it.copy(
                connectionState = ConnectionState.Searching,
                statusMessage = "已拒絕配對請求"
            )
        }
    }

    fun startSharingAudio(
        sourceType: AudioSourceType,
        frameSource: PcmFrameSource,
        detailLabel: String = "",
        includeMediaProjection: Boolean = false,
        videoEncoder: VideoEncoderHandle? = null,
        onStopped: (() -> Unit)? = null
    ) {
        if (_uiState.value.connectionState !is ConnectionState.Connected) {
            videoEncoder?.stop()
            frameSource.close()
            onStopped?.invoke()
            reportStatusMessage("請先連線另一台裝置再分享音訊")
            return
        }
        stopSharingMyAudio()
        ensureForeground(includeMediaProjection = includeMediaProjection)

        val outStream = activeTransport?.openAudioSendStream()
        if (outStream == null) {
            videoEncoder?.stop()
            frameSource.close()
            onStopped?.invoke()
            reportStatusMessage("無法建立音訊傳輸通道")
            return
        }

        activeVideoEncoder = videoEncoder
        onStopSharingCleanup = onStopped

        audioSender.start(
            source = frameSource,
            outputStream = outStream,
            codec = _uiState.value.audioCodec,
            shouldSendPacket = { isPeerListening },
            threadName = if (sourceType == AudioSourceType.SYSTEM_AUDIO) "SystemAudioSender" else "TestToneSender",
            beforeLoop = audioThreadPriorityHook
        )

        if (sourceType == AudioSourceType.SYSTEM_AUDIO) {
            localSpeakerPort.setMuted(!_uiState.value.playLocalAudioWhileSharing)
        }

        val hasVideo = videoEncoder != null
        activeTransport?.sendControl(
            ControlCommand.ShareState(
                sharing = true,
                source = sourceType,
                detail = detailLabel,
                video = hasVideo
            ).toJson()
        )
        _uiState.update {
            it.copy(
                isSharingMyAudio = true,
                isSharingMyScreen = hasVideo,
                myAudioSource = sourceType,
                statusMessage = when {
                    hasVideo && detailLabel.isNotBlank() -> "正在分享畫面與聲音：$detailLabel"
                    hasVideo -> "正在分享畫面與聲音"
                    detailLabel.isNotBlank() -> "正在分享：$detailLabel"
                    else -> "正在分享內建測試音源"
                }
            )
        }
        foregroundHostPort.updateNotification()
    }

    fun startSharingTestTone() {
        startSharingAudio(
            sourceType = AudioSourceType.TEST_TONE,
            frameSource = TestToneFrameSource(paceRealtime = true),
            detailLabel = "",
            includeMediaProjection = false
        )
    }

    fun stopSharingMyAudio(notifyPeer: Boolean = true) {
        val wasSharingVideo = activeVideoEncoder != null || _uiState.value.isSharingMyScreen
        activeVideoEncoder?.stop()
        activeVideoEncoder = null
        localSpeakerPort.restoreIfMuted()
        audioSender.stop()
        val cleanup = onStopSharingCleanup
        onStopSharingCleanup = null
        cleanup?.invoke()

        if (notifyPeer) {
            activeTransport?.closeAudioSendStream()
            if (wasSharingVideo) {
                activeTransport?.sendVideoStop()
            }
            if (_uiState.value.isSharingMyAudio || wasSharingVideo) {
                activeTransport?.sendControl(
                    ControlCommand.ShareState(
                        sharing = false,
                        source = _uiState.value.myAudioSource,
                        video = false
                    ).toJson()
                )
            }
        }

        _txLevel.value = 0f
        _uiState.update {
            it.copy(
                isSharingMyAudio = false,
                isSharingMyScreen = false
            )
        }
        if (isForegroundActive) {
            foregroundHostPort.updateNotification()
        }
    }

    fun setListeningToPeer(listening: Boolean) {
        playbackSession.setListening(listening)
        activeTransport?.sendControl(ControlCommand.ListenState(listening).toJson())
        _uiState.update { it.copy(isListeningToPeer = listening) }
        if (isForegroundActive) {
            foregroundHostPort.updateNotification()
        }
    }

    fun setPeerVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        playbackSession.setVolume(clamped)
        _uiState.update { it.copy(peerVolume = clamped) }
    }

    fun disconnect() {
        pingSchedulerPort.stop()
        isPeerListening = false
        isPeerWatchingVideo = true
        stopSharingMyAudio(notifyPeer = true)
        playbackSession.stop()
        videoFrameSink?.onVideoStopped()
        activeTransport?.disconnect()
        activeTransport = null

        _txLevel.value = 0f
        _rxLevel.value = 0f
        _videoStats.value = VideoStats()
        _uiState.update {
            it.copy(
                connectionState = ConnectionState.Idle,
                discoveredPeers = emptyList(),
                qrPayloadString = null,
                isLocalHotspotActive = false,
                hotspotSsid = null,
                hotspotPassphrase = null,
                isSharingMyAudio = false,
                isSharingMyScreen = false,
                isPeerSharingAudio = false,
                isPeerSharingScreen = false,
                peerVideoWidth = 0,
                peerVideoHeight = 0,
                isListeningToPeer = false,
                pingMs = null
            )
        }
        stopForegroundIfIdle()
    }

    fun destroy() {
        pingSchedulerPort.stop()
        localSpeakerPort.restoreIfMuted()
        disconnect()
        pingSchedulerPort.shutdown()
    }

    // region TransportListener
    override fun onPeerFound(peer: DiscoveredPeer) {
        _uiState.update { state ->
            val updated = state.discoveredPeers.filterNot { it.id == peer.id } + peer
            state.copy(discoveredPeers = updated)
        }
    }

    override fun onPeerLost(peerId: String) {
        _uiState.update { state ->
            state.copy(discoveredPeers = state.discoveredPeers.filterNot { it.id == peerId })
        }
    }

    override fun onLocalNameResolved(name: String) {
        _uiState.update {
            if (it.transportMode == TransportMode.WIFI_DIRECT) it.copy(visibleName = name) else it
        }
    }

    override fun onConnectionInitiated(pending: PendingConnection) {
        _uiState.update {
            it.copy(connectionState = ConnectionState.PendingConfirmation(pending))
        }
    }

    override fun onConnected(peerId: String, peerName: String, mode: TransportMode) {
        isPeerListening = false
        isPeerWatchingVideo = true
        playbackSession.setListening(false)
        // Nearby/Bluetooth RFCOMM (~1.2 Mbps) saturates on 1.54 Mbps PCM lossless causing 2000ms+ bufferbloat;
        // auto-select 4:1 ADPCM (~388 kbps) on Nearby, and lossless PCM on high-speed Wi-Fi/LAN.
        val recommendedCodec = if (mode == TransportMode.NEARBY) {
            AudioCodec.ADPCM_LOW_BW
        } else {
            AudioCodec.PCM_LOSSLESS
        }
        _uiState.update {
            it.copy(
                connectionState = ConnectionState.Connected(peerId, peerName, mode),
                discoveredPeers = emptyList(),
                audioCodec = recommendedCodec,
                shareScreenWithAudio = if (mode == TransportMode.NEARBY) false else it.shareScreenWithAudio,
                isPeerSharingAudio = false,
                isPeerSharingScreen = false,
                peerVideoWidth = 0,
                peerVideoHeight = 0,
                isWatchingPeerScreen = true,
                isListeningToPeer = false,
                pingMs = null,
                statusMessage = if (mode == TransportMode.NEARBY) {
                    "已連線至 $peerName（藍牙/近場模式已自動切換 4:1 省頻寬避免卡頓）"
                } else {
                    "已連線至 $peerName"
                }
            )
        }
        pingSchedulerPort.start(initialDelayMs = 300L, periodMs = 5000L) {
            if (_uiState.value.connectionState is ConnectionState.Connected) {
                activeTransport?.sendControl(
                    ControlCommand.Ping(elapsedRealtimeMs()).toJson()
                )
            }
        }
        foregroundHostPort.updateNotification()
    }

    override fun onDisconnected(reason: String?) {
        pingSchedulerPort.stop()
        isPeerListening = false
        isPeerWatchingVideo = true
        // Clear activeTransport BEFORE stopSharingMyAudio so we never write to a dead transport
        activeTransport = null
        stopSharingMyAudio(notifyPeer = false)
        playbackSession.stop()
        videoFrameSink?.onVideoStopped()
        _txLevel.value = 0f
        _rxLevel.value = 0f
        _videoStats.value = VideoStats()

        _uiState.update {
            it.copy(
                connectionState = ConnectionState.Idle,
                discoveredPeers = emptyList(),
                qrPayloadString = null,
                isLocalHotspotActive = false,
                hotspotSsid = null,
                hotspotPassphrase = null,
                isSharingMyAudio = false,
                isSharingMyScreen = false,
                isPeerSharingAudio = false,
                isPeerSharingScreen = false,
                peerVideoWidth = 0,
                peerVideoHeight = 0,
                isListeningToPeer = false,
                pingMs = null,
                statusMessage = reason ?: "已中斷連線"
            )
        }
        stopForegroundIfIdle()
    }

    override fun onControlReceived(json: String) {
        when (val cmd = ControlCommand.parse(json)) {
            is ControlCommand.ShareState -> {
                val peerHasVideo = cmd.sharing && cmd.video
                _uiState.update { state ->
                    state.copy(
                        isPeerSharingAudio = cmd.sharing,
                        isPeerSharingScreen = peerHasVideo,
                        peerVideoWidth = if (peerHasVideo) state.peerVideoWidth else 0,
                        peerVideoHeight = if (peerHasVideo) state.peerVideoHeight else 0,
                        peerAudioSource = cmd.source,
                        peerSourceDetail = cmd.detail,
                        statusMessage = if (cmd.sharing) {
                            val label = cmd.detail.ifBlank { cmd.source.label }
                            if (peerHasVideo) {
                                "對方正在投放畫面與「$label」"
                            } else {
                                "對方正在分享「$label」，可隨時開啟收聽"
                            }
                        } else {
                            "對方已停止分享"
                        }
                    )
                }
                if (!cmd.sharing) {
                    playbackSession.stop()
                    videoFrameSink?.onVideoStopped()
                } else if (!peerHasVideo) {
                    videoFrameSink?.onVideoStopped()
                }
            }
            is ControlCommand.ListenState -> {
                isPeerListening = cmd.listening
                _uiState.update { state ->
                    state.copy(
                        statusMessage = if (cmd.listening) {
                            "對方已開啟收聽你的音訊"
                        } else {
                            "對方目前已靜音（已自動暫停傳送省電）"
                        }
                    )
                }
            }
            is ControlCommand.WatchVideoState -> {
                isPeerWatchingVideo = cmd.watching
                if (cmd.watching) {
                    activeVideoEncoder?.requestSyncFrame()
                }
            }
            is ControlCommand.RequestKeyFrame -> {
                activeVideoEncoder?.requestSyncFrame()
            }
            is ControlCommand.Ping -> {
                activeTransport?.sendControl(ControlCommand.Pong(cmd.sentAtMs).toJson())
            }
            is ControlCommand.Pong -> {
                val rtt = (elapsedRealtimeMs() - cmd.sentAtMs).coerceAtLeast(1L)
                _uiState.update { it.copy(pingMs = rtt) }
            }
            null -> Unit
        }
    }

    override fun onAudioStreamReceived(inputStream: InputStream) {
        playbackSession.setVolume(_uiState.value.peerVolume)
        playbackSession.setListening(_uiState.value.isListeningToPeer)
        playbackSession.start(
            inputStream = inputStream,
            sinkFactory = audioSinkFactory,
            beforeLoop = audioThreadPriorityHook
        )
        _uiState.update { it.copy(isPeerSharingAudio = true) }
    }

    override fun onVideoFrameReceived(packet: ByteArray) {
        val state = _uiState.value
        if (!state.isWatchingPeerScreen) return
        val decoded = VideoWireCodec.decode(packet)
        if (decoded != null &&
            (!state.isPeerSharingScreen || state.peerVideoWidth != decoded.width || state.peerVideoHeight != decoded.height)
        ) {
            _uiState.update {
                it.copy(
                    isPeerSharingScreen = true,
                    peerVideoWidth = decoded.width,
                    peerVideoHeight = decoded.height
                )
            }
        }
        videoFrameSink?.onVideoFrame(packet)
    }

    override fun onVideoSendCongested() {
        activeVideoEncoder?.onCongestion()
    }

    override fun onVideoStopped() {
        videoFrameSink?.onVideoStopped()
        _uiState.update {
            it.copy(
                isPeerSharingScreen = false,
                peerVideoWidth = 0,
                peerVideoHeight = 0
            )
        }
    }

    override fun onError(message: String) {
        reportStatusMessage(message)
    }
    // endregion

    private fun resolvedDeviceName(): String =
        _uiState.value.deviceName.ifBlank { defaultDeviceName }

    private fun ensureForeground(includeMediaProjection: Boolean) {
        foregroundHostPort.ensureForeground(includeMediaProjection)
        isForegroundActive = true
    }

    private fun stopForegroundIfIdle() {
        if (isForegroundActive) {
            foregroundHostPort.stopForeground()
            isForegroundActive = false
        }
    }
}
