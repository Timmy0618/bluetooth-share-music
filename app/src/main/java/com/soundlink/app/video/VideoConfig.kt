package com.soundlink.app.video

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
        out[0] = flags.toByte()
        out[1] = (width ushr 24).toByte()
        out[2] = (width ushr 16).toByte()
        out[3] = (width ushr 8).toByte()
        out[4] = width.toByte()
        out[5] = (height ushr 24).toByte()
        out[6] = (height ushr 16).toByte()
        out[7] = (height ushr 8).toByte()
        out[8] = height.toByte()
        out[9] = (ptsUs ushr 56).toByte()
        out[10] = (ptsUs ushr 48).toByte()
        out[11] = (ptsUs ushr 40).toByte()
        out[12] = (ptsUs ushr 32).toByte()
        out[13] = (ptsUs ushr 24).toByte()
        out[14] = (ptsUs ushr 16).toByte()
        out[15] = (ptsUs ushr 8).toByte()
        out[16] = ptsUs.toByte()
        if (length > 0) {
            System.arraycopy(payload, offset, out, HEADER_BYTES, length)
        }
        return out
    }

    fun decode(bytes: ByteArray): VideoFramePacket? {
        if (bytes.size < HEADER_BYTES) return null
        val flags = bytes[0].toInt() and 0xFF
        val width = ((bytes[1].toInt() and 0xFF) shl 24) or
            ((bytes[2].toInt() and 0xFF) shl 16) or
            ((bytes[3].toInt() and 0xFF) shl 8) or
            (bytes[4].toInt() and 0xFF)
        val height = ((bytes[5].toInt() and 0xFF) shl 24) or
            ((bytes[6].toInt() and 0xFF) shl 16) or
            ((bytes[7].toInt() and 0xFF) shl 8) or
            (bytes[8].toInt() and 0xFF)
        if (width <= 0 || height <= 0 || width > 8192 || height > 8192) return null
        val ptsUs = ((bytes[9].toLong() and 0xFFL) shl 56) or
            ((bytes[10].toLong() and 0xFFL) shl 48) or
            ((bytes[11].toLong() and 0xFFL) shl 40) or
            ((bytes[12].toLong() and 0xFFL) shl 32) or
            ((bytes[13].toLong() and 0xFFL) shl 24) or
            ((bytes[14].toLong() and 0xFFL) shl 16) or
            ((bytes[15].toLong() and 0xFFL) shl 8) or
            (bytes[16].toLong() and 0xFFL)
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
