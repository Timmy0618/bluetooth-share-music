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
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.soundlink.app.MainActivity
import com.soundlink.app.audio.AudioRecordFrameSource
import com.soundlink.app.audio.AudioTrackSink
import com.soundlink.app.model.AudioSourceType
import com.soundlink.app.model.ConnectionState
import com.soundlink.app.model.SessionUiState
import com.soundlink.app.model.TransportMode
import com.soundlink.app.session.AudioSessionController
import com.soundlink.app.session.DevicePrefsPort
import com.soundlink.app.session.ForegroundHostPort
import com.soundlink.app.session.LocalSpeakerPort
import com.soundlink.app.session.PingSchedulerPort
import com.soundlink.app.session.TransportFactory
import com.soundlink.app.transport.LanConnectivityTransport
import com.soundlink.app.transport.LocalHotspotHelper
import com.soundlink.app.transport.NearbyTransport
import com.soundlink.app.transport.NsdDiscoveryManager
import com.soundlink.app.transport.PeerTransport
import com.soundlink.app.transport.TransportListener
import com.soundlink.app.transport.WifiDirectTransport
import com.soundlink.app.video.ScreenVideoDecoder
import com.soundlink.app.video.ScreenVideoEncoder
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Thin Android Service adapter binding platform APIs (AudioManager, MediaProjection,
 * SharedPreferences, Notifications, Transports) to the pure-JVM [AudioSessionController].
 */
class AudioShareService : Service() {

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

    lateinit var controller: AudioSessionController
        private set

    lateinit var videoDecoder: ScreenVideoDecoder
        private set

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()

        val defaultModelName = Build.MODEL?.takeIf { it.isNotBlank() } ?: SessionUiState.DEFAULT_DEVICE_NAME
        val prefsPort = AndroidDevicePrefsAdapter(this)
        val speakerPort = AndroidLocalSpeakerAdapter(this)
        val foregroundPort = AndroidForegroundAdapter()
        val pingPort = ScheduledPingAdapter()
        val transportFactory = object : TransportFactory {
            override fun create(mode: TransportMode, lanPort: Int, listener: TransportListener): PeerTransport {
                return when (mode) {
                    TransportMode.NEARBY -> NearbyTransport(this@AudioShareService, listener)
                    TransportMode.WIFI_DIRECT -> WifiDirectTransport(this@AudioShareService, lanPort, listener)
                    TransportMode.LAN -> LanConnectivityTransport(
                        listenPort = lanPort,
                        listener = listener,
                        nsdPort = NsdDiscoveryManager(this@AudioShareService),
                        hotspotPort = LocalHotspotHelper(this@AudioShareService),
                        localIpProvider = ::resolveLocalIpv4
                    )
                }
            }
        }

        videoDecoder = ScreenVideoDecoder(
            onRequestKeyFrame = {
                if (::controller.isInitialized) {
                    controller.requestPeerKeyFrame()
                }
            },
            onStats = { stats ->
                if (::controller.isInitialized) {
                    controller.updateVideoStats(stats)
                }
            }
        )

