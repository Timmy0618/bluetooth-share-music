package com.soundlink.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.GraphicEq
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.soundlink.app.BuildConfig
import com.soundlink.app.model.ConnectionState
import com.soundlink.app.model.DiscoveredPeer
import com.soundlink.app.model.QrCodeBitmapGenerator
import com.soundlink.app.model.SessionUiState
import com.soundlink.app.model.TransportMode
import com.soundlink.app.ui.theme.AccentAmber
import com.soundlink.app.ui.theme.AccentCyan
import com.soundlink.app.ui.theme.AccentMint
import com.soundlink.app.ui.theme.SurfaceCard
import com.soundlink.app.ui.theme.SurfaceElevated
import com.soundlink.app.ui.theme.TextMuted

@Composable
fun DiscoveryScreen(
    state: SessionUiState,
    hasAllPermissions: Boolean,
    onRequestPermissions: () -> Unit,
    onModeChange: (TransportMode) -> Unit,
    onDeviceNameChange: (String) -> Unit,
    onStartSearch: () -> Unit,
    onStopSearch: () -> Unit,
    onConnectPeer: (String) -> Unit,
    onCancelConnecting: () -> Unit,
    onAcceptPending: () -> Unit,
    onRejectPending: () -> Unit,
    onPrepareQrHost: (withLocalHotspot: Boolean) -> Unit,
    onStopLocalHotspot: () -> Unit,
    onScanQrCode: () -> Unit
) {
    var targetAddress by rememberSaveable { mutableStateOf("10.0.2.2:45678") }
    var showQrDialog by remember { mutableStateOf(false) }

    val isSearching = state.connectionState is ConnectionState.Searching
    val connectingState = state.connectionState as? ConnectionState.Connecting

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Header
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(AccentCyan.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.GraphicEq,
                    contentDescription = null,
                    tint = AccentCyan,
                    modifier = Modifier.size(28.dp)
                )
            }
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "SoundLink",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.labelSmall,
                        color = AccentCyan,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(AccentCyan.copy(alpha = 0.14f))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
                Text(
                    text = "雙向即時音訊分享 · 掃碼自動建立最佳連線",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted
                )
            }
        }

        // Missing permissions warning banner
        if (!hasAllPermissions) {
            Card(
                colors = CardDefaults.cardColors(containerColor = AccentAmber.copy(alpha = 0.14f)),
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
                            tint = AccentAmber
                        )
                        Text(
                            text = "尚未授予全部必要權限（藍牙 / 附近裝置 / 定位 / 錄音 / 相機），可能導致無法連線。",
                            style = MaterialTheme.typography.bodySmall,
                            color = AccentAmber
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = onRequestPermissions) {
                        Text("授予", color = AccentAmber, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Connecting progress banner
        if (connectingState != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = AccentCyan.copy(alpha = 0.14f)),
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
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.5.dp,
                            color = AccentCyan
                        )
                        Column {
                            Text(
                                text = "正在連線至 ${connectingState.peerName}...",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = AccentCyan
                            )
                            Text(
                                text = "自動建立最佳連線通道中，請稍候...",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted
                            )
                        }
                    }
                    TextButton(onClick = onCancelConnecting) {
                        Text("取消")
                    }
                }
            }
        }

        // Hero Card: Smart QR Code 1-Tap Auto-Connect
        Card(
            colors = CardDefaults.cardColors(containerColor = SurfaceElevated),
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
                        tint = AccentMint
                    )
                    Text(
                        text = "智慧 QR Code 一秒直連（最推薦）",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Text(
                    text = "掃碼後會自動優先走同 Wi-Fi 低延遲直連；若無共同 Wi-Fi 則自動切換至免流量本地熱點。",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            onPrepareQrHost(false)
                            showQrDialog = true
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("顯示 QR")
                    }
                    Button(
                        onClick = onScanQrCode,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentMint)
                    ) {
                        Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("掃碼連線")
                    }
                }
            }
        }

        // Device Name
        OutlinedTextField(
            value = state.deviceName,
            onValueChange = onDeviceNameChange,
            label = { Text("本機顯示名稱（自動記憶）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        // 3-Mode Transport Selector
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "或選擇手動連線方式",
                style = MaterialTheme.typography.labelLarge,
                color = TextMuted
            )
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = state.transportMode == TransportMode.LAN,
                    onClick = { onModeChange(TransportMode.LAN) },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3)
                ) {
                    Text("區域網", maxLines = 1)
                }
                SegmentedButton(
                    selected = state.transportMode == TransportMode.WIFI_DIRECT,
                    onClick = { onModeChange(TransportMode.WIFI_DIRECT) },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3)
                ) {
                    Text("Wi-Fi 直連", maxLines = 1)
                }
                SegmentedButton(
                    selected = state.transportMode == TransportMode.NEARBY,
                    onClick = { onModeChange(TransportMode.NEARBY) },
                    shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3)
                ) {
                    Text("Nearby", maxLines = 1)
                }
            }
        }

        when (state.transportMode) {
            TransportMode.LAN -> LanSection(
                isListening = isSearching,
                localIp = state.localIpAddress,
                port = state.lanPort,
                discoveredPeers = state.discoveredPeers,
                targetAddress = targetAddress,
                onTargetAddressChange = { targetAddress = it },
                onStartListening = onStartSearch,
                onStopListening = onStopSearch,
                onConnectPeer = onConnectPeer,
                onConnectAddress = { onConnectPeer(targetAddress) }
            )
            TransportMode.WIFI_DIRECT -> PeerScanSection(
                title = "原生 Wi-Fi Direct 直連（免外網、免熱點）",
                description = "直接透過 Android 系統 Wi-Fi Direct 建立點對點高頻寬連線，不經 Google Nearby，低延遲且穩定。請在兩支手機同時點開始掃描。",
                icon = Icons.Rounded.WifiTethering,
                isSearching = isSearching,
                peers = state.discoveredPeers,
                onStartSearch = onStartSearch,
                onStopSearch = onStopSearch,
                onConnectPeer = onConnectPeer
            )
            TransportMode.NEARBY -> PeerScanSection(
                title = "Google Nearby 無網路直連",
                description = "透過藍牙探索並自動升級為 Wi-Fi Direct。請確認兩支手機皆已開啟藍牙與系統定位。",
                icon = Icons.AutoMirrored.Rounded.BluetoothSearching,
                isSearching = isSearching,
                peers = state.discoveredPeers,
                onStartSearch = onStartSearch,
                onStopSearch = onStopSearch,
                onConnectPeer = onConnectPeer
            )
        }
    }

    // Smart QR Host Dialog
    if (showQrDialog) {
        val qrString = state.qrPayloadString
        val qrBitmap = remember(qrString) {
            qrString?.let { QrCodeBitmapGenerator.generate(it, 512) }
        }
        AlertDialog(
            onDismissRequest = { showQrDialog = false },
            title = { Text("讓另一台手機掃描此 QR Code") },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (qrBitmap != null) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White)
                                .padding(12.dp)
                        ) {
                            Image(
                                bitmap = qrBitmap.asImageBitmap(),
                                contentDescription = "SoundLink QR Code",
                                modifier = Modifier.size(210.dp)
                            )
                        }
                    } else {
                        CircularProgressIndicator()
                    }

                    Text(
                        text = if (state.isLocalHotspotActive) {
                            "已包含免流量本地熱點 (${state.hotspotSsid}) 與區域網位址"
                        } else {
                            "區域網位址：${state.localIpAddress}:${state.lanPort}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.isLocalHotspotActive) AccentMint else TextMuted
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(SurfaceElevated)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "無共同 Wi-Fi？開啟本地熱點",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "免行動流量，掃碼自動連入",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted
                            )
                        }
                        Switch(
                            checked = state.isLocalHotspotActive,
                            onCheckedChange = { enabled ->
                                if (enabled) onPrepareQrHost(true) else onStopLocalHotspot()
                            }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showQrDialog = false }) {
                    Text("關閉")
                }
            }
        )
    }

    val pending = (state.connectionState as? ConnectionState.PendingConfirmation)?.pending
    if (pending != null) {
        AlertDialog(
            onDismissRequest = onRejectPending,
            title = { Text("確認裝置配對") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("裝置「${pending.peerName}」請求連線。")
                    Text(
                        text = "核對碼：${pending.authDigits}",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = AccentCyan
                    )
                    Text(
                        text = "請確認兩台手機畫面顯示的核對碼相同後再同意。",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted
                    )
                }
            },
            confirmButton = {
                if (pending.localAccepted) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(end = 8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("等待對方確認...", color = AccentCyan)
                    }
                } else {
                    Button(onClick = onAcceptPending) {
                        Text("同意連線")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = onRejectPending) {
                    Text("拒絕")
                }
            }
        )
    }
}

