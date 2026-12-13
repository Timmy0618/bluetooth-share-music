package com.soundlink.app.ui

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.soundlink.app.model.ConnectionState
import com.soundlink.app.model.SessionUiState
import com.soundlink.app.model.TransportMode
import com.soundlink.app.ui.theme.AccentAmber
import com.soundlink.app.ui.theme.AccentCyan
import com.soundlink.app.ui.theme.AccentMint
import com.soundlink.app.ui.theme.AccentRose
import com.soundlink.app.ui.theme.SurfaceCard
import com.soundlink.app.ui.theme.SurfaceElevated
import com.soundlink.app.ui.theme.TextMuted

@Composable
fun SessionScreen(
    state: SessionUiState,
    connected: ConnectionState.Connected,
    onToggleListenPeer: (Boolean) -> Unit,
    onPeerVolumeChange: (Float) -> Unit,
    onStartShareSystemAudio: () -> Unit,
    onStartShareTestTone: () -> Unit,
    onStopShareMyAudio: () -> Unit,
    onDisconnect: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Connection header bar
        Card(
            colors = CardDefaults.cardColors(containerColor = SurfaceElevated),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(AccentMint)
                    )
                    Column {
                        Text(
                            text = "已連線：${connected.peerName}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (connected.mode == TransportMode.NEARBY) {
                                "近場無網路直連 (Nearby P2P)"
                            } else {
                                "區域網 / 模擬器直連 (LAN TCP)"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted
                        )
                    }
                }
                OutlinedButton(
                    onClick = onDisconnect,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentRose)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LinkOff,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("中斷")
                }
            }
        }

        // Card 1: Peer Audio (Choose whether to play the other device's audio)
        Card(
            colors = CardDefaults.cardColors(containerColor = SurfaceCard),
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (state.isListeningToPeer) Icons.Rounded.Headphones else Icons.Rounded.VolumeOff,
                            contentDescription = null,
                            tint = if (state.isListeningToPeer) AccentMint else TextMuted
                        )
                        Column {
                            Text(
                                text = "收聽對方的音訊",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = when {
                                    state.isPeerSharingAudio && state.isListeningToPeer ->
                                        "正在播放：${state.peerAudioSource.label}"
                                    state.isPeerSharingAudio ->
                                        "對方正在分享音訊（目前靜音，開啟開關即可收聽）"
                                    else ->
                                        "對方尚未開始分享音訊"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.isPeerSharingAudio) AccentAmber else TextMuted
                            )
                        }
                    }
                    Switch(
                        checked = state.isListeningToPeer,
                        onCheckedChange = onToggleListenPeer
                    )
                }

                AudioLevelMeter(
                    level = state.rxLevel,
                    activeColor = if (state.isListeningToPeer) AccentMint else AccentAmber
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VolumeUp,
                        contentDescription = null,
                        tint = TextMuted,
                        modifier = Modifier.size(20.dp)
                    )
                    Slider(
                        value = state.peerVolume,
                        onValueChange = onPeerVolumeChange,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${(state.peerVolume * 100).toInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextMuted
                    )
                }
            }
        }

        // Card 2: My Audio (Share my system audio or built-in test tone)
        Card(
            colors = CardDefaults.cardColors(containerColor = SurfaceCard),
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Cast,
                        contentDescription = null,
                        tint = if (state.isSharingMyAudio) AccentCyan else TextMuted
                    )
                    Column {
                        Text(
                            text = "分享我的音訊給對方",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (state.isSharingMyAudio) {
                                "傳送中：${state.myAudioSource.label}"
                            } else {
                                "選擇要傳送給對方的聲音來源"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.isSharingMyAudio) AccentCyan else TextMuted
                        )
                    }
                }

                AudioLevelMeter(
                    level = state.txLevel,
                    activeColor = AccentCyan
                )

                if (!state.isSharingMyAudio) {
                    Button(
                        onClick = onStartShareSystemAudio,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.Cast, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("分享本機系統聲音（YouTube / 遊戲等）")
                    }

                    OutlinedButton(
                        onClick = onStartShareTestTone,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.MusicNote, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("分享內建測試音源（快速驗證用）")
                    }
                } else {
                    Button(
                        onClick = onStopShareMyAudio,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentRose)
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("停止分享我的音訊")
                    }
                }
            }
        }
    }
}
