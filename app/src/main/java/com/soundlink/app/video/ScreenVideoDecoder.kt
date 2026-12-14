package com.soundlink.app.video

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import android.view.Surface
import com.soundlink.app.session.VideoFrameSinkPort

/**
 * Hardware-accelerated H.264 decoder rendering directly to an attached Android [Surface].
 * Handles seamless surface switches (e.g. inline card <-> fullscreen dialog) and waits for
 * a clean IDR keyframe after every reconfigure so no corrupted frames are displayed.
 */
class ScreenVideoDecoder(
    private val onRequestKeyFrame: () -> Unit
) : VideoFrameSinkPort {

    companion object {
        private const val TAG = "ScreenVideoDecoder"
    }

    private val lock = Any()
    private val bufferInfo = MediaCodec.BufferInfo()

    private var surface: Surface? = null
    private var codec: MediaCodec? = null
    private var configuredWidth: Int = 0
    private var configuredHeight: Int = 0
    private var cachedConfig: VideoFramePacket? = null
    private var waitingForKeyFrame: Boolean = true

    fun attachSurface(newSurface: Surface) {
        val shouldRequestKeyFrame: Boolean
        synchronized(lock) {
            if (surface === newSurface && codec != null) return
            releaseCodecLocked()
            surface = newSurface
            waitingForKeyFrame = true
            val cfg = cachedConfig
            if (cfg != null) {
                configureCodecLocked(cfg.width, cfg.height, newSurface, cfg)
            }
            shouldRequestKeyFrame = true
        }
        if (shouldRequestKeyFrame) {
            onRequestKeyFrame()
        }
    }

    fun detachSurface(oldSurface: Surface) {
        synchronized(lock) {
            // Only detach if this is still the active surface (avoids race when switching to fullscreen)
            if (surface !== oldSurface) return
            releaseCodecLocked()
            surface = null
            waitingForKeyFrame = true
        }
    }

    override fun onVideoFrame(packet: ByteArray) {
        val frame = VideoWireCodec.decode(packet) ?: return
        synchronized(lock) {
            if (frame.isConfig) {
                cachedConfig = frame
                val activeSurface = surface ?: return
                if (codec == null || configuredWidth != frame.width || configuredHeight != frame.height) {
                    configureCodecLocked(frame.width, frame.height, activeSurface, frame)
                } else {
                    feedInputLocked(frame, MediaCodec.BUFFER_FLAG_CODEC_CONFIG)
                }
                return
            }

            val activeSurface = surface ?: return
            if (codec == null || configuredWidth != frame.width || configuredHeight != frame.height) {
                val matchingCfg = cachedConfig?.takeIf { it.width == frame.width && it.height == frame.height }
                configureCodecLocked(frame.width, frame.height, activeSurface, matchingCfg)
            }

            if (waitingForKeyFrame) {
                if (!frame.isKeyFrame) return
                waitingForKeyFrame = false
            }

            feedInputLocked(frame, if (frame.isKeyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            drainOutputLocked()
        }
    }

    override fun onVideoStopped() {
        synchronized(lock) {
            releaseCodecLocked()
            cachedConfig = null
            waitingForKeyFrame = true
        }
    }

    private fun configureCodecLocked(
        width: Int,
        height: Int,
        targetSurface: Surface,
        configPacket: VideoFramePacket?
    ) {
        releaseCodecLocked()
        try {
            val decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                }
            }
            try {
                decoder.configure(format, targetSurface, null, 0)
            } catch (_: Exception) {
                val fallback = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
                decoder.configure(fallback, targetSurface, null, 0)
            }
            decoder.start()
            codec = decoder
            configuredWidth = width
            configuredHeight = height
            waitingForKeyFrame = true
            if (configPacket != null) {
                feedInputLocked(configPacket, MediaCodec.BUFFER_FLAG_CODEC_CONFIG)
            }
            Log.i(TAG, "ScreenVideoDecoder configured: ${width}x${height}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to configure ScreenVideoDecoder", e)
            releaseCodecLocked()
        }
    }

    private fun feedInputLocked(frame: VideoFramePacket, codecFlags: Int) {
        val decoder = codec ?: return
        try {
            val inIdx = decoder.dequeueInputBuffer(10_000L)
            if (inIdx >= 0) {
                val inBuf = decoder.getInputBuffer(inIdx) ?: return
                inBuf.clear()
                if (frame.payload.size <= inBuf.capacity()) {
                    inBuf.put(frame.payload)
                    decoder.queueInputBuffer(inIdx, 0, frame.payload.size, frame.ptsUs, codecFlags)
                } else {
                    decoder.queueInputBuffer(inIdx, 0, 0, 0L, 0)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Decoder input error, resetting: ${e.message}")
            releaseCodecLocked()
        }
    }

    private fun drainOutputLocked() {
        val decoder = codec ?: return
        try {
            while (true) {
                val outIdx = decoder.dequeueOutputBuffer(bufferInfo, 0L)
                if (outIdx >= 0) {
                    decoder.releaseOutputBuffer(outIdx, true)
                } else {
                    break
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Decoder output error, resetting: ${e.message}")
            releaseCodecLocked()
        }
    }

    private fun releaseCodecLocked() {
        val decoder = codec ?: return
        codec = null
        configuredWidth = 0
        configuredHeight = 0
        try {
            decoder.stop()
        } catch (_: Exception) {
        }
        try {
            decoder.release()
        } catch (_: Exception) {
        }
    }
}
