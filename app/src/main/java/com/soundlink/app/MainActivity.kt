package com.soundlink.app

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.soundlink.app.audio.AudioCodec
import com.soundlink.app.model.ConnectionState
import com.soundlink.app.model.SessionUiState
import com.soundlink.app.model.ShareableApp
import com.soundlink.app.model.TransportMode
import com.soundlink.app.service.AudioShareService
import com.soundlink.app.transport.NearbyTransport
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
    private var permissionRevision by mutableIntStateOf(0)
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
    ) { grants ->
        permissionRevision++
        val action = pendingAfterPermissions
        pendingAfterPermissions = null
        val allGranted = grants.values.all { it }
        if (!allGranted) {
            audioService?.controller?.reportStatusMessage(getString(R.string.status_permissions_incomplete))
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
            audioService?.controller?.reportStatusMessage(getString(R.string.status_audio_capture_cancelled))
        }
    }

    private val qrScanLauncher = registerForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (!contents.isNullOrBlank()) {
            audioService?.controller?.connectViaQrCode(contents)
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val serviceIntent = Intent(this, AudioShareService::class.java)
        startService(serviceIntent)
        bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE)

        // Ask for everything up front on a fresh launch, but not again on rotation/recreation
        if (savedInstanceState == null) {
            requestPermissionsIfNeeded(allRuntimePermissions())
        }

        setContent {
            val darkTheme = isSystemInDarkTheme()
            DisposableEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                    navigationBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    }
                )
                onDispose {}
            }

            SoundLinkTheme(darkTheme = darkTheme) {
                val service = audioService
                val controller = service?.controller
                val uiState by (controller?.uiState?.collectAsStateWithLifecycle()
                    ?: remember { mutableStateOf(SessionUiState()) })
                var installedApps by remember { mutableStateOf<List<ShareableApp>>(emptyList()) }
                val snackbarHostState = remember { SnackbarHostState() }

                val isNearbySupported = remember { NearbyTransport.isGmsAvailable(this@MainActivity) }
                val hasModePermissions = remember(uiState.transportMode, permissionRevision, isNearbySupported) {
                    if (uiState.transportMode == TransportMode.NEARBY && !isNearbySupported) {
                        true
                    } else {
                        missingPermissions(permissionsForTransport(uiState.transportMode)).isEmpty()
                    }
                }

                val supportsSystemAudioShare = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

                // Load installed launchable apps off the main thread (only needed on Android 10+)
                LaunchedEffect(supportsSystemAudioShare) {
                    if (supportsSystemAudioShare) {
                        installedApps = withContext(Dispatchers.IO) { loadShareableApps() }
                    }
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
                        override fun requestPermissions() {
                            val mode = controller?.uiState?.value?.transportMode ?: TransportMode.LAN
                            requestPermissionsIfNeeded(permissionsForTransport(mode))
                        }

                        override fun selectMode(mode: TransportMode) {
                            controller?.setTransportMode(mode)
                        }

                        override fun updateDeviceName(name: String) {
                            controller?.setDeviceName(name)
                        }

                        override fun startSearch() {
                            val mode = controller?.uiState?.value?.transportMode ?: TransportMode.LAN
                            if (mode == TransportMode.NEARBY && !isNearbySupported) {
                                controller?.reportStatusMessage(getString(R.string.status_nearby_requires_gms))
                                return
                            }
                            requestPermissionsIfNeeded(permissionsForTransport(mode)) {
                                controller?.startSearching()
                            }
                        }

                        override fun stopSearch() {
                            controller?.stopSearching()
                        }

                        override fun connectPeer(peerId: String) {
                            controller?.connectToPeer(peerId)
                        }

                        override fun cancelConnecting() {
                            controller?.disconnect()
                        }

                        override fun acceptPending() {
                            controller?.acceptPendingConnection()
                        }

                        override fun rejectPending() {
                            controller?.rejectPendingConnection()
                        }

                        override fun prepareQrHost(withLocalHotspot: Boolean) {
                            if (withLocalHotspot) {
                                requestPermissionsIfNeeded(permissionsForLocalHotspot()) {
                                    controller?.prepareQrHost(true)
                                }
                            } else {
                                controller?.prepareQrHost(false)
                            }
                        }

                        override fun stopLocalHotspot() {
                            controller?.stopLocalHotspot()
                        }

                        override fun scanQrCode() = launchQrScanner()
                    }
                }

                val sessionActions = remember(service, controller) {
                    object : SessionActions {
                        override fun selectShareApps(apps: List<ShareableApp>) {
                            controller?.setSelectedShareApps(apps)
                        }

                        override fun selectAudioCodec(codec: AudioCodec) {
                            controller?.setAudioCodec(codec)
                        }

                        override fun togglePlayLocalWhileSharing(playLocal: Boolean) {
                            controller?.setPlayLocalAudioWhileSharing(playLocal)
                        }

                        override fun toggleShareScreen(enabled: Boolean) {
                            controller?.setShareScreenWithAudio(enabled)
                        }

                        override fun selectVideoPreset(preset: VideoPreset) {
                            controller?.setVideoPreset(preset)
                        }

                        override fun toggleWatchPeerScreen(watching: Boolean) {
                            controller?.setWatchingPeerScreen(watching)
                        }

                        override fun attachVideoSurface(surface: Surface) {
                            service?.videoDecoder?.attachSurface(surface)
                        }

                        override fun detachVideoSurface(surface: Surface) {
                            service?.videoDecoder?.detachSurface(surface)
                        }

                        override fun toggleListenPeer(listening: Boolean) {
                            controller?.setListeningToPeer(listening)
                        }

                        override fun changePeerVolume(volume: Float) {
                            controller?.setPeerVolume(volume)
                        }

                        override fun startShareSystemAudio() = requestSystemAudioCapture()
                        override fun startShareTestTone() {
                            controller?.startSharingTestTone()
                        }

                        override fun stopShareMyAudio() {
                            controller?.stopSharingMyAudio()
                        }

                        override fun disconnect() {
                            controller?.disconnect()
                        }
                    }
                }

                val connectedState = uiState.connectionState as? ConnectionState.Connected

                Scaffold(
                    topBar = {
                        if (connectedState != null) {
                            SessionTopAppBar(
                                connected = connectedState,
                                pingMs = uiState.pingMs,
                                onDisconnect = sessionActions::disconnect
                            )
                        } else {
                            DiscoveryTopAppBar()
                        }
                    },
                    snackbarHost = { SnackbarHost(snackbarHostState) }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        if (connectedState != null) {
                            val fallbackZero = remember { MutableStateFlow(0f) }
                            val fallbackStats = remember { MutableStateFlow(VideoStats()) }
                            SessionScreen(
                                state = uiState,
                                txLevelFlow = controller?.txLevel ?: fallbackZero,
                                rxLevelFlow = controller?.rxLevel ?: fallbackZero,
                                videoStatsFlow = controller?.videoStats ?: fallbackStats,
                                connected = connectedState,
                                installedApps = installedApps,
                                supportsSystemAudioShare = supportsSystemAudioShare,
                                actions = sessionActions
                            )
                        } else {
                            DiscoveryScreen(
                                state = uiState,
                                hasModePermissions = hasModePermissions,
                                isNearbySupported = isNearbySupported,
                                actions = discoveryActions
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        permissionRevision++
    }

    override fun onDestroy() {
        try {
            unbindService(serviceConnection)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    private fun requestPermissionsIfNeeded(
        permissions: List<String>,
        onDone: (() -> Unit)? = null
    ) {
        val missing = missingPermissions(permissions)
        if (missing.isEmpty()) {
            onDone?.invoke()
        } else {
            pendingAfterPermissions = onDone
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun requestSystemAudioCapture() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            audioService?.controller?.reportStatusMessage(
                getString(R.string.status_system_audio_requires_android_10)
            )
            return
        }
        requestPermissionsIfNeeded(permissionsForSystemAudio()) {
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
        requestPermissionsIfNeeded(listOf(Manifest.permission.CAMERA)) {
            startQrScanActivity()
        }
    }

    private fun startQrScanActivity() {
        val options = ScanOptions().apply {
            setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            setPrompt(getString(R.string.qr_scan_prompt))
            setBeepEnabled(false)
            setOrientationLocked(false)
        }
        qrScanLauncher.launch(options)
    }

    // NEARBY's list is a superset of the other transports and the local hotspot
    private fun allRuntimePermissions(): List<String> =
        permissionsForTransport(TransportMode.NEARBY) +
            permissionsForSystemAudio() +
            Manifest.permission.CAMERA

    private fun permissionsForSystemAudio(): List<String> = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun permissionsForTransport(mode: TransportMode): List<String> = when (mode) {
        TransportMode.LAN -> emptyList()
        TransportMode.WIFI_DIRECT -> buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
            } else {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
        }
        TransportMode.NEARBY -> buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_ADVERTISE)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }
    }

    private fun permissionsForLocalHotspot(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@androidx.compose.runtime.Composable
private fun DiscoveryTopAppBar() {
    val colors = MaterialTheme.colorScheme
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = colors.surface
        ),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = colors.onPrimaryContainer,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { heading() }
                        )
                        Text(
                            text = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onPrimaryContainer,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(colors.primaryContainer)
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = stringResource(R.string.app_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@androidx.compose.runtime.Composable
private fun SessionTopAppBar(
    connected: ConnectionState.Connected,
    pingMs: Long?,
    onDisconnect: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = colors.surfaceContainer
        ),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(colors.secondary)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.session_connected_peer, connected.peerName),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() }
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = when (connected.mode) {
                                TransportMode.NEARBY -> stringResource(R.string.mode_label_nearby)
                                TransportMode.WIFI_DIRECT -> stringResource(R.string.mode_label_wifi_direct)
                                TransportMode.LAN -> stringResource(R.string.mode_label_lan)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        val (pingBg, pingFg) = when {
                            pingMs == null -> colors.surfaceContainerHighest to colors.onSurfaceVariant
                            pingMs < 60L -> colors.secondaryContainer to colors.onSecondaryContainer
                            pingMs <= 150L -> colors.tertiaryContainer to colors.onTertiaryContainer
                            else -> colors.errorContainer to colors.onErrorContainer
                        }
                        Text(
                            text = if (pingMs != null) {
                                stringResource(R.string.ping_value, pingMs)
                            } else {
                                stringResource(R.string.ping_unknown)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = pingFg,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(pingBg)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        },
        actions = {
            OutlinedButton(
                onClick = onDisconnect,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error),
                modifier = Modifier.padding(end = 12.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.LinkOff,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.action_disconnect), maxLines = 1)
            }
        }
    )
}
