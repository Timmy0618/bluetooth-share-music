package com.soundlink.app.audio

import android.os.Process
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Built-in gentle synth arpeggio generator (48kHz stereo 16-bit PCM).
 * Useful for instant testing between two local emulators or verifying audio routing without YouTube.
 */
class TestToneCapturer(
    private val onLevel: (Float) -> Unit
) {
    private val running = AtomicBoolean(false)
    private var thread: Thread? = null

    // Warm Cmaj9 arpeggio frequencies (Hz)
    private val notes = doubleArrayOf(261.63, 329.63, 392.00, 493.88, 587.33, 493.88, 392.00, 329.63)

    fun start(outputStream: OutputStream) {
        stop()
        running.set(true)

        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val samplesPerFrame = AudioConfig.SAMPLE_RATE * AudioConfig.FRAME_MS / 1000
            val buffer = ByteArray(AudioConfig.FRAME_BYTES)
            val noteDurationSamples = (AudioConfig.SAMPLE_RATE * 0.45).toInt()
            var globalSampleIndex = 0L
            var nextFrameTimeNs = System.nanoTime()
            val frameDurationNs = AudioConfig.FRAME_MS * 1_000_000L

            try {
                while (running.get()) {
                    var offset = 0
                    for (i in 0 until samplesPerFrame) {
                        val noteIdx = ((globalSampleIndex / noteDurationSamples) % notes.size).toInt()
                        val posInNote = (globalSampleIndex % noteDurationSamples).toDouble() / AudioConfig.SAMPLE_RATE
                        val freq = notes[noteIdx]
                        val env = exp(-posInNote * 3.8) * (1.0 - exp(-posInNote * 90.0))

                        val t = globalSampleIndex.toDouble() / AudioConfig.SAMPLE_RATE
                        val fundamental = sin(2.0 * PI * freq * t)
                        val harmonic = 0.25 * sin(2.0 * PI * freq * 2.0 * t)
                        val pad = 0.15 * sin(2.0 * PI * 130.81 * t) // soft C3 bass pad

                        val value = ((fundamental + harmonic) * env * 0.45 + pad * 0.35).coerceIn(-0.95, 0.95)
                        val pcm = (value * 32767.0).toInt().toShort()

                        val low = (pcm.toInt() and 0xFF).toByte()
                        val high = ((pcm.toInt() shr 8) and 0xFF).toByte()
                        // Left channel
                        buffer[offset++] = low
                        buffer[offset++] = high
                        // Right channel
                        buffer[offset++] = low
                        buffer[offset++] = high

                        globalSampleIndex++
                    }

                    outputStream.write(buffer, 0, buffer.size)
                    onLevel(AudioConfig.computeRmsLevel(buffer, buffer.size))

                    nextFrameTimeNs += frameDurationNs
                    val sleepNs = nextFrameTimeNs - System.nanoTime()
                    if (sleepNs > 0) {
                        Thread.sleep(sleepNs / 1_000_000L, (sleepNs % 1_000_000L).toInt())
                    } else if (sleepNs < -frameDurationNs * 5) {
                        nextFrameTimeNs = System.nanoTime()
                    }
                }
            } catch (_: Exception) {
            } finally {
                onLevel(0f)
                try {
                    outputStream.close()
                } catch (_: Exception) {
                }
            }
        }, "TestToneCapturer").apply { start() }
    }

    fun stop() {
        running.set(false)
        thread?.interrupt()
        thread = null
        onLevel(0f)
    }
}
