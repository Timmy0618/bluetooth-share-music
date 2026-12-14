package com.soundlink.app.model

import com.soundlink.app.audio.AudioCodec
import com.soundlink.app.video.VideoPreset
import org.json.JSONObject

enum class TransportMode {
    NEARBY,
    WIFI_DIRECT,
    LAN
}

enum class AudioSourceType(val wireValue: String, val label: String) {
    SYSTEM_AUDIO("system_audio", "系統聲音（YouTube / 遊戲 / App）"),
    TEST_TONE("test_tone", "內建測試音源（模擬器 / 驗證用）");

    companion object {
        fun fromWire(value: String?): AudioSourceType =
            entries.firstOrNull { it.wireValue == value } ?: SYSTEM_AUDIO
    }
}

data class DiscoveredPeer(
    val id: String,
    val name: String,
    val mode: TransportMode
)

data class PendingConnection(
    val endpointId: String,
    val peerName: String,
    val authDigits: String,
    val localAccepted: Boolean = false
)

sealed class ConnectionState {
    data object Idle : ConnectionState()
    data object Searching : ConnectionState()
    data class Connecting(val peerId: String, val peerName: String) : ConnectionState()
    data class PendingConfirmation(val pending: PendingConnection) : ConnectionState()
    data class Connected(
        val peerId: String,
        val peerName: String,
        val mode: TransportMode
    ) : ConnectionState()
}

data class ShareableApp(
    val packageName: String,
    val label: String,
    val uid: Int
)

data class SessionUiState(
    val deviceName: String = DEFAULT_DEVICE_NAME,
    // Name the peer actually sees for this device right now (Wi-Fi Direct uses the OS name, not deviceName)
    val visibleName: String? = null,
    val transportMode: TransportMode = TransportMode.LAN,
    val connectionState: ConnectionState = ConnectionState.Idle,
    val discoveredPeers: List<DiscoveredPeer> = emptyList(),
    val localIpAddress: String = "未知",
    val lanPort: Int = 45678,
    val qrPayloadString: String? = null,
    val hotspotSsid: String? = null,
    val hotspotPassphrase: String? = null,
    val isLocalHotspotActive: Boolean = false,
    val selectedShareApps: List<ShareableApp> = emptyList(),
    val isSharingMyAudio: Boolean = false,
    val shareScreenWithAudio: Boolean = false,
    val videoPreset: VideoPreset = VideoPreset.HD_720_30,
    val isSharingMyScreen: Boolean = false,
    val playLocalAudioWhileSharing: Boolean = true,
    val audioCodec: AudioCodec = AudioCodec.PCM_LOSSLESS,
    val myAudioSource: AudioSourceType = AudioSourceType.SYSTEM_AUDIO,
    val isPeerSharingAudio: Boolean = false,
    val isPeerSharingScreen: Boolean = false,
    val peerVideoWidth: Int = 0,
    val peerVideoHeight: Int = 0,
    val isWatchingPeerScreen: Boolean = true,
    val peerAudioSource: AudioSourceType = AudioSourceType.SYSTEM_AUDIO,
    val peerSourceDetail: String = "",
    val isListeningToPeer: Boolean = false,
    val peerVolume: Float = 0.85f,
    val pingMs: Long? = null,
    val statusMessage: String? = null
) {
    companion object {
        const val DEFAULT_DEVICE_NAME = "Android"
    }
}

sealed class ControlCommand {
    data class ShareState(
        val sharing: Boolean,
        val source: AudioSourceType,
        val detail: String = "",
        val video: Boolean = false
    ) : ControlCommand()
    data class ListenState(val listening: Boolean) : ControlCommand()
    data class WatchVideoState(val watching: Boolean) : ControlCommand()
    data object RequestKeyFrame : ControlCommand()
    data class Ping(val sentAtMs: Long) : ControlCommand()
    data class Pong(val sentAtMs: Long) : ControlCommand()

    fun toJson(): String {
        val obj = JSONObject()
        when (this) {
            is ShareState -> {
                obj.put("cmd", "SHARE_STATE")
                obj.put("sharing", sharing)
                obj.put("source", source.wireValue)
                obj.put("detail", detail)
                obj.put("video", video)
            }
            is ListenState -> {
                obj.put("cmd", "LISTEN_STATE")
                obj.put("listening", listening)
            }
            is WatchVideoState -> {
                obj.put("cmd", "WATCH_VIDEO_STATE")
                obj.put("watching", watching)
            }
            is RequestKeyFrame -> {
                obj.put("cmd", "REQ_KEYFRAME")
            }
            is Ping -> {
                obj.put("cmd", "PING")
                obj.put("t", sentAtMs)
            }
            is Pong -> {
                obj.put("cmd", "PONG")
                obj.put("t", sentAtMs)
            }
        }
        return obj.toString()
    }

    companion object {
        fun parse(json: String): ControlCommand? {
            return try {
                val obj = JSONObject(json)
                when (obj.optString("cmd")) {
                    "SHARE_STATE" -> ShareState(
                        sharing = obj.optBoolean("sharing", false),
                        source = AudioSourceType.fromWire(obj.optString("source")),
                        detail = obj.optString("detail", ""),
                        video = obj.optBoolean("video", false)
                    )
                    "LISTEN_STATE" -> ListenState(
                        listening = obj.optBoolean("listening", false)
                    )
                    "WATCH_VIDEO_STATE" -> WatchVideoState(
                        watching = obj.optBoolean("watching", true)
                    )
                    "REQ_KEYFRAME" -> RequestKeyFrame
                    "PING" -> Ping(sentAtMs = obj.optLong("t", 0L))
                    "PONG" -> Pong(sentAtMs = obj.optLong("t", 0L))
                    else -> null
                }
            } catch (_: Exception) {
                null
            }
        }
    }
}
