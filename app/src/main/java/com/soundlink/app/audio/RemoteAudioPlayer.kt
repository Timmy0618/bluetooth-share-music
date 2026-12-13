package com.soundlink.app.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import android.util.Log
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean

class RemoteAudioPlayer(
    private val onLevel: (Float) -> Unit
) {
    companion object {
        private const val TAG = "RemoteAudioPlayer"
        // Pre-fill 40ms (4 x 10ms frames) before starting playback to prevent jitter underrun clicks
        private const val PREBUFFER_FRAMES = 4
        // Nearby Connections delivers Wi-Fi Direct streams in ~32KB bursts (~160ms PCM);
        // only drop 1 frame gently if backlog truly exceeds ~350ms (35 frames)
        private const val CATCHUP_THRESHOLD_FRAMES = 35
    }

    private val running = AtomicBoolean(false)

    @Volatile
    private var listening = false

    @Volatile
    private var volume = 0.85f

    @Volatile
    private var audioTrack: AudioTrack? = null

    private var playbackThread: Thread? = null

    fun setListening(enabled: Boolean) {
        listening = enabled
        val track = audioTrack ?: return
        try {
            track.setVolume(if (enabled) volume else 0f)
        } catch (_: Exception) {
        }
    }

    fun setVolume(newVolume: Float) {
        volume = newVolume.coerceIn(0f, 1f)
        val track = audioTrack ?: return
        try {
            track.setVolume(if (listening) volume else 0f)
        } catch (_: Exception) {
        }
    }

    fun start(inputStream: InputStream) {
        stop()

        val minBuf = AudioTrack.getMinBufferSize(
            AudioConfig.SAMPLE_RATE,
            AudioConfig.CHANNEL_OUT_MASK,
            AudioConfig.ENCODING
        ).coerceAtLeast(AudioConfig.FRAME_BYTES * 4)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioConfig.ENCODING)
                    .setSampleRate(AudioConfig.SAMPLE_RATE)
                    .setChannelMask(AudioConfig.CHANNEL_OUT_MASK)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()

        track.setVolume(if (listening) volume else 0f)
        audioTrack = track
        running.set(true)

        playbackThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            try {
                val codec = AudioConfig.readStreamHeader(inputStream) ?: return@Thread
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

                var prebufferedCount = 0
                var startedPlayback = false
                var framesSinceDrop = 0

                while (running.get()) {
                    // Gently drop at most 1 stale frame every 10 frames only when true lag > 350ms
                    val avail = inputStream.available()
                    if (avail > wireBlockSize * CATCHUP_THRESHOLD_FRAMES && framesSinceDrop >= 10) {
                        if (!readExact(inputStream, wireBuffer, wireBlockSize)) break
                        framesSinceDrop = 0
                    } else {
                        framesSinceDrop++
                    }

                    if (!readExact(inputStream, wireBuffer, wireBlockSize)) break

                    if (codec == AudioCodec.ADPCM_LOW_BW) {
                        ImaAdpcmCodec.decodeBlock(wireBuffer, pcmBuffer)
                    }

                    onLevel(AudioConfig.computeRmsLevel(pcmBuffer, pcmBuffer.size))
                    if (listening) {
                        track.write(pcmBuffer, 0, pcmBuffer.size, AudioTrack.WRITE_BLOCKING)
                        if (!startedPlayback) {
                            prebufferedCount++
                            if (prebufferedCount >= PREBUFFER_FRAMES) {
                                track.play()
                                startedPlayback = true
                            }
                        }
                    } else if (startedPlayback) {
                        track.pause()
                        track.flush()
                        startedPlayback = false
                        prebufferedCount = 0
                    }
                }
            } catch (e: Exception) {
                if (running.get()) {
                    Log.w(TAG, "Remote playback loop ended: ${e.message}")
                }
            } finally {
                onLevel(0f)
                try {
                    inputStream.close()
                } catch (_: Exception) {
                }
                releaseTrack(track)
            }
        }, "RemoteAudioPlayer").apply { start() }
    }

    private fun readExact(input: InputStream, dest: ByteArray, length: Int): Boolean {
        var offset = 0
        while (offset < length && running.get()) {
            val n = input.read(dest, offset, length - offset)
            if (n <= 0) return false
            offset += n
        }
        return offset == length
    }

    private fun releaseTrack(track: AudioTrack) {
        try {
            track.pause()
            track.flush()
            track.release()
        } catch (_: Exception) {
        }
        if (audioTrack === track) {
            audioTrack = null
        }
    }

    fun stop() {
        running.set(false)
        playbackThread?.interrupt()
        playbackThread = null
        audioTrack?.let { releaseTrack(it) }
        onLevel(0f)
    }
}
