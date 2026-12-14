package com.soundlink.app.ui

import android.os.Build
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
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.soundlink.app.BuildConfig
import com.soundlink.app.R
import com.soundlink.app.audio.AudioCodec
import com.soundlink.app.model.ConnectionState
import com.soundlink.app.model.SessionUiState
import com.soundlink.app.model.ShareableApp
import com.soundlink.app.model.TransportMode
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
    actions: SessionActions,
    supportsSystemAudioShare: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
) {
    var showAppPicker by rememberSaveable { mutableStateOf(false) }
    var isFullscreenVideo by rememberSaveable { mutableStateOf(false) }
    val videoAspectRatio = remember(state.peerVideoWidth, state.peerVideoHeight) {
        if (state.peerVideoWidth > 0 && state.peerVideoHeight > 0) {
            (state.peerVideoWidth.toFloat() / state.peerVideoHeight.toFloat()).coerceIn(0.42f, 2.4f)
        } else {
            16f / 9f
        }
    }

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
                        if (state.isPeerSharingScreen) {
                            PeerScreenCastCard(
                                state = state,
                                videoAspectRatio = videoAspectRatio,
                                isFullscreenVideo = isFullscreenVideo,
                                videoStatsFlow = videoStatsFlow,
                                actions = actions,
                                onEnterFullscreen = { isFullscreenVideo = true },
                                onExitFullscreen = { isFullscreenVideo = false }
                            )
                        }
                        PeerAudioCard(
                            state = state,
                            rxLevelFlow = rxLevelFlow,
                            actions = actions
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        MyAudioShareCard(
                            state = state,
                            connected = connected,
                            txLevelFlow = txLevelFlow,
                            supportsSystemAudioShare = supportsSystemAudioShare,
                            actions = actions,
                            onOpenAppPicker = { showAppPicker = true }
                        )
                    }
                }
            } else {
                if (state.isPeerSharingScreen) {
                    PeerScreenCastCard(
                        state = state,
                        videoAspectRatio = videoAspectRatio,
                        isFullscreenVideo = isFullscreenVideo,
                        videoStatsFlow = videoStatsFlow,
                        actions = actions,
                        onEnterFullscreen = { isFullscreenVideo = true },
                        onExitFullscreen = { isFullscreenVideo = false }
                    )
                }
                PeerAudioCard(
                    state = state,
                    rxLevelFlow = rxLevelFlow,
                    actions = actions
                )
                MyAudioShareCard(
                    state = state,
                    connected = connected,
                    txLevelFlow = txLevelFlow,
                    supportsSystemAudioShare = supportsSystemAudioShare,
                    actions = actions,
                    onOpenAppPicker = { showAppPicker = true }
                )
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
private fun PeerScreenCastCard(
    state: SessionUiState,
    videoAspectRatio: Float,
    isFullscreenVideo: Boolean,
    videoStatsFlow: StateFlow<VideoStats>,
    actions: SessionActions,
    onEnterFullscreen: () -> Unit,
    onExitFullscreen: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainer),
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .toggleable(
                            value = state.isWatchingPeerScreen,
                            role = Role.Switch,
                            onValueChange = { watching ->
                                if (!watching) onExitFullscreen()
                                actions.toggleWatchPeerScreen(watching)
                            }
                        )
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tv,
                        contentDescription = null,
                        tint = if (state.isWatchingPeerScreen) colors.primary else colors.onSurfaceVariant
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.peer_screen_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.semantics { heading() }
                        )
                        val dimLabel = if (state.peerVideoWidth > 0 && state.peerVideoHeight > 0) {
                            stringResource(
                                R.string.peer_screen_dimensions,
                                state.peerVideoWidth,
                                state.peerVideoHeight
                            )
                        } else {
                            stringResource(R.string.peer_screen_waiting)
                        }
                        Text(
                            text = if (state.isWatchingPeerScreen) {
                                dimLabel
                            } else {
                                stringResource(R.string.peer_screen_paused)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.isWatchingPeerScreen) colors.primary else colors.onSurfaceVariant
                        )
                        if (state.isWatchingPeerScreen) {
                            IsolatedVideoStatsBadge(
                                statsFlow = videoStatsFlow,
                                textColor = colors.onSurfaceVariant
                            )
                        }
                    }
                    Switch(
                        checked = state.isWatchingPeerScreen,
                        onCheckedChange = null
                    )
                }
                if (state.isWatchingPeerScreen) {
                    IconButton(onClick = onEnterFullscreen) {
                        Icon(
                            imageVector = Icons.Rounded.Fullscreen,
                            contentDescription = stringResource(R.string.a11y_enter_fullscreen),
                            tint = colors.primary
                        )
                    }
                }
            }

            if (state.isWatchingPeerScreen && !isFullscreenVideo) {
                val enterFullscreenLabel = stringResource(R.string.a11y_enter_fullscreen)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 380.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.Black)
                        .clickable(
                            role = Role.Button,
                            onClickLabel = enterFullscreenLabel,
                            onClick = onEnterFullscreen
                        ),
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

