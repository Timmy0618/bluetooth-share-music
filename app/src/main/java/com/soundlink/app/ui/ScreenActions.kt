package com.soundlink.app.ui

import android.view.Surface
import com.soundlink.app.audio.AudioCodec
import com.soundlink.app.model.ShareableApp
import com.soundlink.app.model.TransportMode
import com.soundlink.app.video.VideoPreset

interface DiscoveryActions {
    fun requestPermissions()
    fun selectMode(mode: TransportMode)
    fun updateDeviceName(name: String)
    fun startSearch()
    fun stopSearch()
    fun connectPeer(peerId: String)
    fun cancelConnecting()
    fun acceptPending()
    fun rejectPending()
    fun prepareQrHost(withLocalHotspot: Boolean)
    fun stopLocalHotspot()
    fun scanQrCode()
}

interface SessionActions {
    fun selectShareApps(apps: List<ShareableApp>)
    fun selectAudioCodec(codec: AudioCodec)
    fun togglePlayLocalWhileSharing(playLocal: Boolean)
    fun toggleShareScreen(enabled: Boolean)
    fun selectVideoPreset(preset: VideoPreset)
    fun toggleWatchPeerScreen(watching: Boolean)
    fun attachVideoSurface(surface: Surface)
    fun detachVideoSurface(surface: Surface)
    fun toggleListenPeer(listening: Boolean)
    fun changePeerVolume(volume: Float)
    fun startShareSystemAudio()
    fun startShareTestTone()
    fun stopShareMyAudio()
    fun disconnect()
}
