package com.soundlink.app.audio

/**
 * Seam for playing decoded 10ms stereo 16-bit PCM frames.
 * Two real adapters: [AudioTrackSink] (Android AudioTrack) and in-memory test sinks.
 */
interface AudioSink : AutoCloseable {
    fun write(pcm: ByteArray, offset: Int, length: Int)
    fun play()
    fun pauseAndFlush()
    fun setVolume(volume: Float)
    override fun close() = Unit
}
