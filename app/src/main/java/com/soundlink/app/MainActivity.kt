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
import android.view.Surface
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
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.soundlink.app.audio.AudioCodec
import com.soundlink.app.model.ConnectionState
import com.soundlink.app.model.SessionUiState
import com.soundlink.app.model.ShareableApp
import com.soundlink.app.model.TransportMode
import com.soundlink.app.service.AudioShareService
import com.soundlink.app.ui.DiscoveryActions
import com.soundlink.app.ui.DiscoveryScreen
import com.soundlink.app.ui.SessionActions
import com.soundlink.app.ui.SessionScreen
import com.soundlink.app.ui.theme.SoundLinkTheme
import com.soundlink.app.video.VideoPreset
import com.soundlink.app.video.VideoStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private var audioService by mutableStateOf<AudioShareService?>(null)
    private var hasAllPermissions by mutableStateOf(false)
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
    ) { _ ->
        refreshPermissionState()
        val action = pendingAfterPermissions
        pendingAfterPermissions = null
        if (!hasAllPermissions) {
            audioService?.controller?.reportStatusMessage("部分權限尚未授予，可能無法使用近場連線或音訊擷取")
        }
        action?.invoke()
    }

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            audioService?.startSharingSystemAudio(result.resultCode, data)
        } else {
            audioService?.controller?.reportStatusMessage("已取消系統音訊擷取授權")
        }
    }

    private val qrScanLauncher = registerForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (!contents.isNullOrBlank()) {
            audioService?.controller?.connectViaQrCode(contents)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val serviceIntent = Intent(this, AudioShareService::class.java)
        startService(serviceIntent)
        bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE)

        // Request all required runtime permissions immediately on app launch
        refreshPermissionState()
        if (!hasAllPermissions) {
            requestAllStartupPermissions()
        }

        setContent {
            SoundLinkTheme {
                val service = audioService
                val controller = service?.controller
                val uiState by (controller?.uiState?.collectAsState()
                    ?: remember { mutableStateOf(SessionUiState()) })
                var installedApps by remember { mutableStateOf<List<ShareableApp>>(emptyList()) }
                val snackbarHostState = remember { SnackbarHostState() }

                // Load installed launchable apps off the main thread
                LaunchedEffect(Unit) {
                    installedApps = withContext(Dispatchers.IO) { loadShareableApps() }
                }

                LaunchedEffect(uiState.statusMessage) {
                    val msg = uiState.statusMessage
                    if (!msg.isNullOrBlank()) {
                        snackbarHostState.showSnackbar(msg)
                        controller?.clearStatusMessage()
                    }
                }

                val discoveryActions = remember(controller) {
                    object : DiscoveryActions {
                        override fun requestPermissions() = requestAllStartupPermissions()
                        override fun selectMode(mode: TransportMode) { controller?.setTransportMode(mode) }
                        override fun updateDeviceName(name: String) { controller?.setDeviceName(name) }
                        override fun startSearch() { controller?.startSearching() }
                        override fun stopSearch() { controller?.stopSearching() }
                        override fun connectPeer(peerId: String) { controller?.connectToPeer(peerId) }
                        override fun cancelConnecting() { controller?.disconnect() }
                        override fun acceptPending() { controller?.acceptPendingConnection() }
                        override fun rejectPending() { controller?.rejectPendingConnection() }
                        override fun prepareQrHost(withLocalHotspot: Boolean) { controller?.prepareQrHost(withLocalHotspot) }
                        override fun stopLocalHotspot() { controller?.stopLocalHotspot() }
                        override fun scanQrCode() = launchQrScanner()
                    }
                }

                val sessionActions = remember(service, controller) {
                    object : SessionActions {
                        override fun selectShareApps(apps: List<ShareableApp>) { controller?.setSelectedShareApps(apps) }
                        override fun selectAudioCodec(codec: AudioCodec) { controller?.setAudioCodec(codec) }
                        override fun togglePlayLocalWhileSharing(playLocal: Boolean) { controller?.setPlayLocalAudioWhileSharing(playLocal) }
                        override fun toggleShareScreen(enabled: Boolean) { controller?.setShareScreenWithAudio(enabled) }
                        override fun selectVideoPreset(preset: VideoPreset) { controller?.setVideoPreset(preset) }
                        override fun toggleWatchPeerScreen(watching: Boolean) { controller?.setWatchingPeerScreen(watching) }
                        override fun attachVideoSurface(surface: Surface) { service?.videoDecoder?.attachSurface(surface) }
                        override fun detachVideoSurface(surface: Surface) { service?.videoDecoder?.detachSurface(surface) }
                        override fun toggleListenPeer(listening: Boolean) { controller?.setListeningToPeer(listening) }
                        override fun changePeerVolume(volume: Float) { controller?.setPeerVolume(volume) }
                        override fun startShareSystemAudio() = requestSystemAudioCapture()
                        override fun startShareTestTone() { controller?.startSharingTestTone() }
                        override fun stopShareMyAudio() { controller?.stopSharingMyAudio() }
                        override fun disconnect() { controller?.disconnect() }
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
                                val fallbackZero = remember { MutableStateFlow(0f) }
                                val fallbackStats = remember { MutableStateFlow(VideoStats()) }
                                SessionScreen(
                                    state = uiState,
                                    txLevelFlow = controller?.txLevel ?: fallbackZero,
                                    rxLevelFlow = controller?.rxLevel ?: fallbackZero,
                                    videoStatsFlow = controller?.videoStats ?: fallbackStats,
                                    connected = conn,
                                    installedApps = installedApps,
                                    actions = sessionActions
                                )
                            }
                            else -> {
                                DiscoveryScreen(
                                    state = uiState,
                                    hasAllPermissions = hasAllPermissions,
                                    actions = discoveryActions
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionState()
    }

    override fun onDestroy() {
        try {
            unbindService(serviceConnection)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    private fun refreshPermissionState() {
        hasAllPermissions = missingPermissions(allRequiredPermissions()).isEmpty()
    }

    private fun requestAllStartupPermissions(onDone: (() -> Unit)? = null) {
        val missing = missingPermissions(allRequiredPermissions())
        if (missing.isEmpty()) {
            hasAllPermissions = true
            onDone?.invoke()
        } else {
            pendingAfterPermissions = onDone
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun requestSystemAudioCapture() {
        val missing = missingPermissions(listOf(Manifest.permission.RECORD_AUDIO))
        if (missing.isNotEmpty()) {
            pendingAfterPermissions = { launchMediaProjectionPrompt() }
            permissionLauncher.launch(missing.toTypedArray())
        } else {
            launchMediaProjectionPrompt()
        }
    }

    private fun launchMediaProjectionPrompt() {
        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(projectionManager.createScreenCaptureIntent())
    }

    private fun missingPermissions(permissions: List<String>): List<String> {
        return permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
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

    private fun launchQrScanner() {
        val missing = missingPermissions(listOf(Manifest.permission.CAMERA))
        if (missing.isNotEmpty()) {
            pendingAfterPermissions = { startQrScanActivity() }
            permissionLauncher.launch(missing.toTypedArray())
        } else {
            startQrScanActivity()
        }
    }

    private fun startQrScanActivity() {
        val options = ScanOptions().apply {
            setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            setPrompt("請掃描另一台手機的 SoundLink QR Code")
            setBeepEnabled(false)
            setOrientationLocked(false)
        }
        qrScanLauncher.launch(options)
    }

    private fun allRequiredPermissions(): List<String> = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        add(Manifest.permission.CAMERA)
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.NEARBY_WIFI_DEVICES)
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_ADVERTISE)
            add(Manifest.permission.BLUETOOTH_CONNECT)
        }
    }
}
