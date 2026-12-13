package com.soundlink.app.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Process
import android.util.Log
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

class SystemAudioCapturer(
    private val onLevel: (Float) -> Unit,
    private val onError: (String) -> Unit
) {
    companion object {
        private const val TAG = "SystemAudioCapturer"
    }

    private val running = AtomicBoolean(false)
    private var captureThread: Thread? = null
    private var audioRecord: AudioRecord? = null
    private var mediaProjection: MediaProjection? = null

    @SuppressLint("MissingPermission")
    fun start(
        projection: MediaProjection,
        outputStream: OutputStream,
        targetUids: Set<Int> = emptySet(),
        codec: AudioCodec = AudioCodec.PCM_LOSSLESS,
        shouldSendPacket: () -> Boolean = { true }
    ) {
        stop()
        mediaProjection = projection

        val configBuilder = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)

        val myUid = Process.myUid()
        val filteredTargetUids = targetUids.filter { it != myUid }
        if (filteredTargetUids.isNotEmpty()) {
            filteredTargetUids.forEach { uid -> configBuilder.addMatchingUid(uid) }
        } else {
            configBuilder.excludeUid(myUid)
        }

        val captureConfig = configBuilder.build()

        val audioFormat = AudioFormat.Builder()
            .setEncoding(AudioConfig.ENCODING)
            .setSampleRate(AudioConfig.SAMPLE_RATE)
            .setChannelMask(AudioConfig.CHANNEL_IN_MASK)
            .build()

        val minBuf = AudioRecord.getMinBufferSize(
            AudioConfig.SAMPLE_RATE,
            AudioConfig.CHANNEL_IN_MASK,
            AudioConfig.ENCODING
        ).coerceAtLeast(AudioConfig.FRAME_BYTES * 3)

        val record = try {
            AudioRecord.Builder()
                .setAudioFormat(audioFormat)
                .setBufferSizeInBytes(minBuf * 2)
                .setAudioPlaybackCaptureConfig(captureConfig)
                .build()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to build AudioRecord", e)
            onError("無法啟動系統音訊擷取：${e.localizedMessage}")
            projection.stop()
            return
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            projection.stop()
            onError("系統音訊擷取器初始化失敗")
            return
        }

        audioRecord = record
        running.set(true)
        record.startRecording()

        captureThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val pcmBuffer = ByteArray(AudioConfig.FRAME_BYTES)
            val adpcmEncoder = if (codec == AudioCodec.ADPCM_LOW_BW) ImaAdpcmCodec.Encoder() else null
            val adpcmBlock = if (codec == AudioCodec.ADPCM_LOW_BW) ByteArray(ImaAdpcmCodec.BLOCK_BYTES) else null

            try {
                AudioConfig.writeStreamHeader(outputStream, codec)
                var frameCounter = 0
                while (running.get()) {
                    var offset = 0
                    while (offset < pcmBuffer.size && running.get()) {
                        val read = record.read(pcmBuffer, offset, pcmBuffer.size - offset)
                        if (read > 0) {
                            offset += read
                        } else if (read < 0) {
                            Log.w(TAG, "AudioRecord read error: $read")
                            break
                        }
                    }
                    if (offset < pcmBuffer.size) break

                    // Save radio & CPU power: skip transmitting when peer is muted
                    if (shouldSendPacket()) {
                        if (adpcmEncoder != null && adpcmBlock != null) {
                            adpcmEncoder.encodeBlock(pcmBuffer, adpcmBlock)
                            outputStream.write(adpcmBlock, 0, adpcmBlock.size)
                        } else {
                            outputStream.write(pcmBuffer, 0, pcmBuffer.size)
                        }
                    }
                    // Compute & report UI meter at ~12.5 Hz (every 80ms) instead of 100 Hz
                    if ((frameCounter++ and 7) == 0) {
                        onLevel(AudioConfig.computeRmsLevel(pcmBuffer, pcmBuffer.size))
                    }
                }
            } catch (e: Exception) {
                if (running.get()) {
                    Log.w(TAG, "Capture loop ended: ${e.message}")
                }
            } finally {
                onLevel(0f)
                try {
                    outputStream.close()
                } catch (_: Exception) {
                }
            }
        }, "SystemAudioCapturer").apply { start() }
    }

    fun stop() {
        running.set(false)
        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }
        try {
            audioRecord?.release()
        } catch (_: Exception) {
        }
        audioRecord = null

        try {
            mediaProjection?.stop()
        } catch (_: Exception) {
        }
        mediaProjection = null

        captureThread?.interrupt()
        captureThread = null
        onLevel(0f)
    }
}
