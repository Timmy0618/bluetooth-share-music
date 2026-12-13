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
        targetUids: Set<Int> = emptySet()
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
            // Prevent audio feedback loop when both devices share & listen simultaneously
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
        ).coerceAtLeast(AudioConfig.FRAME_BYTES * 2)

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
            val buffer = ByteArray(AudioConfig.FRAME_BYTES)
            try {
                while (running.get()) {
                    val read = record.read(buffer, 0, buffer.size)
                    if (read > 0) {
                        outputStream.write(buffer, 0, read)
                        onLevel(AudioConfig.computeRmsLevel(buffer, read))
                    } else if (read < 0) {
                        Log.w(TAG, "AudioRecord read error: $read")
                        break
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