@Composable
private fun PeerAudioCard(
    state: SessionUiState,
    rxLevelFlow: StateFlow<Float>,
    actions: SessionActions
) {
    val colors = MaterialTheme.colorScheme
    val volumePercent = (state.peerVolume * 100).toInt()
    val volumeSliderLabel = stringResource(R.string.a11y_peer_volume_slider)
    val volumePercentLabel = stringResource(R.string.a11y_volume_percent, volumePercent)

    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainer),
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .toggleable(
                        value = state.isListeningToPeer,
                        role = Role.Switch,
                        onValueChange = actions::toggleListenPeer
                    )
                    .padding(vertical = 2.dp),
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
                        tint = if (state.isListeningToPeer) colors.secondary else colors.onSurfaceVariant
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.peer_audio_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.semantics { heading() }
                        )
                        val peerLabel = state.peerSourceDetail.ifBlank { state.peerAudioSource.label }
                        Text(
                            text = when {
                                state.isPeerSharingAudio && state.isListeningToPeer ->
                                    stringResource(R.string.peer_audio_playing, peerLabel)
                                state.isPeerSharingAudio ->
                                    stringResource(R.string.peer_audio_muted, peerLabel)
                                else ->
                                    stringResource(R.string.peer_audio_idle)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.isPeerSharingAudio) colors.tertiary else colors.onSurfaceVariant
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = state.isListeningToPeer,
                    onCheckedChange = null
                )
            }

            IsolatedAudioLevelMeter(
                levelFlow = rxLevelFlow,
                activeColor = if (state.isListeningToPeer) colors.secondary else colors.tertiary
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                    contentDescription = null,
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
                Slider(
                    value = state.peerVolume,
                    onValueChange = actions::changePeerVolume,
                    modifier = Modifier
                        .weight(1f)
                        .semantics {
                            contentDescription = volumeSliderLabel
                            stateDescription = volumePercentLabel
                        }
                )
                Text(
                    text = volumePercentLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun MyAudioShareCard(
    state: SessionUiState,
    connected: ConnectionState.Connected,
    txLevelFlow: StateFlow<Float>,
    supportsSystemAudioShare: Boolean,
    actions: SessionActions,
    onOpenAppPicker: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainer),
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
                    tint = if (state.isSharingMyAudio) colors.primary else colors.onSurfaceVariant
                )
                Column {
                    Text(
                        text = stringResource(R.string.my_audio_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.semantics { heading() }
                    )
                    val activeDetail = if (state.selectedShareApps.isEmpty()) {
                        stringResource(R.string.my_audio_all_system)
                    } else {
                        stringResource(
                            R.string.my_audio_selected_apps,
                            state.selectedShareApps.joinToString("、") { it.label }
                        )
                    }
                    Text(
                        text = when {
                            state.isSharingMyAudio ->
                                stringResource(R.string.my_audio_sending, state.myAudioSource.label)
                            !supportsSystemAudioShare ->
                                stringResource(R.string.my_audio_unsupported_android_version)
                            else -> activeDetail
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.isSharingMyAudio) colors.primary else colors.onSurfaceVariant
                    )
                }
            }

            if (!supportsSystemAudioShare && !state.isSharingMyAudio) {
                Button(
                    onClick = {},
                    enabled = false,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Rounded.Cast, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.action_share_requires_android_10))
                }

                if (BuildConfig.DEBUG) {
                    OutlinedButton(
                        onClick = actions::startShareTestTone,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.MusicNote, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.action_share_test_tone))
                    }
                }
            } else {
            IsolatedAudioLevelMeter(
                levelFlow = txLevelFlow,
                activeColor = colors.primary
            )

            // Toggle: whether this phone's own speaker plays audio while sharing
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surfaceContainerHigh)
                    .toggleable(
                        value = state.playLocalAudioWhileSharing,
                        role = Role.Switch,
                        onValueChange = actions::togglePlayLocalWhileSharing
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.local_playback_title),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = stringResource(
                            if (state.playLocalAudioWhileSharing) {
                                R.string.local_playback_on
                            } else {
                                R.string.local_playback_off
                            }
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.playLocalAudioWhileSharing) colors.onSurfaceVariant else colors.tertiary
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = state.playLocalAudioWhileSharing,
                    onCheckedChange = null
                )
            }

            // Toggle: Share screen along with audio (Chromecast-style)
            val videoSupported = connected.mode != TransportMode.NEARBY
            val screenToggleEnabled = videoSupported && !state.isSharingMyAudio
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surfaceContainerHigh)
                    .toggleable(
                        value = state.shareScreenWithAudio && videoSupported,
                        enabled = screenToggleEnabled,
                        role = Role.Switch,
                        onValueChange = actions::toggleShareScreen
                    )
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
                        tint = if (state.shareScreenWithAudio && videoSupported) colors.primary else colors.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.share_screen_title),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = when {
                                !videoSupported -> stringResource(R.string.share_screen_unsupported)
                                state.shareScreenWithAudio -> stringResource(
                                    R.string.share_screen_enabled,
                                    state.videoPreset.label
                                )
                                else -> stringResource(R.string.share_screen_audio_only)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = when {
                                !videoSupported -> colors.tertiary
                                state.shareScreenWithAudio -> colors.primary
                                else -> colors.onSurfaceVariant
                            }
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = state.shareScreenWithAudio && videoSupported,
                    enabled = screenToggleEnabled,
                    onCheckedChange = null
                )
            }

            if (!state.isSharingMyAudio && state.shareScreenWithAudio && videoSupported) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.video_preset_heading),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant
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
                                Text(
                                    text = preset.shortLabel,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            if (!state.isSharingMyAudio) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.audio_codec_heading),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant
                    )
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = state.audioCodec == AudioCodec.PCM_LOSSLESS,
                            onClick = { actions.selectAudioCodec(AudioCodec.PCM_LOSSLESS) },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
                        ) {
                            Text(
                                text = stringResource(R.string.codec_pcm_short),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        SegmentedButton(
                            selected = state.audioCodec == AudioCodec.ADPCM_LOW_BW,
                            onClick = { actions.selectAudioCodec(AudioCodec.ADPCM_LOW_BW) },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
                        ) {
                            Text(
                                text = stringResource(R.string.codec_adpcm_short),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                val openAppPickerLabel = stringResource(R.string.a11y_open_app_picker)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.surfaceContainerHigh)
                        .clickable(
                            role = Role.Button,
                            onClickLabel = openAppPickerLabel,
                            onClick = onOpenAppPicker
                        )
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
                            tint = colors.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Column {
                            Text(
                                text = stringResource(R.string.app_scope_title),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = if (state.selectedShareApps.isEmpty()) {
                                    stringResource(R.string.app_scope_all_hint)
                                } else {
                                    state.selectedShareApps.joinToString("、") { it.label }
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.action_select_apps),
                        color = colors.primary,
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
                                stringResource(R.string.action_cast_screen_all_audio)
                            state.shareScreenWithAudio && videoSupported ->
                                stringResource(R.string.action_cast_screen_selected_audio, state.selectedShareApps.size)
                            state.selectedShareApps.isEmpty() ->
                                stringResource(R.string.action_share_all_audio)
                            else ->
                                stringResource(R.string.action_share_selected_audio, state.selectedShareApps.size)
                        }
                    )
                }

                if (BuildConfig.DEBUG) {
                    OutlinedButton(
                        onClick = actions::startShareTestTone,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.MusicNote, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.action_share_test_tone))
                    }
                }
            } else {
                Button(
                    onClick = actions::stopShareMyAudio,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.error,
                        contentColor = colors.onError
                    )
                ) {
                    Icon(Icons.Rounded.Stop, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(
                            if (state.isSharingMyScreen) {
                                R.string.action_stop_cast_screen_audio
                            } else {
                                R.string.action_stop_share_audio
                            }
                        )
                    )
                }
            }
            }
        }
    }
}

