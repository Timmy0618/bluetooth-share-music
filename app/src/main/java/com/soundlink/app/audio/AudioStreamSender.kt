package com.soundlink.app.audio

import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Deep, pure-JVM audio sending module shared by system audio capture and built-in test tone.
 * Owns 4-byte stream header framing, PCM/IMA-ADPCM encoding, peer-mute packet gating,
 * 12.5 Hz RMS metering, and clean source/stream teardown.
 */
class AudioStreamSender(
    private val onLevel: (Float) -> Unit = {}
) {
    data class Stats(
        val codec: AudioCodec,
        val framesRead: Int,
        val framesSent: Int,
        val framesSkippedByMute: Int
    )

    private val running = AtomicBoolean(false)
    private var activeSource: PcmFrameSource? = null
    private var senderThread: Thread? = null

    fun start(
        source: PcmFrameSource,
        outputStream: OutputStream,
        codec: AudioCodec = AudioCodec.PCM_LOSSLESS,
        shouldSendPacket: () -> Boolean = { true },
        threadName: String = "AudioStreamSender",
        beforeLoop: () -> Unit = {}
    ) {
        stop()
        activeSource = source
        running.set(true)

        senderThread = Thread({
            beforeLoop()
            sendLoop(
                source = source,
                outputStream = outputStream,
                codec = codec,
                shouldSendPacket = shouldSendPacket,
                isRunning = { running.get() }
            )
        }, threadName).apply { start() }
    }

    /**
     * Synchronous send loop for direct, deterministic JVM testing and background thread execution.
     */
    fun sendLoop(
        source: PcmFrameSource,
        outputStream: OutputStream,
        codec: AudioCodec = AudioCodec.PCM_LOSSLESS,
        shouldSendPacket: () -> Boolean = { true },
        isRunning: () -> Boolean = { true }
    ): Stats {
        val pcmBuffer = ByteArray(AudioConfig.FRAME_BYTES)
        val adpcmEncoder = if (codec == AudioCodec.ADPCM_LOW_BW) ImaAdpcmCodec.Encoder() else null
        // Batch 2 ADPCM blocks (20ms = 972 bytes) per write to halve Bluetooth/Nearby packet overhead
        val adpcmBatchBuffer = if (codec == AudioCodec.ADPCM_LOW_BW) ByteArray(ImaAdpcmCodec.BLOCK_BYTES * 2) else null
        val adpcmSingleBlock = if (codec == AudioCodec.ADPCM_LOW_BW) ByteArray(ImaAdpcmCodec.BLOCK_BYTES) else null
        var adpcmBatchOffset = 0

        var framesRead = 0
        var framesSent = 0
        var framesSkippedByMute = 0
        var frameCounter = 0

        try {
            AudioConfig.writeStreamHeader(outputStream, codec)
            while (isRunning()) {
                if (!source.readFrame(pcmBuffer, isRunning)) break
                framesRead++

                // Save radio & CPU power: skip transmitting when peer is muted
                if (shouldSendPacket()) {
                    if (adpcmEncoder != null && adpcmBatchBuffer != null && adpcmSingleBlock != null) {
                        adpcmEncoder.encodeBlock(pcmBuffer, adpcmSingleBlock)
                        System.arraycopy(adpcmSingleBlock, 0, adpcmBatchBuffer, adpcmBatchOffset, adpcmSingleBlock.size)
                        adpcmBatchOffset += adpcmSingleBlock.size
                        if (adpcmBatchOffset >= adpcmBatchBuffer.size) {
                            outputStream.write(adpcmBatchBuffer, 0, adpcmBatchOffset)
                            adpcmBatchOffset = 0
                        }
                    } else {
                        outputStream.write(pcmBuffer, 0, pcmBuffer.size)
                    }
                    framesSent++
                } else {
                    if (adpcmBatchOffset > 0 && adpcmBatchBuffer != null) {
                        outputStream.write(adpcmBatchBuffer, 0, adpcmBatchOffset)
                        adpcmBatchOffset = 0
                    }
                    framesSkippedByMute++
                }

                // Compute & report UI meter at ~12.5 Hz (every 80ms) instead of 100 Hz
                if ((frameCounter++ and 7) == 0) {
                    onLevel(AudioConfig.computeRmsLevel(pcmBuffer, pcmBuffer.size))
                }
            }
            if (adpcmBatchOffset > 0 && adpcmBatchBuffer != null) {
                outputStream.write(adpcmBatchBuffer, 0, adpcmBatchOffset)
            }
        } catch (_: Exception) {
            // Stream closed or interrupted
        } finally {
            onLevel(0f)
            try {
                source.close()
            } catch (_: Exception) {
            }
            try {
                outputStream.close()
            } catch (_: Exception) {
            }
        }

        return Stats(
            codec = codec,
            framesRead = framesRead,
            framesSent = framesSent,
            framesSkippedByMute = framesSkippedByMute
        )
    }

    fun stop() {
        running.set(false)
        try {
            activeSource?.close()
        } catch (_: Exception) {
        }
        activeSource = null
        senderThread?.interrupt()
        senderThread = null
        onLevel(0f)
    }
}
