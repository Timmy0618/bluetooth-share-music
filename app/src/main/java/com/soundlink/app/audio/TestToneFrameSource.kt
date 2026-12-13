package com.soundlink.app.audio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Pure-JVM built-in Cmaj9 arpeggio synth adapter implementing [PcmFrameSource].
 */
class TestToneFrameSource(
    private val paceRealtime: Boolean = true,
    private val maxFrames: Int = Int.MAX_VALUE
) : PcmFrameSource {

    private val notes = doubleArrayOf(261.63, 329.63, 392.00, 493.88, 587.33, 493.88, 392.00, 329.63)
    private val noteDurationSamples = (AudioConfig.SAMPLE_RATE * 0.45).toInt()
    private val frameDurationNs = AudioConfig.FRAME_MS * 1_000_000L

    private var globalSampleIndex = 0L
    private var framesProduced = 0
    private var nextFrameTimeNs = 0L

    override fun readFrame(dest: ByteArray, isRunning: () -> Boolean): Boolean {
        if (!isRunning() || framesProduced >= maxFrames) return false
        if (paceRealtime && nextFrameTimeNs == 0L) {
            nextFrameTimeNs = System.nanoTime()
        }

        var offset = 0
        for (i in 0 until AudioConfig.SAMPLES_PER_FRAME) {
            val noteIdx = ((globalSampleIndex / noteDurationSamples) % notes.size).toInt()
            val posInNote = (globalSampleIndex % noteDurationSamples).toDouble() / AudioConfig.SAMPLE_RATE
            val freq = notes[noteIdx]
            val env = exp(-posInNote * 3.8) * (1.0 - exp(-posInNote * 90.0))

            val t = globalSampleIndex.toDouble() / AudioConfig.SAMPLE_RATE
            val fundamental = sin(2.0 * PI * freq * t)
            val harmonic = 0.25 * sin(2.0 * PI * freq * 2.0 * t)
            val pad = 0.15 * sin(2.0 * PI * 130.81 * t)

            val value = ((fundamental + harmonic) * env * 0.45 + pad * 0.35).coerceIn(-0.95, 0.95)
            val pcm = (value * 32767.0).toInt().toShort()

            val low = (pcm.toInt() and 0xFF).toByte()
            val high = ((pcm.toInt() shr 8) and 0xFF).toByte()
            dest[offset++] = low
            dest[offset++] = high
            dest[offset++] = low
            dest[offset++] = high

            globalSampleIndex++
        }
        framesProduced++

        if (paceRealtime) {
            nextFrameTimeNs += frameDurationNs
            val sleepNs = nextFrameTimeNs - System.nanoTime()
            if (sleepNs > 0) {
                try {
                    Thread.sleep(sleepNs / 1_000_000L, (sleepNs % 1_000_000L).toInt())
                } catch (_: InterruptedException) {
                    return false
                }
            } else if (sleepNs < -frameDurationNs * 5) {
                nextFrameTimeNs = System.nanoTime()
            }
        }
        return true
    }
}
