package com.soundlink.app.video

import com.soundlink.app.model.AudioSourceType
import com.soundlink.app.model.ControlCommand
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoWireCodecTest {

    @Test
    fun computeCaptureSizePreservesAspectRatioAndAlignsTo16() {
        // Portrait 1080x2400 -> 720p maxLongEdge = 1280
        val (pw, ph) = VideoWireCodec.computeCaptureSize(1080, 2400, 1280)
        assertEquals(0, pw % 16)
        assertEquals(0, ph % 16)
        assertEquals(1280, ph)
        assertTrue("Portrait width should be ~576, got $pw", pw in 560..592)

        // Landscape 2400x1080 -> 1080p maxLongEdge = 1920
        val (lw, lh) = VideoWireCodec.computeCaptureSize(2400, 1080, 1920)
        assertEquals(0, lw % 16)
        assertEquals(0, lh % 16)
        assertEquals(1920, lw)
        assertTrue("Landscape height should be ~864, got $lh", lh in 848..880)

        // Small screen should not upscale
        val (sw, sh) = VideoWireCodec.computeCaptureSize(640, 480, 1280)
        assertEquals(640, sw)
        assertEquals(480, sh)
    }

    @Test
    fun encodeAndDecodeRoundTripPreservesFlagsDimensionsPtsAndPayload() {
        val nal = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65, 0x88.toByte(), 0x84.toByte())
        val raw = VideoWireCodec.encode(
            flags = VideoWireCodec.FLAG_KEY_FRAME,
            width = 720,
            height = 1280,
            ptsUs = 123_456_789L,
            payload = nal
        )

        val decoded = VideoWireCodec.decode(raw)
        assertNotNull(decoded)
        assertFalse(decoded!!.isConfig)
        assertTrue(decoded.isKeyFrame)
        assertEquals(720, decoded.width)
        assertEquals(1280, decoded.height)
        assertEquals(123_456_789L, decoded.ptsUs)
        assertArrayEquals(nal, decoded.payload)
    }

    @Test
    fun decodeRejectsTruncatedOrInvalidDimensions() {
        assertNull(VideoWireCodec.decode(ByteArray(5)))
        val badDim = VideoWireCodec.encode(0, 0, 720, 0L, ByteArray(4))
        assertNull(VideoWireCodec.decode(badDim))
    }

    @Test
    fun controlCommandsSerializeAndParseVideoExtensions() {
        val share = ControlCommand.ShareState(
            sharing = true,
            source = AudioSourceType.SYSTEM_AUDIO,
            detail = "YouTube",
            video = true
        )
        assertEquals(share, ControlCommand.parse(share.toJson()))

        val watch = ControlCommand.WatchVideoState(watching = false)
        assertEquals(watch, ControlCommand.parse(watch.toJson()))

        val reqKey = ControlCommand.RequestKeyFrame
        assertEquals(reqKey, ControlCommand.parse(reqKey.toJson()))
    }
}
