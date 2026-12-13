package com.soundlink.app.audio

/**
 * Seam for producing 10ms stereo 16-bit PCM frames ([AudioConfig.FRAME_BYTES] bytes per frame).
 * Two real adapters: [AudioRecordFrameSource] (Android MediaProjection) and [TestToneFrameSource] (pure JVM synth).
 */
interface PcmFrameSource : AutoCloseable {
    /**
     * Fills [dest] with exactly [AudioConfig.FRAME_BYTES] bytes of PCM audio.
     * Returns false when the source ends or [isRunning] becomes false.
     */
    fun readFrame(dest: ByteArray, isRunning: () -> Boolean): Boolean

    override fun close() = Unit
}