@Composable
private fun IsolatedVideoStatsBadge(
    statsFlow: StateFlow<VideoStats>,
    textColor: Color
) {
    val stats by statsFlow.collectAsStateWithLifecycle()
    if (stats.fps > 0 || stats.droppedFrames > 0L) {
        val base = stringResource(R.string.video_stats_fps_decode, stats.fps, stats.decodeMs)
        val text = if (stats.droppedFrames > 0L) {
            base + stringResource(R.string.video_stats_dropped, stats.droppedFrames)
        } else {
            base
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
    val colors = MaterialTheme.colorScheme
    var showOverlay by rememberSaveable { mutableStateOf(true) }
    val toggleOverlayLabel = stringResource(R.string.a11y_toggle_video_overlay)
    val volumePercent = (state.peerVolume * 100).toInt()
    val volumeSliderLabel = stringResource(R.string.a11y_peer_volume_slider)
    val volumePercentLabel = stringResource(R.string.a11y_volume_percent, volumePercent)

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
                .clickable(
                    onClickLabel = toggleOverlayLabel,
                    onClick = { showOverlay = !showOverlay }
                ),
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
                        .background(Color.Black.copy(alpha = 0.65f))
                        .statusBarsPadding()
                        .displayCutoutPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.fullscreen_title, peerName),
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val pingPart = state.pingMs?.let { stringResource(R.string.ping_value, it) }
                        val info = listOfNotNull(
                            if (state.peerVideoWidth > 0 && state.peerVideoHeight > 0) {
                                "${state.peerVideoWidth}×${state.peerVideoHeight}"
                            } else null,
                            pingPart
                        ).joinToString(" · ")
                        if (info.isNotEmpty()) {
                            Text(
                                text = info,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.78f)
                            )
                        }
                        IsolatedVideoStatsBadge(
                            statsFlow = videoStatsFlow,
                            textColor = colors.primary
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    IconButton(onClick = onExit) {
                        Icon(
                            imageVector = Icons.Rounded.FullscreenExit,
                            contentDescription = stringResource(R.string.a11y_exit_fullscreen),
                            tint = Color.White
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.65f))
                        .navigationBarsPadding()
                        .displayCutoutPadding()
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
                            contentDescription = stringResource(R.string.a11y_toggle_peer_audio),
                            tint = if (state.isListeningToPeer) colors.secondary else colors.error
                        )
                    }
                    Slider(
                        value = state.peerVolume,
                        onValueChange = actions::changePeerVolume,
                        modifier = Modifier
                            .weight(1f)
                            .semantics {
                                contentDescription = volumeSliderLabel
                                stateDescription = volumePercentLabel
                            }
                    )
                    Text(
                        text = volumePercentLabel,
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
    activeColor: Color
) {
    val level by levelFlow.collectAsStateWithLifecycle()
    AudioLevelMeter(level = level, activeColor = activeColor)
}

