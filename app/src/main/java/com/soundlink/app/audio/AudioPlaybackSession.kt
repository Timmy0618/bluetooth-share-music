package com.soundlink.app.audio

import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Deep, pure-JVM audio playback module absorbing stream decoding, frame-aligned backlog catchup,
 * 4-frame jitter prebuffering, mute/flush transitions, and 12.5 Hz RMS metering.
 */
class AudioPlaybackSession(
    private val onLevel: (Float) -> Unit = {},
    private val catchupThresholdFrames: Int = CATCHUP_THRESHOLD_FRAMES,
    private val dropCooldownFrames: Int = 10,
    private val prebufferFrames: Int = PREBUFFER_FRAMES
) {
    companion object {
        // Nearby Connections delivers Wi-Fi Direct streams in ~32KB bursts (~160ms PCM);
        // only drop 1 frame gently if backlog truly exceeds ~350ms (35 frames).
        const val CATCHUP_THRESHOLD_FRAMES = 35
        // Pre-fill 40ms (4 x 10ms frames) before starting playback to prevent jitter underrun clicks.
        const val PREBUFFER_FRAMES = 4
    }

    data class Stats(
        val codec: AudioCodec,
        val framesEmitted: Int,
        val framesDropped: Int,
        val playCount: Int,
        val pauseFlushCount: Int
    )

    private val running = AtomicBoolean(false)

    @Volatile
    private var listening = false

    @Volatile
    private var volume = 0.85f

    @Volatile
    private var activeSink: AudioSink? = null

    private var playbackThread: Thread? = null

    fun setListening(enabled: Boolean) {
        listening = enabled
        val sink = activeSink ?: return
        try {
            sink.setVolume(if (enabled) volume else 0f)
        } catch (_: Exception) {
        }
    }

    fun setVolume(newVolume: Float) {
        volume = newVolume.coerceIn(0f, 1f)
        val sink = activeSink ?: return
        try {
            sink.setVolume(if (listening) volume else 0f)
        } catch (_: Exception) {
        }
    }

    fun start(
        inputStream: InputStream,
        sinkFactory: () -> AudioSink,
        beforeLoop: () -> Unit = {}
    ) {
        stop()
        val sink = sinkFactory()
        sink.setVolume(if (listening) volume else 0f)
        activeSink = sink
        running.set(true)

        playbackThread = Thread({
            beforeLoop()
            processStream(
                inputStream = inputStream,
                sink = sink,
                isRunning = { running.get() }
            )
        }, "AudioPlaybackSession").apply { start() }
    }

    /**
     * Synchronous receive + decode + prebuffer + mute/flush loop for deterministic JVM testing
     * and background thread execution.
     */
    fun processStream(
        inputStream: InputStream,
        sink: AudioSink,
        isRunning: () -> Boolean = { true }
    ): Stats? {
        activeSink = sink
        sink.setVolume(if (listening) volume else 0f)

        var framesEmitted = 0
        var framesDropped = 0
        var playCount = 0
        var pauseFlushCount = 0

        try {
            val codec = AudioConfig.readStreamHeader(inputStream) ?: return null
            val wireBlockSize = if (codec == AudioCodec.ADPCM_LOW_BW) {
                ImaAdpcmCodec.BLOCK_BYTES
            } else {
                AudioConfig.FRAME_BYTES
            }
            val wireBuffer = ByteArray(wireBlockSize)
            val pcmBuffer = if (codec == AudioCodec.ADPCM_LOW_BW) {
                ByteArray(AudioConfig.FRAME_BYTES)
            } else {
                wireBuffer
            }

            var framesSinceDrop = dropCooldownFrames
            var prebufferedCount = 0
            var startedPlayback = false
            var frameCounter = 0

            while (isRunning()) {
                val avail = inputStream.available()
                if (avail > wireBlockSize * catchupThresholdFrames && framesSinceDrop >= dropCooldownFrames) {
                    if (!readExact(inputStream, wireBuffer, wireBlockSize, isRunning)) break
                    framesDropped++
                    framesSinceDrop = 0
                } else {
                    framesSinceDrop++
                }

                if (!readExact(inputStream, wireBuffer, wireBlockSize, isRunning)) break

                if (codec == AudioCodec.ADPCM_LOW_BW) {
                    ImaAdpcmCodec.decodeBlock(wireBuffer, pcmBuffer)
                }

                // Report meter at ~12.5 Hz (every 80ms) to avoid excessive UI recomposition
                if ((frameCounter++ and 7) == 0) {
                    onLevel(AudioConfig.computeRmsLevel(pcmBuffer, pcmBuffer.size))
                }

                if (listening) {
                    sink.write(pcmBuffer, 0, pcmBuffer.size)
                    if (!startedPlayback) {
                        prebufferedCount++
                        if (prebufferedCount >= prebufferFrames) {
                            sink.play()
                            startedPlayback = true
                            playCount++
                        }
                    }
                } else if (startedPlayback) {
                    sink.pauseAndFlush()
                    startedPlayback = false
                    prebufferedCount = 0
                    pauseFlushCount++
                }
                framesEmitted++
            }

            return Stats(
                codec = codec,
                framesEmitted = framesEmitted,
                framesDropped = framesDropped,
                playCount = playCount,
                pauseFlushCount = pauseFlushCount
            )
        } catch (_: Exception) {
            return null
        } finally {
            onLevel(0f)
            try {
                inputStream.close()
            } catch (_: Exception) {
            }
            releaseSink(sink)
        }
    }

    fun stop() {
        running.set(false)
        playbackThread?.interrupt()
        playbackThread = null
        activeSink?.let { releaseSink(it) }
        onLevel(0f)
    }

    private fun releaseSink(sink: AudioSink) {
        try {
            sink.close()
        } catch (_: Exception) {
        }
        if (activeSink === sink) {
            activeSink = null
        }
    }

    private fun readExact(
        input: InputStream,
        dest: ByteArray,
        length: Int,
        isRunning: () -> Boolean
    ): Boolean {
        var offset = 0
        while (offset < length && isRunning()) {
            val n = input.read(dest, offset, length - offset)
            if (n <= 0) return false
            offset += n
        }
        return offset == length
    }
}
