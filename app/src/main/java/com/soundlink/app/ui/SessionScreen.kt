package com.soundlink.app.ui

import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ScreenShare
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.soundlink.app.audio.AudioCodec
import com.soundlink.app.model.ConnectionState
import com.soundlink.app.model.SessionUiState
import com.soundlink.app.model.ShareableApp
import com.soundlink.app.model.TransportMode
import com.soundlink.app.ui.theme.AccentAmber
import com.soundlink.app.ui.theme.AccentCyan
import com.soundlink.app.ui.theme.AccentMint
import com.soundlink.app.ui.theme.AccentRose
import com.soundlink.app.ui.theme.SurfaceCard
import com.soundlink.app.ui.theme.SurfaceElevated
import com.soundlink.app.ui.theme.TextMuted
import com.soundlink.app.video.VideoPreset
import com.soundlink.app.video.VideoStats
import kotlinx.coroutines.flow.StateFlow

@Composable
fun SessionScreen(
    state: SessionUiState,
    txLevelFlow: StateFlow<Float>,
    rxLevelFlow: StateFlow<Float>,
    videoStatsFlow: StateFlow<VideoStats>,
    connected: ConnectionState.Connected,
    installedApps: List<ShareableApp>,
    actions: SessionActions
) {
    var showAppPicker by remember { mutableStateOf(false) }
    var isFullscreenVideo by remember { mutableStateOf(false) }
    val videoAspectRatio = remember(state.peerVideoWidth, state.peerVideoHeight) {
        if (state.peerVideoWidth > 0 && state.peerVideoHeight > 0) {
            (state.peerVideoWidth.toFloat() / state.peerVideoHeight.toFloat()).coerceIn(0.42f, 2.4f)
        } else {
            16f / 9f
        }
    }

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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = when (connected.mode) {
                                    TransportMode.NEARBY -> "Nearby 近場"
                                    TransportMode.WIFI_DIRECT -> "Wi-Fi Direct 直連"
                                    TransportMode.LAN -> "區域網 / 熱點直連"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted
                            )
                            val ping = state.pingMs
                            val pingColor = when {
                                ping == null -> TextMuted
                                ping < 60L -> AccentMint
                                ping <= 150L -> AccentAmber
                                else -> AccentRose
                            }
                            Text(
                                text = if (ping != null) "Ping ${ping}ms" else "Ping --",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = pingColor,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(pingColor.copy(alpha = 0.14f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = actions::disconnect,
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

        // Card 0: Peer Screen Cast (Chromecast-style live video viewer when peer shares screen)
        if (state.isPeerSharingScreen) {
            Card(
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Tv,
                                contentDescription = null,
                                tint = if (state.isWatchingPeerScreen) AccentCyan else TextMuted
                            )
                            Column {
                                Text(
                                    text = "對方的投影畫面",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                val dimLabel = if (state.peerVideoWidth > 0 && state.peerVideoHeight > 0) {
                                    "${state.peerVideoWidth}×${state.peerVideoHeight} · 點擊畫面可全螢幕"
                                } else {
                                    "正在等待對方畫面..."
                                }
                                Text(
                                    text = if (state.isWatchingPeerScreen) dimLabel else "已暫停觀看畫面（省電中）",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (state.isWatchingPeerScreen) AccentCyan else TextMuted
                                )
                                if (state.isWatchingPeerScreen) {
                                    IsolatedVideoStatsBadge(
                                        statsFlow = videoStatsFlow,
                                        textColor = TextMuted
                                    )
                                }
                            }
                        }
                        if (state.isWatchingPeerScreen) {
                            IconButton(onClick = { isFullscreenVideo = true }) {
                                Icon(
                                    imageVector = Icons.Rounded.Fullscreen,
                                    contentDescription = "全螢幕觀看",
                                    tint = AccentCyan
                                )
                            }
                        }
                        Switch(
                            checked = state.isWatchingPeerScreen,
                            onCheckedChange = { watching ->
                                if (!watching) isFullscreenVideo = false
                                actions.toggleWatchPeerScreen(watching)
                            }
                        )
                    }

                    if (state.isWatchingPeerScreen && !isFullscreenVideo) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 180.dp, max = 380.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.Black)
                                .clickable { isFullscreenVideo = true },
                            contentAlignment = Alignment.Center
                        ) {
                            VideoSurfaceViewport(
                                aspectRatio = videoAspectRatio,
                                attach = actions::attachVideoSurface,
                                detach = actions::detachVideoSurface,
                                modifier = Modifier
                                    .heightIn(max = 380.dp)
                                    .aspectRatio(videoAspectRatio)
                            )
                        }
                    }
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
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (state.isListeningToPeer) {
                                Icons.Rounded.Headphones
                            } else {
                                Icons.AutoMirrored.Rounded.VolumeOff
                            },
                            contentDescription = null,
                            tint = if (state.isListeningToPeer) AccentMint else TextMuted
                        )
                        Column {
                            Text(
                                text = "收聽對方的音訊",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            val peerLabel = state.peerSourceDetail.ifBlank { state.peerAudioSource.label }
                            Text(
                                text = when {
                                    state.isPeerSharingAudio && state.isListeningToPeer ->
                                        "正在播放：$peerLabel"
                                    state.isPeerSharingAudio ->
                                        "對方正在分享「$peerLabel」（目前靜音，開啟開關即可收聽）"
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
                        onCheckedChange = actions::toggleListenPeer
                    )
                }

                IsolatedAudioLevelMeter(
                    levelFlow = rxLevelFlow,
                    activeColor = if (state.isListeningToPeer) AccentMint else AccentAmber
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                        contentDescription = null,
                        tint = TextMuted,
                        modifier = Modifier.size(20.dp)
                    )
                    Slider(
                        value = state.peerVolume,
                        onValueChange = actions::changePeerVolume,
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

        // Card 2: My Audio (Share specific App(s), all system audio, or built-in test tone)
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
                        val activeDetail = if (state.selectedShareApps.isEmpty()) {
                            "全部系統聲音（自動排除本 App 防回音）"
                        } else {
                            "指定 App：${state.selectedShareApps.joinToString("、") { it.label }}"
                        }
                        Text(
                            text = if (state.isSharingMyAudio) {
                                "傳送中：${state.myAudioSource.label}"
                            } else {
                                activeDetail
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.isSharingMyAudio) AccentCyan else TextMuted
                        )
                    }
                }

                IsolatedAudioLevelMeter(
                    levelFlow = txLevelFlow,
                    activeColor = AccentCyan
                )

                // Toggle: whether this phone's own speaker plays audio while sharing
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(SurfaceElevated)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "分享時本手機同時播放聲音",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = if (state.playLocalAudioWhileSharing) {
                                "本手機與對方會同時放出聲音"
                            } else {
                                "本手機靜音，僅由對方播放（停止分享自動恢復）"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.playLocalAudioWhileSharing) TextMuted else AccentAmber
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = state.playLocalAudioWhileSharing,
                        onCheckedChange = actions::togglePlayLocalWhileSharing
                    )
                }

                // Toggle: Share screen along with audio (Chromecast-style)
                val videoSupported = connected.mode != TransportMode.NEARBY
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(SurfaceElevated)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ScreenShare,
                            contentDescription = null,
                            tint = if (state.shareScreenWithAudio && videoSupported) AccentCyan else TextMuted,
                            modifier = Modifier.size(20.dp)
                        )
                        Column {
                            Text(
                                text = "同時分享畫面（像 Chromecast）",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = when {
                                    !videoSupported -> "藍牙/近場頻寬不足，請改用區域網、QR Code 或 Wi-Fi Direct"
                                    state.shareScreenWithAudio -> "硬體 H.264 投影：${state.videoPreset.label}"
                                    else -> "僅分享聲音（開啟後可連同畫面一起即時投放）"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = when {
                                    !videoSupported -> AccentAmber
                                    state.shareScreenWithAudio -> AccentCyan
                                    else -> TextMuted
                                }
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = state.shareScreenWithAudio && videoSupported,
                        enabled = videoSupported && !state.isSharingMyAudio,
                        onCheckedChange = actions::toggleShareScreen
                    )
                }

                if (!state.isSharingMyAudio && state.shareScreenWithAudio && videoSupported) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "畫面解析度與幀率",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextMuted
                        )
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            VideoPreset.entries.forEachIndexed { idx, preset ->
                                SegmentedButton(
                                    selected = state.videoPreset == preset,
                                    onClick = { actions.selectVideoPreset(preset) },
                                    shape = SegmentedButtonDefaults.itemShape(
                                        index = idx,
                                        count = VideoPreset.entries.size
                                    )
                                ) {
                                    Text(preset.shortLabel)
                                }
                            }
                        }
                    }
                }

                if (!state.isSharingMyAudio) {
                    // Audio quality / bandwidth mode selector
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "傳輸音質模式（已啟用 10ms 超低延遲與自動追趕）",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextMuted
                        )
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            SegmentedButton(
                                selected = state.audioCodec == AudioCodec.PCM_LOSSLESS,
                                onClick = { actions.selectAudioCodec(AudioCodec.PCM_LOSSLESS) },
                                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
                            ) {
                                Text("無損原音")
                            }
                            SegmentedButton(
                                selected = state.audioCodec == AudioCodec.ADPCM_LOW_BW,
                                onClick = { actions.selectAudioCodec(AudioCodec.ADPCM_LOW_BW) },
                                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
                            ) {
                                Text("極速省頻寬 4:1")
                            }
                        }
                    }

                    // Per-app selection row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(SurfaceElevated)
                            .clickable { showAppPicker = true }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Apps,
                                contentDescription = null,
                                tint = AccentCyan,
                                modifier = Modifier.size(20.dp)
                            )
                            Column {
                                Text(
                                    text = "音訊來源 App 範圍",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = if (state.selectedShareApps.isEmpty()) {
                                        "全部系統聲音（點擊可指定特定 App）"
                                    } else {
                                        state.selectedShareApps.joinToString("、") { it.label }
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Text(
                            text = "選擇 App",
                            color = AccentCyan,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Button(
                        onClick = actions::startShareSystemAudio,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.Cast, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            when {
                                state.shareScreenWithAudio && videoSupported && state.selectedShareApps.isEmpty() ->
                                    "投放畫面與系統聲音（全部 App）"
                                state.shareScreenWithAudio && videoSupported ->
                                    "投放畫面與 ${state.selectedShareApps.size} 個 App 聲音"
                                state.selectedShareApps.isEmpty() ->
                                    "分享本機系統聲音（全部 App）"
                                else ->
                                    "開始分享已選取的 ${state.selectedShareApps.size} 個 App 聲音"
                            }
                        )
                    }

                    OutlinedButton(
                        onClick = actions::startShareTestTone,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.MusicNote, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("分享內建測試音源（快速驗證用）")
                    }
                } else {
                    Button(
                        onClick = actions::stopShareMyAudio,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentRose)
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (state.isSharingMyScreen) "停止投放畫面與音訊" else "停止分享我的音訊")
                    }
                }
            }
        }
    }

    if (showAppPicker) {
        AppPickerDialog(
            installedApps = installedApps,
            initialSelected = state.selectedShareApps,
            onDismiss = { showAppPicker = false },
            onConfirm = { chosen ->
                actions.selectShareApps(chosen)
                showAppPicker = false
            }
        )
    }

    if (isFullscreenVideo && state.isPeerSharingScreen && state.isWatchingPeerScreen) {
        FullscreenVideoDialog(
            state = state,
            peerName = connected.peerName,
            aspectRatio = videoAspectRatio,
            videoStatsFlow = videoStatsFlow,
            actions = actions,
            onExit = { isFullscreenVideo = false }
        )
    }
}

