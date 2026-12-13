package com.soundlink.app

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.soundlink.app.model.ConnectionState
import com.soundlink.app.model.SessionUiState
import com.soundlink.app.model.ShareableApp
import com.soundlink.app.model.TransportMode
import com.soundlink.app.service.AudioShareService
import com.soundlink.app.ui.DiscoveryScreen
import com.soundlink.app.ui.SessionScreen
import com.soundlink.app.ui.theme.SoundLinkTheme

class MainActivity : ComponentActivity() {

    private var audioService by mutableStateOf<AudioShareService?>(null)
    private var pendingAfterPermissions: (() -> Unit)? = null

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val localBinder = binder as? AudioShareService.LocalBinder
            audioService = localBinder?.getService()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            audioService = null
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val action = pendingAfterPermissions
        pendingAfterPermissions = null
        if (results.values.all { it }) {
            action?.invoke()
        } else {
            audioService?.onError("部分權限未授予，可能影響近場探索或音訊擷取")
            action?.invoke()
        }
    }

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            audioService?.startSharingSystemAudio(result.resultCode, data)
        } else {
            audioService?.onError("已取消系統音訊擷取授權")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val serviceIntent = Intent(this, AudioShareService::class.java)
        startService(serviceIntent)
        bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE)

        setContent {
            SoundLinkTheme {
                val service = audioService
                val uiState by (service?.uiState?.collectAsState()
                    ?: remember { mutableStateOf(SessionUiState()) })
                val installedApps = remember { loadShareableApps() }
                val snackbarHostState = remember { SnackbarHostState() }

                LaunchedEffect(uiState.statusMessage) {
                    val msg = uiState.statusMessage
                    if (!msg.isNullOrBlank()) {
                        snackbarHostState.showSnackbar(msg)
                        service?.clearStatusMessage()
                    }
                }

                Scaffold(
                    snackbarHost = { SnackbarHost(snackbarHostState) }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        when (val conn = uiState.connectionState) {
                            is ConnectionState.Connected -> {
                                SessionScreen(
                                    state = uiState,
                                    connected = conn,
                                    installedApps = installedApps,
                                    onSelectedAppsChange = { service?.setSelectedShareApps(it) },
                                    onToggleListenPeer = { service?.setListeningToPeer(it) },
                                    onPeerVolumeChange = { service?.setPeerVolume(it) },
                                    onStartShareSystemAudio = { requestSystemAudioCapture() },
                                    onStartShareTestTone = { service?.startSharingTestTone() },
                                    onStopShareMyAudio = { service?.stopSharingMyAudio() },
                                    onDisconnect = { service?.disconnect() }
                                )
                            }
                            else -> {
                                DiscoveryScreen(
                                    state = uiState,
                                    onModeChange = { service?.setTransportMode(it) },
                                    onDeviceNameChange = { service?.setDeviceName(it) },
                                    onStartSearch = {
                                        if (uiState.transportMode == TransportMode.NEARBY) {
                                            ensurePermissions(requiredNearbyPermissions()) {
                                                service?.startSearching()
                                            }
                                        } else {
                                            ensurePermissions(requiredNotificationPermission()) {
                                                service?.startSearching()
                                            }
                                        }
                                    },
                                    onStopSearch = { service?.stopSearching() },
                                    onConnectPeer = { peerId -> service?.connectToPeer(peerId) },
                                    onAcceptPending = { service?.acceptPendingConnection() },
                                    onRejectPending = { service?.rejectPendingConnection() }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        try {
            unbindService(serviceConnection)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    private fun requestSystemAudioCapture() {
        val perms = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        ensurePermissions(perms) {
            val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjectionLauncher.launch(projectionManager.createScreenCaptureIntent())
        }
    }

    private fun ensurePermissions(permissions: List<String>, onGranted: () -> Unit) {
        val missing = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            onGranted()
        } else {
            pendingAfterPermissions = onGranted
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun requiredNotificationPermission(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun loadShareableApps(): List<ShareableApp> {
        val pm = packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(launcherIntent, 0)
        return resolved
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == packageName) return@mapNotNull null
                val uid = info.activityInfo?.applicationInfo?.uid ?: return@mapNotNull null
                val label = info.loadLabel(pm)?.toString()?.ifBlank { pkg } ?: pkg
                ShareableApp(packageName = pkg, label = label, uid = uid)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    private fun requiredNearbyPermissions(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.NEARBY_WIFI_DEVICES)
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_ADVERTISE)
            add(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }
}
