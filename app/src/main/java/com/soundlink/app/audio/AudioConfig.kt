package com.soundlink.app.audio

import android.media.AudioFormat
import java.io.InputStream
import java.io.OutputStream
import kotlin.math.sqrt

enum class AudioCodec(val headerByte: Byte, val wireValue: String, val label: String) {
    PCM_LOSSLESS(0x01, "pcm", "無損原音 (48kHz PCM)"),
    ADPCM_LOW_BW(0x02, "adpcm", "極速低頻寬 (ADPCM 4:1)");

    companion object {
        fun fromHeaderByte(b: Byte): AudioCodec =
            entries.firstOrNull { it.headerByte == b } ?: PCM_LOSSLESS

        fun fromWire(value: String?): AudioCodec =
            entries.firstOrNull { it.wireValue == value } ?: PCM_LOSSLESS
    }
}

object AudioConfig {
    const val SAMPLE_RATE = 48_000
    const val CHANNEL_COUNT = 2
    const val BYTES_PER_SAMPLE = 2
    const val FRAME_MS = 10
    const val SAMPLES_PER_FRAME = SAMPLE_RATE * FRAME_MS / 1000 // 480 stereo pairs
    const val FRAME_BYTES = SAMPLES_PER_FRAME * CHANNEL_COUNT * BYTES_PER_SAMPLE // 1920 bytes

    // Self-describing 4-byte stream header: ['S', 'L', codecByte, 0x00]
    private const val MAGIC_0: Byte = 'S'.code.toByte()
    private const val MAGIC_1: Byte = 'L'.code.toByte()
    const val STREAM_HEADER_BYTES = 4

    const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
    const val CHANNEL_IN_MASK = AudioFormat.CHANNEL_IN_STEREO
    const val CHANNEL_OUT_MASK = AudioFormat.CHANNEL_OUT_STEREO

    fun writeStreamHeader(out: OutputStream, codec: AudioCodec) {
        out.write(byteArrayOf(MAGIC_0, MAGIC_1, codec.headerByte, 0x00))
    }

    /**
     * Reads the 4-byte stream header. Returns null if EOF before header completes.
     */
    fun readStreamHeader(input: InputStream): AudioCodec? {
        val hdr = ByteArray(STREAM_HEADER_BYTES)
        var readTotal = 0
        while (readTotal < STREAM_HEADER_BYTES) {
            val n = input.read(hdr, readTotal, STREAM_HEADER_BYTES - readTotal)
            if (n <= 0) return null
            readTotal += n
        }
        return if (hdr[0] == MAGIC_0 && hdr[1] == MAGIC_1) {
            AudioCodec.fromHeaderByte(hdr[2])
        } else {
            AudioCodec.PCM_LOSSLESS
        }
    }

    /**
     * Computes normalized RMS amplitude in [0f, 1f] from 16-bit little-endian PCM bytes.
     */
    fun computeRmsLevel(buffer: ByteArray, length: Int): Float {
        if (length < 2) return 0f
        var sumSq = 0.0
        val sampleCount = length / 2
        var i = 0
        while (i + 1 < length) {
            val low = buffer[i].toInt() and 0xFF
            val high = buffer[i + 1].toInt()
            val sample = (high shl 8) or low
            val norm = sample / 32768.0
            sumSq += norm * norm
            i += 2
        }
        val rms = sqrt(sumSq / sampleCount)
        return (rms * 3.2).toFloat().coerceIn(0f, 1f)
    }
}