@Composable
private fun AppPickerDialog(
    installedApps: List<ShareableApp>,
    initialSelected: List<ShareableApp>,
    onDismiss: () -> Unit,
    onConfirm: (List<ShareableApp>) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedPackageList by rememberSaveable {
        mutableStateOf(initialSelected.map { it.packageName })
    }
    val selectedPackages = remember(selectedPackageList) { selectedPackageList.toSet() }

    val filteredApps = remember(installedApps, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) installedApps
        else installedApps.filter {
            it.label.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.app_picker_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.app_picker_description),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text(stringResource(R.string.app_picker_search_placeholder)) },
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
                                .toggleable(
                                    value = checked,
                                    role = Role.Checkbox,
                                    onValueChange = { isChecked ->
                                        selectedPackageList = if (isChecked) {
                                            (selectedPackages + app.packageName).toList()
                                        } else {
                                            (selectedPackages - app.packageName).toList()
                                        }
                                    }
                                )
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = null
                            )
                            Spacer(Modifier.width(10.dp))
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
                                    color = colors.onSurfaceVariant,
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
                    if (selectedPackages.isEmpty()) {
                        stringResource(R.string.app_picker_confirm_all)
                    } else {
                        stringResource(R.string.app_picker_confirm_count, selectedPackages.size)
                    }
                )
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (selectedPackages.isNotEmpty()) {
                    TextButton(onClick = { selectedPackageList = emptyList() }) {
                        Text(stringResource(R.string.action_clear))
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        }
    )
}
