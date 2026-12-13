package com.soundlink.app.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

/**
 * Thin Android adapter implementing [AudioSink] over low-latency [AudioTrack].
 */
class AudioTrackSink : AudioSink {
    private val track: AudioTrack

    init {
        val minBuf = AudioTrack.getMinBufferSize(
            AudioConfig.SAMPLE_RATE,
            AndroidAudioFormat.CHANNEL_OUT_MASK,
            AndroidAudioFormat.ENCODING
        ).coerceAtLeast(AudioConfig.FRAME_BYTES * 4)

        track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AndroidAudioFormat.ENCODING)
                    .setSampleRate(AudioConfig.SAMPLE_RATE)
                    .setChannelMask(AndroidAudioFormat.CHANNEL_OUT_MASK)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
    }

    override fun write(pcm: ByteArray, offset: Int, length: Int) {
        track.write(pcm, offset, length, AudioTrack.WRITE_BLOCKING)
    }

    override fun play() {
        track.play()
    }

    override fun pauseAndFlush() {
        track.pause()
        track.flush()
    }

    override fun setVolume(volume: Float) {
        track.setVolume(volume)
    }

    override fun close() {
        try {
            track.pause()
            track.flush()
            track.release()
        } catch (_: Exception) {
        }
    }
}
