package com.soundlink.app.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Process
import android.util.Log
import androidx.annotation.RequiresApi
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Thin Android adapter implementing [PcmFrameSource] over MediaProjection + AudioRecord.
 */
class AudioRecordFrameSource private constructor(
    private val record: AudioRecord,
    private val projection: MediaProjection,
    private val ownsProjection: Boolean
) : PcmFrameSource {

    companion object {
        private const val TAG = "AudioRecordFrameSource"

        @RequiresApi(Build.VERSION_CODES.Q)
        @SuppressLint("MissingPermission")
        fun open(
            projection: MediaProjection,
            targetUids: Set<Int> = emptySet(),
            ownsProjection: Boolean = true
        ): Result<AudioRecordFrameSource> {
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
                .setEncoding(AndroidAudioFormat.ENCODING)
                .setSampleRate(AudioConfig.SAMPLE_RATE)
                .setChannelMask(AndroidAudioFormat.CHANNEL_IN_MASK)
                .build()

            val minBuf = AudioRecord.getMinBufferSize(
                AudioConfig.SAMPLE_RATE,
                AndroidAudioFormat.CHANNEL_IN_MASK,
                AndroidAudioFormat.ENCODING
            ).coerceAtLeast(AudioConfig.FRAME_BYTES * 3)

            val record = try {
                AudioRecord.Builder()
                    .setAudioFormat(audioFormat)
                    .setBufferSizeInBytes(minBuf * 2)
                    .setAudioPlaybackCaptureConfig(captureConfig)
                    .build()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to build AudioRecord", e)
                if (ownsProjection) projection.stop()
                return Result.failure(IllegalStateException("無法啟動系統音訊擷取：${e.localizedMessage}", e))
            }

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                if (ownsProjection) projection.stop()
                return Result.failure(IllegalStateException("系統音訊擷取器初始化失敗"))
            }

            record.startRecording()
            return Result.success(AudioRecordFrameSource(record, projection, ownsProjection))
        }
    }

    private val closed = AtomicBoolean(false)

    override fun readFrame(dest: ByteArray, isRunning: () -> Boolean): Boolean {
        var offset = 0
        while (offset < dest.size && isRunning() && !closed.get()) {
            val read = record.read(dest, offset, dest.size - offset)
            if (read > 0) {
                offset += read
            } else if (read < 0) {
                Log.w(TAG, "AudioRecord read error: $read")
                return false
            }
        }
        return offset == dest.size
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            record.stop()
        } catch (_: Exception) {
        }
        try {
            record.release()
        } catch (_: Exception) {
        }
        if (ownsProjection) {
            try {
                projection.stop()
            } catch (_: Exception) {
            }
        }
    }
}
