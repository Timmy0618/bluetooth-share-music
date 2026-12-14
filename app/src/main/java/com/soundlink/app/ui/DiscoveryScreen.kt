package com.soundlink.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.soundlink.app.BuildConfig
import com.soundlink.app.R
import com.soundlink.app.model.ConnectionState
import com.soundlink.app.model.DiscoveredPeer
import com.soundlink.app.model.SessionUiState
import com.soundlink.app.model.TransportMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun DiscoveryScreen(
    state: SessionUiState,
    hasModePermissions: Boolean,
    actions: DiscoveryActions,
    isNearbySupported: Boolean = true
) {
    val colors = MaterialTheme.colorScheme
    var targetAddress by rememberSaveable {
        mutableStateOf(if (BuildConfig.DEBUG) "10.0.2.2:45678" else "")
    }
    var showQrDialog by rememberSaveable { mutableStateOf(false) }

    val isSearching = state.connectionState is ConnectionState.Searching
    val connectingState = state.connectionState as? ConnectionState.Connecting

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        val isExpanded = maxWidth >= 600.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = if (isExpanded) 1040.dp else 600.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (!hasModePermissions) {
                PermissionBannerCard(onGrant = actions::requestPermissions)
            }

            if (connectingState != null) {
                ConnectingBannerCard(
                    peerName = connectingState.peerName,
                    visibleName = state.visibleName,
                    onCancel = actions::cancelConnecting
                )
            }

            if (isExpanded) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        QrHeroCard(
                            onShowQr = {
                                actions.prepareQrHost(false)
                                showQrDialog = true
                            },
                            onScanQr = actions::scanQrCode
                        )
                        DeviceAndModeCard(
                            deviceName = state.deviceName,
                            transportMode = state.transportMode,
                            onDeviceNameChange = actions::updateDeviceName,
                            onSelectMode = actions::selectMode
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        TransportModeContent(
                            state = state,
                            isSearching = isSearching,
                            isNearbySupported = isNearbySupported,
                            targetAddress = targetAddress,
                            onTargetAddressChange = { targetAddress = it },
                            actions = actions
                        )
                    }
                }
            } else {
                QrHeroCard(
                    onShowQr = {
                        actions.prepareQrHost(false)
                        showQrDialog = true
                    },
                    onScanQr = actions::scanQrCode
                )
                DeviceAndModeCard(
                    deviceName = state.deviceName,
                    transportMode = state.transportMode,
                    onDeviceNameChange = actions::updateDeviceName,
                    onSelectMode = actions::selectMode
                )
                TransportModeContent(
                    state = state,
                    isSearching = isSearching,
                    isNearbySupported = isNearbySupported,
                    targetAddress = targetAddress,
                    onTargetAddressChange = { targetAddress = it },
                    actions = actions
                )
            }
        }
    }

    // Smart QR Host Dialog
    if (showQrDialog) {
        val qrString = state.qrPayloadString
        val qrBitmap by produceState<Bitmap?>(initialValue = null, key1 = qrString) {
            value = withContext(Dispatchers.Default) {
                qrString?.let { QrCodeBitmapGenerator.generate(it, 512) }
            }
        }
        AlertDialog(
            onDismissRequest = { showQrDialog = false },
            title = { Text(stringResource(R.string.qr_dialog_title)) },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    if (qrBitmap != null) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White)
                                .padding(12.dp)
                        ) {
                            Image(
                                bitmap = qrBitmap!!.asImageBitmap(),
                                contentDescription = stringResource(R.string.qr_code_content_description),
                                modifier = Modifier
                                    .sizeIn(maxWidth = 210.dp, maxHeight = 210.dp)
                                    .fillMaxWidth(0.75f)
                                    .aspectRatio(1f)
                            )
                        }
                    } else {
                        CircularProgressIndicator()
                    }

                    state.visibleName?.let {
                        Text(
                            text = stringResource(R.string.visible_name, it),
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Text(
                        text = if (state.isLocalHotspotActive) {
                            stringResource(
                                R.string.qr_status_hotspot_active,
                                state.hotspotSsid.orEmpty()
                            )
                        } else {
                            stringResource(
                                R.string.qr_status_lan_only,
                                state.localIpAddress,
                                state.lanPort
                            )
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.isLocalHotspotActive) colors.secondary else colors.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.surfaceContainerHigh)
                            .toggleable(
                                value = state.isLocalHotspotActive,
                                role = Role.Switch,
                                onValueChange = { enabled ->
                                    if (enabled) actions.prepareQrHost(true) else actions.stopLocalHotspot()
                                }
                            )
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.qr_hotspot_toggle_title),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = stringResource(R.string.qr_hotspot_toggle_subtitle),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = state.isLocalHotspotActive,
                            onCheckedChange = null
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showQrDialog = false }) {
                    Text(stringResource(R.string.action_close))
                }
            }
        )
    }

    val pending = (state.connectionState as? ConnectionState.PendingConfirmation)?.pending
    if (pending != null) {
        AlertDialog(
            onDismissRequest = actions::rejectPending,
            title = { Text(stringResource(R.string.pairing_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.pairing_dialog_request, pending.peerName))
                    state.visibleName?.let {
                        Text(
                            text = stringResource(R.string.visible_name, it),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = stringResource(R.string.pairing_dialog_auth_code, pending.authDigits),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.primary
                    )
                    Text(
                        text = stringResource(R.string.pairing_dialog_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                if (pending.localAccepted) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite }
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            text = stringResource(R.string.pairing_waiting_peer),
                            color = colors.primary
                        )
                    }
                } else {
                    Button(onClick = actions::acceptPending) {
                        Text(stringResource(R.string.pairing_accept))
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = actions::rejectPending) {
                    Text(stringResource(R.string.pairing_reject))
                }
            }
        )
    }
}

