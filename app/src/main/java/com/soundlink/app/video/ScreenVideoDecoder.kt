package com.soundlink.app.video

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import android.view.Surface
import com.soundlink.app.session.VideoFrameSinkPort

/**
 * Hardware-accelerated H.264 decoder rendering directly to an attached Android [Surface].
 * Backed by [VideoDecodePipeline] so incoming TCP packets are enqueued in O(1) without ever
 * blocking the network read thread, and slow decoding drops stale frames cleanly to keyframe.
 */
class ScreenVideoDecoder(
    private val onRequestKeyFrame: () -> Unit,
    onStats: (VideoStats) -> Unit = {}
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

    private val hardwarePort = object : VideoHardwareDecoderPort {
        override fun decodeFrame(frame: VideoFramePacket): Boolean = decodeOnWorker(frame)
        override fun reset() = resetCodecAndConfig()
    }

    private val pipeline = VideoDecodePipeline(
        decoderPort = hardwarePort,
        onRequestKeyFrame = onRequestKeyFrame,
        onStats = onStats
    )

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
            if (surface !== oldSurface) return
            releaseCodecLocked()
            surface = null
            waitingForKeyFrame = true
        }
    }

    override fun onVideoFrame(packet: ByteArray) {
        pipeline.onVideoFrame(packet)
    }

    override fun onVideoStopped() {
        pipeline.onVideoStopped()
    }

    private fun decodeOnWorker(frame: VideoFramePacket): Boolean {
        val needsKeyFrame: Boolean
        val rendered: Boolean
        synchronized(lock) {
            if (frame.isConfig) {
                cachedConfig = frame
                val activeSurface = surface ?: return false
                if (codec == null || configuredWidth != frame.width || configuredHeight != frame.height) {
                    configureCodecLocked(frame.width, frame.height, activeSurface, frame)
                } else {
                    feedInputLocked(frame, MediaCodec.BUFFER_FLAG_CODEC_CONFIG)
                }
                return false
            }

            val activeSurface = surface ?: return false
            if (codec == null || configuredWidth != frame.width || configuredHeight != frame.height) {
                val matchingCfg = cachedConfig?.takeIf { it.width == frame.width && it.height == frame.height }
                configureCodecLocked(frame.width, frame.height, activeSurface, matchingCfg)
            }

            if (waitingForKeyFrame) {
                if (!frame.isKeyFrame) return false
                waitingForKeyFrame = false
            }

            val flags = if (frame.isKeyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            var queued = feedInputLocked(frame, flags)
            val drained = drainOutputLocked()
            // Input may have been full only because output was not drained yet
            if (!queued) queued = feedInputLocked(frame, flags)
            // A lost frame breaks every following P-frame, so restart from an IDR
            if (!queued) waitingForKeyFrame = true
            needsKeyFrame = !queued
            rendered = queued || drained
        }
        if (needsKeyFrame) onRequestKeyFrame()
        return rendered
    }

    private fun resetCodecAndConfig() {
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

    private fun feedInputLocked(frame: VideoFramePacket, codecFlags: Int): Boolean {
        val decoder = codec ?: return false
        return try {
            val inIdx = decoder.dequeueInputBuffer(10_000L)
            if (inIdx >= 0) {
                val inBuf = decoder.getInputBuffer(inIdx) ?: return false
                inBuf.clear()
                if (frame.payload.size <= inBuf.capacity()) {
                    inBuf.put(frame.payload)
                    decoder.queueInputBuffer(inIdx, 0, frame.payload.size, frame.ptsUs, codecFlags)
                    true
                } else {
                    decoder.queueInputBuffer(inIdx, 0, 0, 0L, 0)
                    false
                }
            } else {
                false
            }
        } catch (e: Exception) {
            Log.w(TAG, "Decoder input error, resetting: ${e.message}")
            releaseCodecLocked()
            false
        }
    }

    private fun drainOutputLocked(): Boolean {
        val decoder = codec ?: return false
        var renderedAny = false
        try {
            while (true) {
                // Wait briefly for the frame just fed, otherwise it only shows when the next one arrives
                val timeoutUs = if (renderedAny) 0L else 10_000L
                val outIdx = decoder.dequeueOutputBuffer(bufferInfo, timeoutUs)
                if (outIdx >= 0) {
                    decoder.releaseOutputBuffer(outIdx, true)
                    renderedAny = true
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    break
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Decoder output error, resetting: ${e.message}")
            releaseCodecLocked()
        }
        return renderedAny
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