@Composable
private fun IsolatedVideoStatsBadge(
    statsFlow: StateFlow<VideoStats>,
    textColor: Color
) {
    val stats by statsFlow.collectAsState()
    if (stats.fps > 0 || stats.droppedFrames > 0L) {
        val text = buildString {
            append("${stats.fps} fps · 解碼 ${stats.decodeMs}ms")
            if (stats.droppedFrames > 0L) {
                append(" · 跳幀 ${stats.droppedFrames}")
            }
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = textColor
        )
    }
}

@Composable
private fun VideoSurfaceViewport(
    aspectRatio: Float,
    attach: (Surface) -> Unit,
    detach: (Surface) -> Unit,
    modifier: Modifier = Modifier
) {
    AndroidView(
        factory = { ctx ->
            SurfaceView(ctx).apply {
                keepScreenOn = true
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) {
                        attach(holder.surface)
                    }

                    override fun surfaceChanged(
                        holder: SurfaceHolder,
                        format: Int,
                        width: Int,
                        height: Int
                    ) = Unit

                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                        detach(holder.surface)
                    }
                })
            }
        },
        modifier = modifier
    )
}

@Composable
private fun FullscreenVideoDialog(
    state: SessionUiState,
    peerName: String,
    aspectRatio: Float,
    videoStatsFlow: StateFlow<VideoStats>,
    actions: SessionActions,
    onExit: () -> Unit
) {
    var showOverlay by remember { mutableStateOf(true) }

    Dialog(
        onDismissRequest = onExit,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable { showOverlay = !showOverlay },
            contentAlignment = Alignment.Center
        ) {
            val containerRatio = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else 1f
            val matchHeightFirst = aspectRatio < containerRatio
            VideoSurfaceViewport(
                aspectRatio = aspectRatio,
                attach = actions::attachVideoSurface,
                detach = actions::detachVideoSurface,
                modifier = Modifier.aspectRatio(
                    ratio = aspectRatio,
                    matchHeightConstraintsFirst = matchHeightFirst
                )
            )

            if (showOverlay) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.6f))
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "$peerName · 畫面投影",
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold
                        )
                        val info = buildString {
                            if (state.peerVideoWidth > 0 && state.peerVideoHeight > 0) {
                                append("${state.peerVideoWidth}×${state.peerVideoHeight}")
                            }
                            state.pingMs?.let {
                                if (isNotEmpty()) append(" · ")
                                append("Ping ${it}ms")
                            }
                        }
                        if (info.isNotEmpty()) {
                            Text(
                                text = info,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.75f)
                            )
                        }
                        IsolatedVideoStatsBadge(
                            statsFlow = videoStatsFlow,
                            textColor = AccentCyan
                        )
                    }
                    IconButton(onClick = onExit) {
                        Icon(
                            imageVector = Icons.Rounded.FullscreenExit,
                            contentDescription = "離開全螢幕",
                            tint = Color.White
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.6f))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    IconButton(onClick = { actions.toggleListenPeer(!state.isListeningToPeer) }) {
                        Icon(
                            imageVector = if (state.isListeningToPeer) {
                                Icons.AutoMirrored.Rounded.VolumeUp
                            } else {
                                Icons.AutoMirrored.Rounded.VolumeOff
                            },
                            contentDescription = "切換對方聲音",
                            tint = if (state.isListeningToPeer) AccentMint else AccentRose
                        )
                    }
                    Slider(
                        value = state.peerVolume,
                        onValueChange = actions::changePeerVolume,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${(state.peerVolume * 100).toInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White
                    )
                }
            }
        }
    }
}

