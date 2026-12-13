package com.soundlink.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.projection.MediaProjectionManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.soundlink.app.MainActivity
import com.soundlink.app.audio.AudioCodec
import com.soundlink.app.audio.RemoteAudioPlayer
import com.soundlink.app.audio.SystemAudioCapturer
import com.soundlink.app.audio.TestToneCapturer
import com.soundlink.app.model.AudioSourceType
import com.soundlink.app.model.ConnectionState
import com.soundlink.app.model.ControlCommand
import com.soundlink.app.model.DiscoveredPeer
import com.soundlink.app.model.PendingConnection
import com.soundlink.app.model.SessionUiState
import com.soundlink.app.model.ShareableApp
import com.soundlink.app.model.TransportMode
import com.soundlink.app.transport.LanTcpTransport
import com.soundlink.app.transport.NearbyTransport
import com.soundlink.app.transport.PeerTransport
import com.soundlink.app.transport.TransportListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.InputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

class AudioShareService : Service(), TransportListener {

    companion object {
        private const val CHANNEL_ID = "soundlink_session_channel"
        private const val NOTIFICATION_ID = 1001
        private const val PREFS_NAME = "soundlink_prefs"
        private const val KEY_DEVICE_NAME = "device_name"
    }

    inner class LocalBinder : Binder() {
        fun getService(): AudioShareService = this@AudioShareService
    }

    private val binder = LocalBinder()

    private val _uiState = MutableStateFlow(
        SessionUiState(localIpAddress = resolveLocalIpv4())
    )
    val uiState: StateFlow<SessionUiState> = _uiState.asStateFlow()

    private var activeTransport: PeerTransport? = null
    private lateinit var systemAudioCapturer: SystemAudioCapturer
    private lateinit var testToneCapturer: TestToneCapturer
    private lateinit var remoteAudioPlayer: RemoteAudioPlayer

