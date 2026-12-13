package com.soundlink.app.audio

import android.media.AudioFormat
import kotlin.math.sqrt

object AudioConfig {
    const val SAMPLE_RATE = 48_000
    const val CHANNEL_COUNT = 2
    const val BYTES_PER_SAMPLE = 2
    const val FRAME_MS = 20
    const val FRAME_BYTES = SAMPLE_RATE * CHANNEL_COUNT * BYTES_PER_SAMPLE * FRAME_MS / 1000 // 3840 bytes

    const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
    const val CHANNEL_IN_MASK = AudioFormat.CHANNEL_IN_STEREO
    const val CHANNEL_OUT_MASK = AudioFormat.CHANNEL_OUT_STEREO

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