@Composable
private fun PermissionBannerCard(onGrant: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.tertiaryContainer),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Warning,
                    contentDescription = null,
                    tint = colors.onTertiaryContainer
                )
                Text(
                    text = stringResource(R.string.permission_banner_message),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onTertiaryContainer
                )
            }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = onGrant) {
                Text(
                    text = stringResource(R.string.action_grant),
                    color = colors.onTertiaryContainer,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun ConnectingBannerCard(
    peerName: String,
    visibleName: String?,
    onCancel: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.primaryContainer),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.5.dp,
                    color = colors.onPrimaryContainer
                )
                Column {
                    Text(
                        text = stringResource(R.string.connecting_to_peer, peerName),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onPrimaryContainer
                    )
                    if (visibleName != null) {
                        Text(
                            text = stringResource(R.string.visible_name, visibleName),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onPrimaryContainer
                        )
                    }
                    Text(
                        text = stringResource(R.string.connecting_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onPrimaryContainer.copy(alpha = 0.8f)
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = onCancel) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    color = colors.onPrimaryContainer
                )
            }
        }
    }
}

@Composable
private fun QrHeroCard(
    onShowQr: () -> Unit,
    onScanQr: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerHigh),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.QrCode2,
                    contentDescription = null,
                    tint = colors.secondary
                )
                Text(
                    text = stringResource(R.string.qr_card_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() }
                )
            }
            Text(
                text = stringResource(R.string.qr_card_description),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onShowQr,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Rounded.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.action_show_qr),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Button(
                    onClick = onScanQr,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.secondary,
                        contentColor = colors.onSecondary
                    )
                ) {
                    Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.action_scan_qr),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceAndModeCard(
    deviceName: String,
    transportMode: TransportMode,
    onDeviceNameChange: (String) -> Unit,
    onSelectMode: (TransportMode) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        OutlinedTextField(
            value = deviceName,
            onValueChange = onDeviceNameChange,
            label = { Text(stringResource(R.string.label_device_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.label_manual_transport),
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSurfaceVariant
            )
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = transportMode == TransportMode.LAN,
                    onClick = { onSelectMode(TransportMode.LAN) },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3)
                ) {
                    Text(
                        text = stringResource(R.string.transport_lan),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                SegmentedButton(
                    selected = transportMode == TransportMode.WIFI_DIRECT,
                    onClick = { onSelectMode(TransportMode.WIFI_DIRECT) },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3)
                ) {
                    Text(
                        text = stringResource(R.string.transport_wifi_direct),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                SegmentedButton(
                    selected = transportMode == TransportMode.NEARBY,
                    onClick = { onSelectMode(TransportMode.NEARBY) },
                    shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3)
                ) {
                    Text(
                        text = stringResource(R.string.transport_nearby),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun TransportModeContent(
    state: SessionUiState,
    isSearching: Boolean,
    isNearbySupported: Boolean,
    targetAddress: String,
    onTargetAddressChange: (String) -> Unit,
    actions: DiscoveryActions
) {
    if (isSearching && state.visibleName != null) {
        VisibleNameCard(
            visibleName = state.visibleName,
            hint = if (state.transportMode == TransportMode.WIFI_DIRECT && state.visibleName != state.deviceName) {
                stringResource(R.string.visible_name_hint_wifi_direct, state.deviceName)
            } else {
                stringResource(R.string.visible_name_hint)
            }
        )
    }
    when (state.transportMode) {
        TransportMode.LAN -> LanSection(
            isListening = isSearching,
            localIp = state.localIpAddress,
            port = state.lanPort,
            discoveredPeers = state.discoveredPeers,
            targetAddress = targetAddress,
            onTargetAddressChange = onTargetAddressChange,
            onStartListening = actions::startSearch,
            onStopListening = actions::stopSearch,
            onConnectPeer = actions::connectPeer,
            onConnectAddress = { actions.connectPeer(targetAddress) }
        )
        TransportMode.WIFI_DIRECT -> PeerScanSection(
            title = stringResource(R.string.wifi_direct_title),
            description = stringResource(R.string.wifi_direct_description),
            icon = Icons.Rounded.WifiTethering,
            isSearching = isSearching,
            peers = state.discoveredPeers,
            onStartSearch = actions::startSearch,
            onStopSearch = actions::stopSearch,
            onConnectPeer = actions::connectPeer
        )
        TransportMode.NEARBY -> if (isNearbySupported) {
            PeerScanSection(
                title = stringResource(R.string.nearby_title),
                description = stringResource(R.string.nearby_description),
                icon = Icons.AutoMirrored.Rounded.BluetoothSearching,
                isSearching = isSearching,
                peers = state.discoveredPeers,
                onStartSearch = actions::startSearch,
                onStopSearch = actions::stopSearch,
                onConnectPeer = actions::connectPeer
            )
        } else {
            NearbyUnavailableCard(
                onSwitchToWifiDirect = { actions.selectMode(TransportMode.WIFI_DIRECT) }
            )
        }
    }
}

@Composable
private fun VisibleNameCard(visibleName: String, hint: String) {
    val colors = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.secondaryContainer),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = stringResource(R.string.visible_name, visibleName),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSecondaryContainer
            )
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSecondaryContainer
            )
        }
    }
}

