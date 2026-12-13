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
        ).coerceAtLeast(AudioConfig.FRAME_BYTES * 2)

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
        track.play()
        audioTrack = track
        running.set(true)

        playbackThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val buffer = ByteArray(AudioConfig.FRAME_BYTES)
            try {
                while (running.get()) {
                    val read = inputStream.read(buffer, 0, buffer.size)
                    if (read <= 0) break
                    onLevel(AudioConfig.computeRmsLevel(buffer, read))
                    if (listening) {
                        track.write(buffer, 0, read)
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