        controller = AudioSessionController(
            defaultDeviceName = defaultModelName,
            transportFactory = transportFactory,
            localSpeakerPort = speakerPort,
            devicePrefsPort = prefsPort,
            foregroundHostPort = foregroundPort,
            pingSchedulerPort = pingPort,
            audioSinkFactory = { AudioTrackSink() },
            localIpProvider = ::resolveLocalIpv4,
            elapsedRealtimeMs = { SystemClock.elapsedRealtime() },
            audioThreadPriorityHook = { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) },
            videoFrameSink = videoDecoder
        )
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onDestroy() {
        controller.destroy()
        super.onDestroy()
    }

    fun startSharingSystemAudio(resultCode: Int, data: Intent) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            controller.reportStatusMessage("系統音訊擷取需要 Android 10 以上，此裝置仍可正常作為收聽端")
            return
        }
        val state = controller.uiState.value
        val conn = state.connectionState as? ConnectionState.Connected
        if (conn == null) {
            controller.reportStatusMessage("請先連線另一台裝置再分享音訊")
            return
        }
        // Android 14+ requires MEDIA_PROJECTION foreground service type BEFORE getMediaProjection()
        startForegroundCompat(includeMediaProjection = true)

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = projectionManager.getMediaProjection(resultCode, data)
        if (projection == null) {
            controller.reportStatusMessage("無法取得系統音訊擷取權限")
            return
        }

        // Android 14+ requires registering a callback before creating a VirtualDisplay
        val projectionCallback = object : MediaProjection.Callback() {
            override fun onStop() {
                controller.stopSharingMyAudio(notifyPeer = true)
            }
        }
        projection.registerCallback(projectionCallback, mainHandler)

        val selectedApps = state.selectedShareApps
        val targetUids = selectedApps.map { it.uid }.toSet()
        val detailLabel = if (selectedApps.isEmpty()) {
            "全部系統聲音"
        } else {
            selectedApps.joinToString("、") { it.label }
        }

        val audioResult = AudioRecordFrameSource.open(projection, targetUids, ownsProjection = false)
        val frameSource = audioResult.getOrElse { err ->
            try { projection.unregisterCallback(projectionCallback) } catch (_: Exception) {}
            try { projection.stop() } catch (_: Exception) {}
            controller.reportStatusMessage(err.message ?: "無法啟動系統音訊擷取")
            return
        }

        val wantsScreen = state.shareScreenWithAudio && conn.mode != TransportMode.NEARBY
        val videoEncoder = if (wantsScreen) {
            val dm = resources.displayMetrics
            ScreenVideoEncoder.start(
                projection = projection,
                screenWidth = dm.widthPixels,
                screenHeight = dm.heightPixels,
                densityDpi = dm.densityDpi,
                preset = state.videoPreset,
                shouldSendVideo = { controller.canSendVideoToPeer() },
                onEncodedPacket = { packet -> controller.sendEncodedVideoPacket(packet) }
            ).getOrElse { err ->
                controller.reportStatusMessage("${err.message}，已自動切換為純音訊分享")
                null
            }
        } else {
            null
        }

        controller.startSharingAudio(
            sourceType = AudioSourceType.SYSTEM_AUDIO,
            frameSource = frameSource,
            detailLabel = detailLabel,
            includeMediaProjection = true,
            videoEncoder = videoEncoder,
            onStopped = {
                try { projection.unregisterCallback(projectionCallback) } catch (_: Exception) {}
                try { projection.stop() } catch (_: Exception) {}
            }
        )
    }

    private fun startForegroundCompat(includeMediaProjection: Boolean) {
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
        val state = if (::controller.isInitialized) controller.uiState.value else SessionUiState()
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

    private inner class AndroidForegroundAdapter : ForegroundHostPort {
        override fun ensureForeground(includeMediaProjection: Boolean) {
            startForegroundCompat(includeMediaProjection)
        }

        override fun updateNotification() {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, buildNotification())
        }

        override fun stopForeground() {
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
    }

    private class AndroidDevicePrefsAdapter(context: Context) : DevicePrefsPort {
        private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        override fun loadDeviceName(defaultName: String): String =
            prefs.getString(KEY_DEVICE_NAME, null)?.takeIf { it.isNotBlank() } ?: defaultName

        override fun saveDeviceName(name: String) {
            prefs.edit().putString(KEY_DEVICE_NAME, name).apply()
        }
    }

    private class AndroidLocalSpeakerAdapter(context: Context) : LocalSpeakerPort {
        private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        private var localMutedByApp = false
        private var savedLocalMediaVolume: Int? = null

        override fun setMuted(muted: Boolean) {
            if (muted) {
                if (!localMutedByApp) {
                    savedLocalMediaVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                    localMutedByApp = true
                }
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
            } else {
                restoreIfMuted()
            }
        }

        override fun restoreIfMuted() {
            if (!localMutedByApp) return
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
            savedLocalMediaVolume?.let { vol ->
                if (vol > 0) {
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, vol, 0)
                }
            }
            savedLocalMediaVolume = null
            localMutedByApp = false
        }
    }

    private class ScheduledPingAdapter : PingSchedulerPort {
        private val executor = Executors.newSingleThreadScheduledExecutor()
        private var task: ScheduledFuture<*>? = null

        override fun start(initialDelayMs: Long, periodMs: Long, action: () -> Unit) {
            stop()
            task = executor.scheduleWithFixedDelay(action, initialDelayMs, periodMs, TimeUnit.MILLISECONDS)
        }

        override fun stop() {
            task?.cancel(false)
            task = null
        }

        override fun shutdown() {
            stop()
            executor.shutdownNow()
        }
    }
}
