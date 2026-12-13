package com.soundlink.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class AudioPipelineTest {

    @Test
    fun streamHeaderRoundTrip() {
        for (codec in AudioCodec.entries) {
            val out = ByteArrayOutputStream()
            AudioConfig.writeStreamHeader(out, codec)
            val parsed = AudioConfig.readStreamHeader(ByteArrayInputStream(out.toByteArray()))
            assertEquals(codec, parsed)
        }
    }

    @Test
    fun imaAdpcmEncodeDecodePreservesSineWave() {
        val pcmIn = ByteArray(AudioConfig.FRAME_BYTES)
        var off = 0
        for (i in 0 until AudioConfig.SAMPLES_PER_FRAME) {
            val t = i.toDouble() / AudioConfig.SAMPLE_RATE
            val l = (sin(2.0 * PI * 440.0 * t) * 20000.0).toInt().toShort()
            val r = (sin(2.0 * PI * 880.0 * t) * 20000.0).toInt().toShort()
            pcmIn[off++] = (l.toInt() and 0xFF).toByte()
            pcmIn[off++] = ((l.toInt() shr 8) and 0xFF).toByte()
            pcmIn[off++] = (r.toInt() and 0xFF).toByte()
            pcmIn[off++] = ((r.toInt() shr 8) and 0xFF).toByte()
        }

        val encoder = ImaAdpcmCodec.Encoder()
        val block = ByteArray(ImaAdpcmCodec.BLOCK_BYTES)
        val pcmOut = ByteArray(AudioConfig.FRAME_BYTES)

        encoder.encodeBlock(pcmIn, block)
        ImaAdpcmCodec.decodeBlock(block, pcmOut)

        var totalError = 0.0
        var totalSignal = 0.0
        var i = 0
        while (i + 1 < AudioConfig.FRAME_BYTES) {
            val sIn = (pcmIn[i].toInt() and 0xFF) or (pcmIn[i + 1].toInt() shl 8)
            val sOut = (pcmOut[i].toInt() and 0xFF) or (pcmOut[i + 1].toInt() shl 8)
            totalError += abs(sIn - sOut)
            totalSignal += abs(sIn)
            i += 2
        }

        val relativeError = totalError / totalSignal
        assertTrue("Expected low ADPCM distortion, got relativeError=$relativeError", relativeError < 0.08)
    }
}
