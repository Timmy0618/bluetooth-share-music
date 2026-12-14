package com.soundlink.app.video

import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class VideoPreset(
    val label: String,
    val shortLabel: String,
    val maxLongEdge: Int,
    val fps: Int,
    val bitrateBps: Int
) {
    HD_720_30(
        label = "720p · 30fps（省電流暢）",
        shortLabel = "720p 30",
        maxLongEdge = 1280,
        fps = 30,
        bitrateBps = 2_500_000
    ),
    FHD_1080_30(
        label = "1080p · 30fps（高畫質）",
        shortLabel = "1080p 30",
        maxLongEdge = 1920,
        fps = 30,
        bitrateBps = 5_000_000
    ),
    HD_720_60(
        label = "720p · 60fps（遊戲絲滑）",
        shortLabel = "720p 60",
        maxLongEdge = 1280,
        fps = 60,
        bitrateBps = 4_500_000
    )
}

data class VideoFramePacket(
    val flags: Int,
    val width: Int,
    val height: Int,
    val ptsUs: Long,
    val payload: ByteArray
) {
    val isConfig: Boolean get() = (flags and VideoWireCodec.FLAG_CONFIG) != 0
    val isKeyFrame: Boolean get() = (flags and VideoWireCodec.FLAG_KEY_FRAME) != 0

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VideoFramePacket) return false
        return flags == other.flags &&
            width == other.width &&
            height == other.height &&
            ptsUs == other.ptsUs &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = flags
        result = 31 * result + width
        result = 31 * result + height
        result = 31 * result + ptsUs.hashCode()
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

/**
 * Pure-JVM helpers for H.264 capture sizing and binary video frame packet framing.
 * Wire layout: [1B flags][4B width][4B height][8B ptsUs][N bytes H.264 Annex-B NAL payload]
 */
object VideoWireCodec {
    const val HEADER_BYTES = 17
    const val FLAG_CONFIG = 0x01
    const val FLAG_KEY_FRAME = 0x02

    /**
     * Scales [screenWidth] x [screenHeight] so the longer edge does not exceed [maxLongEdge],
     * preserving aspect ratio and aligning both dimensions down to multiples of 16 for hardware H.264 MediaCodec.
     */
    fun computeCaptureSize(
        screenWidth: Int,
        screenHeight: Int,
        maxLongEdge: Int
    ): Pair<Int, Int> {
        val safeW = screenWidth.coerceAtLeast(16)
        val safeH = screenHeight.coerceAtLeast(16)
        val longEdge = maxOf(safeW, safeH)
        val scale = if (longEdge > maxLongEdge) {
            maxLongEdge.toDouble() / longEdge.toDouble()
        } else {
            1.0
        }
        val scaledW = alignDown16((safeW * scale).toInt())
        val scaledH = alignDown16((safeH * scale).toInt())
        return scaledW to scaledH
    }

    private fun alignDown16(value: Int): Int = (value / 16).coerceAtLeast(1) * 16

    fun encode(
        flags: Int,
        width: Int,
        height: Int,
        ptsUs: Long,
        payload: ByteArray,
        offset: Int = 0,
        length: Int = payload.size
    ): ByteArray {
        val out = ByteArray(HEADER_BYTES + length)
        val buf = ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN)
        buf.put(flags.toByte())
        buf.putInt(width)
        buf.putInt(height)
        buf.putLong(ptsUs)
        System.arraycopy(payload, offset, out, HEADER_BYTES, length)
        return out
    }

    fun decode(bytes: ByteArray): VideoFramePacket? {
        if (bytes.size < HEADER_BYTES) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val flags = buf.get().toInt() and 0xFF
        val width = buf.getInt()
        val height = buf.getInt()
        val ptsUs = buf.getLong()
        if (width <= 0 || height <= 0 || width > 8192 || height > 8192) return null
        val payloadLen = bytes.size - HEADER_BYTES
        val payload = ByteArray(payloadLen)
        if (payloadLen > 0) {
            System.arraycopy(bytes, HEADER_BYTES, payload, 0, payloadLen)
        }
        return VideoFramePacket(
            flags = flags,
            width = width,
            height = height,
            ptsUs = ptsUs,
            payload = payload
        )
    }
}
