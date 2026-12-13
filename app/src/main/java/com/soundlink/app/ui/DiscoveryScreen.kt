package com.soundlink.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.rounded.Warning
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.soundlink.app.BuildConfig
import com.soundlink.app.model.ConnectionState
import com.soundlink.app.model.DiscoveredPeer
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
    onRejectPending: () -> Unit
) {
    var targetAddress by rememberSaveable { mutableStateOf("10.0.2.2:45678") }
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
                    text = "雙向即時音訊分享 · 連線後自由選擇收聽",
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
                            text = "尚未授予全部必要權限（藍牙 / 附近裝置 / 定位 / 音訊），可能導致無法連線。",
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
                                text = "等待對方回應配對請求（請確認雙方藍牙與定位皆已開啟）",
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

        // Device Name
        OutlinedTextField(
            value = state.deviceName,
            onValueChange = onDeviceNameChange,
            label = { Text("本機顯示名稱") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        // Transport Mode Selector
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "選擇連線方式",
                style = MaterialTheme.typography.labelLarge,
                color = TextMuted
            )
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = state.transportMode == TransportMode.NEARBY,
                    onClick = { onModeChange(TransportMode.NEARBY) },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    icon = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.BluetoothSearching,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                ) {
                    Text("近場無網路")
                }
                SegmentedButton(
                    selected = state.transportMode == TransportMode.LAN,
                    onClick = { onModeChange(TransportMode.LAN) },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    icon = {
                        Icon(
                            imageVector = Icons.Rounded.Lan,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                ) {
                    Text("區域網 / 模擬器")
                }
            }
        }

        if (state.transportMode == TransportMode.NEARBY) {
            NearbySection(
                isSearching = isSearching,
                peers = state.discoveredPeers,
                onStartSearch = onStartSearch,
                onStopSearch = onStopSearch,
                onConnectPeer = onConnectPeer
            )
        } else {
            LanSection(
                isListening = isSearching,
                localIp = state.localIpAddress,
                port = state.lanPort,
                targetAddress = targetAddress,
                onTargetAddressChange = { targetAddress = it },
                onStartListening = onStartSearch,
                onStopListening = onStopSearch,
                onConnectAddress = { onConnectPeer(targetAddress) }
            )
        }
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
private fun NearbySection(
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
                text = "實體手機免網路直連（Nearby Connections）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "透過藍牙自動發現並升級為高頻寬 Wi-Fi Direct，不需要連 Wi-Fi 或開行動網路。請在兩支實體 Android 手機上同時點擊開始探索。",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted
            )

            if (!isSearching) {
                Button(
                    onClick = onStartSearch,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.AutoMirrored.Rounded.BluetoothSearching, contentDescription = null)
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
                            text = "正在廣播並掃描附近裝置...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = AccentCyan
                        )
                    }
                    OutlinedButton(onClick = onStopSearch) {
                        Text("停止")
                    }
                }
            }

            if (peers.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "發現的裝置（點擊連線）",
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
                                        text = "ID: ${peer.id}",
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
        }
    }
}

@Composable
private fun LanSection(
    isListening: Boolean,
    localIp: String,
    port: Int,
    targetAddress: String,
    onTargetAddressChange: (String) -> Unit,
    onStartListening: () -> Unit,
    onStopListening: () -> Unit,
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
                text = "裝置 A：開啟等待連線",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "本機位址：$localIp:$port（若在模擬器上測試，請於 Mac 執行 adb -s <裝置A> forward tcp:$port tcp:$port）",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted
            )

            if (!isListening) {
                Button(
                    onClick = onStartListening,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("開啟等待對方連線（Port $port）")
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "等待連入中 · Port $port",
                        color = AccentMint,
                        fontWeight = FontWeight.Medium
                    )
                    OutlinedButton(onClick = onStopListening) {
                        Text("關閉等待")
                    }
                }
            }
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
                text = "裝置 B：主動連線至對方",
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