@Composable
private fun PeerScanSection(
    title: String,
    description: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    isSearching: Boolean,
    peers: List<DiscoveredPeer>,
    onStartSearch: () -> Unit,
    onStopSearch: () -> Unit,
    onConnectPeer: (String) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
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
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted
            )

            if (!isSearching) {
                Button(
                    onClick = onStartSearch,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(icon, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("開始探索附近裝置")
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = AccentCyan
                        )
                        Text(
                            text = "正在掃描附近裝置...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = AccentCyan
                        )
                    }
                    OutlinedButton(onClick = onStopSearch) {
                        Text("停止")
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
    Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "同 Wi-Fi / 熱點自動發現（免輸入 IP）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "本機位址：$localIp:$port。兩台連同一個 Wi-Fi 或熱點時，按下方按鈕會自動發現對方並開放連入。",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted
            )

            if (!isListening) {
                Button(
                    onClick = onStartListening,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Rounded.Lan, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("開啟自動發現與等待連線")
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = AccentMint
                        )
                        Text(
                            text = "自動發現中 · Port $port",
                            color = AccentMint,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    OutlinedButton(onClick = onStopListening) {
                        Text("停止")
                    }
                }
            }

            PeerList(peers = discoveredPeers, onConnectPeer = onConnectPeer)
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "手動輸入 IP 直連（或模擬器測試）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            OutlinedTextField(
                value = targetAddress,
                onValueChange = onTargetAddressChange,
                label = { Text("對方 IP:Port") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    onClick = { onTargetAddressChange("10.0.2.2:$port") },
                    label = { Text("模擬器預設 10.0.2.2:$port") }
                )
            }
            Button(
                onClick = onConnectAddress,
                enabled = targetAddress.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AccentMint)
            ) {
                Icon(Icons.Rounded.Link, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("立即連線")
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
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "發現的裝置（點擊即可連線）",
            style = MaterialTheme.typography.labelMedium,
            color = TextMuted
        )
        peers.forEach { peer ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(SurfaceElevated)
                    .clickable { onConnectPeer(peer.id) }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(AccentMint.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Devices,
                            contentDescription = null,
                            tint = AccentMint,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(peer.name, fontWeight = FontWeight.Medium)
                        Text(
                            text = peer.id,
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted
                        )
                    }
                }
                Text(
                    text = "連線",
                    color = AccentCyan,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
