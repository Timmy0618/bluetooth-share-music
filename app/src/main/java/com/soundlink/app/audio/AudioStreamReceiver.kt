package com.soundlink.app.audio

import java.io.InputStream

/**
 * Pure, testable audio stream receiver & decoder shared by RemoteAudioPlayer and automated audio tests.
 * Reads the 4-byte stream header, performs frame-aligned gentle catchup only on real backlog (>350ms),
 * decodes PCM or IMA-ADPCM blocks, and emits 10ms stereo 16-bit PCM frames.
 */
class AudioStreamReceiver(
    private val catchupThresholdFrames: Int = CATCHUP_THRESHOLD_FRAMES,
    private val dropCooldownFrames: Int = 10
) {
    companion object {
        // Nearby Connections delivers Wi-Fi Direct streams in ~32KB bursts (~160ms PCM);
        // only drop 1 frame gently if backlog truly exceeds ~350ms (35 frames).
        const val CATCHUP_THRESHOLD_FRAMES = 35
    }

    data class Stats(
        val codec: AudioCodec,
        val framesEmitted: Int,
        val framesDropped: Int
    )

    fun processStream(
        inputStream: InputStream,
        isRunning: () -> Boolean,
        onPcmFrame: (pcm: ByteArray, length: Int) -> Unit
    ): Stats? {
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

        var framesEmitted = 0
        var framesDropped = 0
        var framesSinceDrop = dropCooldownFrames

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

            onPcmFrame(pcmBuffer, pcmBuffer.size)
            framesEmitted++
        }

        return Stats(codec = codec, framesEmitted = framesEmitted, framesDropped = framesDropped)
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
