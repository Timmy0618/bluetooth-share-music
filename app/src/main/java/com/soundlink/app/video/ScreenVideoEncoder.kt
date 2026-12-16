package com.soundlink.app.video

import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Surface
import com.soundlink.app.session.VideoEncoderHandle
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware-accelerated H.264 screen encoder using MediaProjection + VirtualDisplay + MediaCodec Surface.
 * Zero-copy GPU-to-encoder path keeps CPU usage and device heat low.
 */
class ScreenVideoEncoder private constructor(
    private val codec: MediaCodec,
    private val inputSurface: Surface,
    private val virtualDisplay: VirtualDisplay,
    private val width: Int,
    private val height: Int,
    private val maxBitrateBps: Int,
    private val shouldSendVideo: () -> Boolean,
    private val onEncodedPacket: (ByteArray) -> Unit
) : VideoEncoderHandle {

    companion object {
        private const val TAG = "ScreenVideoEncoder"
        private const val MIN_BITRATE_BPS = 800_000
        private const val BITRATE_RECOVERY_NS = 10_000_000_000L

        fun start(
            projection: MediaProjection,
            screenWidth: Int,
            screenHeight: Int,
            densityDpi: Int,
            preset: VideoPreset,
            shouldSendVideo: () -> Boolean,
            onEncodedPacket: (ByteArray) -> Unit
        ): Result<ScreenVideoEncoder> {
            val (width, height) = VideoWireCodec.computeCaptureSize(
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                maxLongEdge = preset.maxLongEdge
            )
            var codec: MediaCodec? = null
            var surface: Surface? = null
            var display: VirtualDisplay? = null
            return try {
                val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                codec = encoder
                configureEncoder(encoder, width, height, preset)
                val inputSurface = encoder.createInputSurface()
                surface = inputSurface
                encoder.start()

                val virtualDisplay = projection.createVirtualDisplay(
                    "SoundLinkScreenCast",
                    width,
                    height,
                    densityDpi.coerceAtLeast(160),
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    inputSurface,
                    null,
                    null
                ) ?: throw IllegalStateException("系統拒絕建立虛擬螢幕")
                display = virtualDisplay

                val instance = ScreenVideoEncoder(
                    codec = encoder,
                    inputSurface = inputSurface,
                    virtualDisplay = virtualDisplay,
                    width = width,
                    height = height,
                    maxBitrateBps = preset.bitrateBps,
                    shouldSendVideo = shouldSendVideo,
                    onEncodedPacket = onEncodedPacket
                )
                instance.startDrainLoop()
                Log.i(TAG, "ScreenVideoEncoder started: ${width}x${height} @ ${preset.fps}fps (${preset.bitrateBps / 1000}kbps)")
                Result.success(instance)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start ScreenVideoEncoder", e)
                try { display?.release() } catch (_: Exception) {}
                try { surface?.release() } catch (_: Exception) {}
                try { codec?.stop() } catch (_: Exception) {}
                try { codec?.release() } catch (_: Exception) {}
                Result.failure(IllegalStateException("無法啟動畫面硬體編碼：${e.localizedMessage}", e))
            }
        }

        private fun configureEncoder(codec: MediaCodec, width: Int, height: Int, preset: VideoPreset) {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, preset.bitrateBps)
                setInteger(MediaFormat.KEY_FRAME_RATE, preset.fps)
                // 2s IDR interval saves ~25% bandwidth & encoder power; REQ_KEYFRAME still gives instant recovery
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                // KEY_FRAME_RATE is only a rate-control hint: without this cap a 120Hz screen is encoded at 120fps
                setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, preset.fps.toFloat())
                // Also delivers the last frame of a motion if the cap skipped it, so keep this short
                setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 250_000L)
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setInteger(MediaFormat.KEY_LATENCY, 0)
                }
            }
            try {
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            } catch (_: Exception) {
                // Fallback without optional low-latency keys for OEM codecs that reject them
                val fallback = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, preset.bitrateBps)
                    setInteger(MediaFormat.KEY_FRAME_RATE, preset.fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                    setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, preset.fps.toFloat())
                }
                codec.configure(fallback, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
        }
    }

    private val running = AtomicBoolean(true)
    private val resendConfig = AtomicBoolean(false)

    @Volatile
    private var cachedConfigPacket: ByteArray? = null
    private var drainThread: Thread? = null

    // Only touched on the drain thread (onCongestion is raised synchronously from onEncodedPacket)
    private var bitrateBps = maxBitrateBps
    private var lastBitrateChangeNs = 0L

    private fun startDrainLoop() {
        val thread = Thread({
            val info = MediaCodec.BufferInfo()
            while (running.get()) {
                val outIndex = try {
                    codec.dequeueOutputBuffer(info, 20_000L)
                } catch (_: IllegalStateException) {
                    break
                }
                if (outIndex < 0) continue
                try {
                    val outBuf = codec.getOutputBuffer(outIndex)
                    if (outBuf != null && info.size > 0) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        val bytes = ByteArray(info.size)
                        outBuf.get(bytes)

                        val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        val isKeyFrame = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                        var wireFlags = 0
                        if (isConfig) wireFlags = wireFlags or VideoWireCodec.FLAG_CONFIG
                        if (isKeyFrame) wireFlags = wireFlags or VideoWireCodec.FLAG_KEY_FRAME

                        val packet = VideoWireCodec.encode(
                            flags = wireFlags,
                            width = width,
                            height = height,
                            ptsUs = info.presentationTimeUs,
                            payload = bytes
                        )

                        if (isConfig) {
                            cachedConfigPacket = packet
                            if (shouldSendVideo()) {
                                onEncodedPacket(packet)
                            }
                        } else if (shouldSendVideo()) {
                            if (resendConfig.compareAndSet(true, false)) {
                                cachedConfigPacket?.let { onEncodedPacket(it) }
                            }
                            onEncodedPacket(packet)
                            recoverBitrate()
                        }
                    }
                } catch (e: Exception) {
                    if (running.get()) {
                        Log.w(TAG, "Error draining encoded video frame: ${e.message}")
                    }
                } finally {
                    try {
                        codec.releaseOutputBuffer(outIndex, false)
                    } catch (_: Exception) {
                    }
                }
            }
        }, "ScreenVideoEncoder").apply { isDaemon = true }
        drainThread = thread
        thread.start()
    }

    override fun requestSyncFrame() {
        if (!running.get()) return
        resendConfig.set(true)
        try {
            val params = Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            }
            codec.setParameters(params)
        } catch (_: Exception) {
        }
    }

    override fun onCongestion() {
        setBitrate(bitrateBps * 7 / 10)
        requestSyncFrame()
    }

    private fun recoverBitrate() {
        if (bitrateBps < maxBitrateBps && System.nanoTime() - lastBitrateChangeNs > BITRATE_RECOVERY_NS) {
            setBitrate(bitrateBps * 5 / 4)
        }
    }

    private fun setBitrate(target: Int) {
        bitrateBps = target.coerceIn(MIN_BITRATE_BPS, maxBitrateBps)
        lastBitrateChangeNs = System.nanoTime()
        Log.i(TAG, "Video bitrate -> ${bitrateBps / 1000}kbps")
        try {
            codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bitrateBps) })
        } catch (_: Exception) {
        }
    }

    override fun stop() {
        if (!running.compareAndSet(true, false)) return
        try {
            virtualDisplay.release()
        } catch (_: Exception) {
        }
        try {
            drainThread?.join(300)
        } catch (_: Exception) {
        }
        drainThread = null
        try {
            codec.stop()
        } catch (_: Exception) {
        }
        try {
            codec.release()
        } catch (_: Exception) {
        }
        try {
            inputSurface.release()
        } catch (_: Exception) {
        }
    }
}