    private var isForegroundActive = false
    private val pingScheduler = Executors.newSingleThreadScheduledExecutor()
    private var pingTask: ScheduledFuture<*>? = null
    private var localMutedByApp = false
    private var savedLocalMediaVolume: Int? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val savedName = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_DEVICE_NAME, null)
            ?.takeIf { it.isNotBlank() }
        if (savedName != null) {
            _uiState.update { it.copy(deviceName = savedName) }
        }
        systemAudioCapturer = SystemAudioCapturer(
            onLevel = { level -> _uiState.update { it.copy(txLevel = level) } },
            onError = { msg ->
                stopSharingMyAudio()
                _uiState.update { it.copy(statusMessage = msg) }
            }
        )
        testToneCapturer = TestToneCapturer(
            onLevel = { level -> _uiState.update { it.copy(txLevel = level) } }
        )
        remoteAudioPlayer = RemoteAudioPlayer(
            onLevel = { level -> _uiState.update { it.copy(rxLevel = level) } }
        )
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopPingLoop()
        restoreLocalSpeakerIfMuted()
        disconnect()
        pingScheduler.shutdownNow()
        super.onDestroy()
    }

    fun setTransportMode(mode: TransportMode) {
        if (_uiState.value.connectionState is ConnectionState.Connected) return
        stopSearching()
        _uiState.update {
            it.copy(
                transportMode = mode,
                discoveredPeers = emptyList(),
                localIpAddress = resolveLocalIpv4(),
                statusMessage = null
            )
        }
    }

    fun setDeviceName(name: String) {
        val cleaned = name.take(24)
        _uiState.update { it.copy(deviceName = cleaned) }
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DEVICE_NAME, cleaned)
            .apply()
    }

    fun setSelectedShareApps(apps: List<ShareableApp>) {
        _uiState.update { it.copy(selectedShareApps = apps) }
    }

    fun setPlayLocalAudioWhileSharing(playLocal: Boolean) {
        _uiState.update { it.copy(playLocalAudioWhileSharing = playLocal) }
        if (_uiState.value.isSharingMyAudio && _uiState.value.myAudioSource == AudioSourceType.SYSTEM_AUDIO) {
            applyLocalSpeakerMute(!playLocal)
        }
    }

    fun setAudioCodec(codec: AudioCodec) {
        _uiState.update { it.copy(audioCodec = codec) }
    }

    fun startSearching() {
        stopSearching()
        ensureForeground(includeMediaProjection = false)

        val state = _uiState.value
        val transport = createTransport(state.transportMode)
        activeTransport = transport

        _uiState.update {
            it.copy(
                connectionState = ConnectionState.Searching,
                discoveredPeers = emptyList(),
                localIpAddress = resolveLocalIpv4(),
                statusMessage = if (state.transportMode == TransportMode.LAN) {
                    "已開啟區域網等待連線（埠號 ${state.lanPort}）"
                } else {
                    "正在透過近場無網路探索附近裝置..."
                }
            )
        }
        transport.startDiscoveryAndAdvertising(state.deviceName.ifBlank { SessionUiState.defaultDeviceName() })
    }

    fun stopSearching() {
        if (_uiState.value.connectionState !is ConnectionState.Connected) {
            activeTransport?.stopDiscoveryAndAdvertising()
            activeTransport = null
            _uiState.update {
                it.copy(
                    connectionState = ConnectionState.Idle,
                    discoveredPeers = emptyList()
                )
            }
            stopForegroundIfIdle()
        }
    }

    fun connectToPeer(peerId: String) {
        ensureForeground(includeMediaProjection = false)
        val state = _uiState.value
        val peerName = state.discoveredPeers.firstOrNull { it.id == peerId }?.name ?: peerId
        val transport = activeTransport ?: createTransport(state.transportMode).also {
            activeTransport = it
        }
        _uiState.update {
            it.copy(
                connectionState = ConnectionState.Connecting(peerId, peerName),
                statusMessage = "正在連線至 $peerName..."
            )
        }
        transport.connectToPeer(peerId, state.deviceName.ifBlank { SessionUiState.defaultDeviceName() })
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

    fun startSharingSystemAudio(resultCode: Int, data: Intent) {
        if (_uiState.value.connectionState !is ConnectionState.Connected) {
            _uiState.update { it.copy(statusMessage = "請先連線另一台裝置再分享音訊") }
            return
        }
        stopSharingMyAudio()

        ensureForeground(includeMediaProjection = true)
        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = projectionManager.getMediaProjection(resultCode, data)
        if (projection == null) {
            _uiState.update { it.copy(statusMessage = "無法取得系統音訊擷取權限") }
            return
        }

        val outStream = activeTransport?.openAudioSendStream()
        if (outStream == null) {
            projection.stop()
            _uiState.update { it.copy(statusMessage = "無法建立音訊傳輸通道") }
            return
        }

        val selectedApps = _uiState.value.selectedShareApps
        val targetUids = selectedApps.map { it.uid }.toSet()
        val detailLabel = if (selectedApps.isEmpty()) {
            "全部系統聲音"
        } else {
            selectedApps.joinToString("、") { it.label }
        }

        systemAudioCapturer.start(projection, outStream, targetUids, _uiState.value.audioCodec)
        applyLocalSpeakerMute(!_uiState.value.playLocalAudioWhileSharing)
        activeTransport?.sendControl(
            ControlCommand.ShareState(
                sharing = true,
                source = AudioSourceType.SYSTEM_AUDIO,
                detail = detailLabel
            ).toJson()
        )
        _uiState.update {
            it.copy(
                isSharingMyAudio = true,
                myAudioSource = AudioSourceType.SYSTEM_AUDIO,
                statusMessage = "正在分享：$detailLabel"
            )
        }
        updateNotification()
    }

    fun startSharingTestTone() {
        if (_uiState.value.connectionState !is ConnectionState.Connected) {
            _uiState.update { it.copy(statusMessage = "請先連線另一台裝置再分享音訊") }
            return
        }
        stopSharingMyAudio()
        ensureForeground(includeMediaProjection = false)

        val outStream = activeTransport?.openAudioSendStream()
        if (outStream == null) {
            _uiState.update { it.copy(statusMessage = "無法建立音訊傳輸通道") }
            return
        }

        testToneCapturer.start(outStream, _uiState.value.audioCodec)
        activeTransport?.sendControl(
            ControlCommand.ShareState(sharing = true, source = AudioSourceType.TEST_TONE).toJson()
        )
        _uiState.update {
            it.copy(
                isSharingMyAudio = true,
                myAudioSource = AudioSourceType.TEST_TONE,
                statusMessage = "正在分享內建測試音源"
            )
        }
        updateNotification()
    }

    fun stopSharingMyAudio() {
        restoreLocalSpeakerIfMuted()
        systemAudioCapturer.stop()
        testToneCapturer.stop()
        activeTransport?.closeAudioSendStream()

        if (_uiState.value.isSharingMyAudio) {
            activeTransport?.sendControl(
                ControlCommand.ShareState(sharing = false, source = _uiState.value.myAudioSource).toJson()
            )
        }

        _uiState.update {
            it.copy(
                isSharingMyAudio = false,
                txLevel = 0f
            )
        }
        if (isForegroundActive) {
            updateNotification()
        }
    }

    fun setListeningToPeer(listening: Boolean) {
        remoteAudioPlayer.setListening(listening)
        activeTransport?.sendControl(ControlCommand.ListenState(listening).toJson())
        _uiState.update { it.copy(isListeningToPeer = listening) }
        if (isForegroundActive) {
            updateNotification()
        }
    }

    fun setPeerVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        remoteAudioPlayer.setVolume(clamped)
        _uiState.update { it.copy(peerVolume = clamped) }
    }

    fun disconnect() {
        stopPingLoop()
        stopSharingMyAudio()
        remoteAudioPlayer.stop()
        activeTransport?.disconnect()
        activeTransport = null

        _uiState.update {
            it.copy(
                connectionState = ConnectionState.Idle,
                discoveredPeers = emptyList(),
                isSharingMyAudio = false,
                isPeerSharingAudio = false,
                isListeningToPeer = false,
                pingMs = null,
                txLevel = 0f,
                rxLevel = 0f
            )
        }
        stopForegroundIfIdle()
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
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

    override fun onConnectionInitiated(pending: PendingConnection) {
        _uiState.update {
            it.copy(connectionState = ConnectionState.PendingConfirmation(pending))
        }
    }

    override fun onConnected(peerId: String, peerName: String, mode: TransportMode) {
        remoteAudioPlayer.setListening(false)
        _uiState.update {
            it.copy(
                connectionState = ConnectionState.Connected(peerId, peerName, mode),
                discoveredPeers = emptyList(),
                isPeerSharingAudio = false,
                isListeningToPeer = false,
                pingMs = null,
                statusMessage = "已連線至 $peerName"
            )
        }
        startPingLoop()
        updateNotification()
    }

    override fun onDisconnected(reason: String?) {
        stopPingLoop()
        stopSharingMyAudio()
        remoteAudioPlayer.stop()
        activeTransport = null
        _uiState.update {
            it.copy(
                connectionState = ConnectionState.Idle,
                discoveredPeers = emptyList(),
                isSharingMyAudio = false,
                isPeerSharingAudio = false,
                isListeningToPeer = false,
                pingMs = null,
                txLevel = 0f,
                rxLevel = 0f,
                statusMessage = reason ?: "已中斷連線"
            )
        }
        stopForegroundIfIdle()
    }

    override fun onControlReceived(json: String) {
        when (val cmd = ControlCommand.parse(json)) {
            is ControlCommand.ShareState -> {
                _uiState.update { state ->
                    state.copy(
                        isPeerSharingAudio = cmd.sharing,
                        peerAudioSource = cmd.source,
                        peerSourceDetail = cmd.detail,
                        statusMessage = if (cmd.sharing) {
                            val label = cmd.detail.ifBlank { cmd.source.label }
                            "對方正在分享「$label」，可隨時開啟收聽"
                        } else {
                            "對方已停止分享音訊"
                        }
                    )
                }
                if (!cmd.sharing) {
                    remoteAudioPlayer.stop()
                }
            }
            is ControlCommand.ListenState -> {
                _uiState.update { state ->
                    state.copy(
                        statusMessage = if (cmd.listening) {
                            "對方已開啟收聽你的音訊"
                        } else {
                            "對方目前已靜音"
                        }
                    )
                }
            }
            is ControlCommand.Ping -> {
                activeTransport?.sendControl(ControlCommand.Pong(cmd.sentAtMs).toJson())
            }
            is ControlCommand.Pong -> {
                val rtt = (SystemClock.elapsedRealtime() - cmd.sentAtMs).coerceAtLeast(1L)
                _uiState.update { it.copy(pingMs = rtt) }
            }
            null -> Unit
        }
    }

    override fun onAudioStreamReceived(inputStream: InputStream) {
        remoteAudioPlayer.setVolume(_uiState.value.peerVolume)
        remoteAudioPlayer.setListening(_uiState.value.isListeningToPeer)
        remoteAudioPlayer.start(inputStream)
        _uiState.update { it.copy(isPeerSharingAudio = true) }
    }

    override fun onError(message: String) {
        _uiState.update { it.copy(statusMessage = message) }
    }
    // endregion

    private fun startPingLoop() {
        stopPingLoop()
        pingTask = pingScheduler.scheduleWithFixedDelay(
            {
                if (_uiState.value.connectionState is ConnectionState.Connected) {
                    activeTransport?.sendControl(
                        ControlCommand.Ping(SystemClock.elapsedRealtime()).toJson()
                    )
                }
            },
            300L,
            2000L,
            TimeUnit.MILLISECONDS
        )
    }

    private fun stopPingLoop() {
        pingTask?.cancel(false)
        pingTask = null
    }

    private fun applyLocalSpeakerMute(shouldMute: Boolean) {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (shouldMute) {
            if (!localMutedByApp) {
                savedLocalMediaVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                localMutedByApp = true
            }
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
        } else {
            restoreLocalSpeakerIfMuted()
        }
    }

    private fun restoreLocalSpeakerIfMuted() {
        if (!localMutedByApp) return
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
        savedLocalMediaVolume?.let { vol ->
            if (vol > 0) {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, vol, 0)
            }
        }
        savedLocalMediaVolume = null
        localMutedByApp = false
    }

    private fun createTransport(mode: TransportMode): PeerTransport {
        return when (mode) {
            TransportMode.NEARBY -> NearbyTransport(this, this)
            TransportMode.LAN -> LanTcpTransport(_uiState.value.lanPort, this)
        }
    }

    private fun ensureForeground(includeMediaProjection: Boolean) {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val type = if (includeMediaProjection) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            }
            startForeground(NOTIFICATION_ID, notification, type)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        isForegroundActive = true
    }

    private fun updateNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun stopForegroundIfIdle() {
        if (isForegroundActive) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForegroundActive = false
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "SoundLink 音訊連線",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "維持近場連線與背景音訊分享"
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val state = _uiState.value
        val contentText = when (val conn = state.connectionState) {
            is ConnectionState.Connected -> {
                val tx = if (state.isSharingMyAudio) "分享中" else "未分享"
                val rx = if (state.isListeningToPeer) "收聽中" else "已靜音"
                "已連線 ${conn.peerName} · $tx / $rx"
            }
            is ConnectionState.Searching -> "正在尋找附近裝置..."
            else -> "SoundLink 音訊分享待命中"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("SoundLink")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .build()
    }

    private fun resolveLocalIpv4(): String {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return "127.0.0.1"
            for (iface in interfaces.toList()) {
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        return addr.hostAddress ?: continue
                    }
                }
            }
            "127.0.0.1"
        } catch (_: Exception) {
            "127.0.0.1"
        }
    }
}