@Composable
private fun IsolatedAudioLevelMeter(
    levelFlow: StateFlow<Float>,
    activeColor: androidx.compose.ui.graphics.Color
) {
    val level by levelFlow.collectAsState()
    AudioLevelMeter(level = level, activeColor = activeColor)
}

@Composable
private fun AppPickerDialog(
    installedApps: List<ShareableApp>,
    initialSelected: List<ShareableApp>,
    onDismiss: () -> Unit,
    onConfirm: (List<ShareableApp>) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedPackages by remember {
        mutableStateOf(initialSelected.map { it.packageName }.toSet())
    }

    val filteredApps = remember(installedApps, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) installedApps
        else installedApps.filter {
            it.label.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("選擇要分享音訊的 App") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "勾選特定 App 只會傳送該 App 的聲音；不勾選任何項目則分享全部系統聲音。",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted
                )
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("搜尋 App 名稱...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(filteredApps, key = { it.packageName }) { app ->
                        val checked = app.packageName in selectedPackages
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    selectedPackages = if (checked) {
                                        selectedPackages - app.packageName
                                    } else {
                                        selectedPackages + app.packageName
                                    }
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isChecked ->
                                    selectedPackages = if (isChecked) {
                                        selectedPackages + app.packageName
                                    } else {
                                        selectedPackages - app.packageName
                                    }
                                }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = app.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = app.packageName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val chosen = installedApps.filter { it.packageName in selectedPackages }
                    onConfirm(chosen)
                }
            ) {
                Text(
                    if (selectedPackages.isEmpty()) "使用全部系統聲音" else "套用 (${selectedPackages.size})"
                )
            }
        },
        dismissButton = {
            Row {
                if (selectedPackages.isNotEmpty()) {
                    TextButton(onClick = { selectedPackages = emptySet() }) {
                        Text("清除")
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("取消")
                }
            }
        }
    )
}