@Composable
private fun NearbyUnavailableCard(onSwitchToWifiDirect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainer),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.nearby_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = stringResource(R.string.nearby_gms_unavailable_description),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
            Button(
                onClick = onSwitchToWifiDirect,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Rounded.WifiTethering, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.action_switch_to_wifi_direct))
            }
        }
    }
}

@Composable
private fun PeerScanSection(
    title: String,
    description: String,
    icon: ImageVector,
    isSearching: Boolean,
    peers: List<DiscoveredPeer>,
    onStartSearch: () -> Unit,
    onStopSearch: () -> Unit,
    onConnectPeer: (String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainer),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )

            if (!isSearching) {
                Button(
                    onClick = onStartSearch,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(icon, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.action_start_discovery))
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = colors.primary
                        )
                        Text(
                            text = stringResource(R.string.status_scanning_peers),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.primary
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = onStopSearch) {
                        Text(stringResource(R.string.action_stop))
                    }
                }
            }

            PeerList(peers = peers, onConnectPeer = onConnectPeer)
        }
    }
}

@Composable
private fun LanSection(
    isListening: Boolean,
    localIp: String,
    port: Int,
    discoveredPeers: List<DiscoveredPeer>,
    targetAddress: String,
    onTargetAddressChange: (String) -> Unit,
    onStartListening: () -> Unit,
    onStopListening: () -> Unit,
    onConnectPeer: (String) -> Unit,
    onConnectAddress: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainer),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = stringResource(R.string.lan_discovery_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = stringResource(R.string.lan_discovery_description, localIp, port),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )

            if (!isListening) {
                Button(
                    onClick = onStartListening,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Rounded.Lan, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.action_start_lan_discovery))
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = colors.secondary
                        )
                        Text(
                            text = stringResource(R.string.status_lan_discovering, port),
                            color = colors.secondary,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = onStopListening) {
                        Text(stringResource(R.string.action_stop))
                    }
                }
            }

            PeerList(peers = discoveredPeers, onConnectPeer = onConnectPeer)
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainer),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(
                    if (BuildConfig.DEBUG) R.string.manual_ip_title_debug else R.string.manual_ip_title
                ),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }
            )
            OutlinedTextField(
                value = targetAddress,
                onValueChange = onTargetAddressChange,
                label = { Text(stringResource(R.string.label_target_ip_port)) },
                placeholder = { Text(stringResource(R.string.placeholder_target_ip_port)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (BuildConfig.DEBUG) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(
                        onClick = { onTargetAddressChange("10.0.2.2:$port") },
                        label = { Text(stringResource(R.string.chip_emulator_default, port)) }
                    )
                }
            }
            Button(
                onClick = onConnectAddress,
                enabled = targetAddress.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.secondary,
                    contentColor = colors.onSecondary
                )
            ) {
                Icon(Icons.Rounded.Link, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.action_connect_now))
            }
        }
    }
}

@Composable
private fun PeerList(
    peers: List<DiscoveredPeer>,
    onConnectPeer: (String) -> Unit
) {
    if (peers.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.discovered_peers_heading),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant
        )
        peers.forEach { peer ->
            val connectLabel = stringResource(R.string.a11y_connect_to_peer, peer.name)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surfaceContainerHigh)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = connectLabel
                    ) { onConnectPeer(peer.id) }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(colors.secondaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Devices,
                            contentDescription = null,
                            tint = colors.onSecondaryContainer,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            text = peer.name,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = peer.id,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.action_connect),
                    color = colors.primary,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
