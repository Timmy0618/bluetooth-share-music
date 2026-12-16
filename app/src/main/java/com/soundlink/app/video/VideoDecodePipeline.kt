package com.soundlink.app.video

import com.soundlink.app.session.VideoFrameSinkPort
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class VideoStats(
    val fps: Int = 0,
    val decodeMs: Long = 0L,
    val droppedFrames: Long = 0L
)

interface VideoHardwareDecoderPort {
    fun decodeFrame(frame: VideoFramePacket): Boolean
    fun reset()
}

/**
 * Pure-JVM, non-blocking video decode scheduler with bounded queue, congestion drop-to-keyframe
 * recovery, throttled keyframe requests, and 1 Hz telemetry.
 *
 * Guarantees the caller (e.g. TCP read thread) NEVER blocks on hardware MediaCodec decoding,
 * preventing video bursts or slow decoders from stalling audio or Ping/Pong frames.
 */
class VideoDecodePipeline(
    private val decoderPort: VideoHardwareDecoderPort,
    private val onRequestKeyFrame: () -> Unit,
    private val onStats: (VideoStats) -> Unit = {},
    private val maxQueueSize: Int = 15, // ~0.5s at 30fps: a Wi-Fi burst decodes in well under that
    private val keyFrameRequestMinIntervalMs: Long = 500L,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val nanoTime: () -> Long = { System.nanoTime() }
) : VideoFrameSinkPort {

    private val queueLock = Any()
    private val queue = LinkedBlockingQueue<VideoFramePacket>()
    private val running = AtomicBoolean(false)
    private val droppedCount = AtomicLong(0L)

    @Volatile
    private var workerThread: Thread? = null

    @Volatile
    private var droppingUntilKeyFrame = false

    @Volatile
    private var lastKeyFrameRequestMs = 0L

    override fun onVideoFrame(packet: ByteArray) {
        val frame = VideoWireCodec.decode(packet) ?: return
        ensureWorkerStarted()

        var shouldRequestKeyFrame = false
        synchronized(queueLock) {
            if (frame.isConfig) {
                // Config (SPS/PPS) is tiny and mandatory: never drop it.
                if (queue.size >= maxQueueSize) {
                    evictOldestNonConfigLocked()
                }
                queue.offer(frame)
                return
            }

            // Fresh IDR arrived -> resume cleanly!
            if (frame.isKeyFrame) droppingUntilKeyFrame = false

            if (droppingUntilKeyFrame) {
                droppedCount.incrementAndGet()
                shouldRequestKeyFrame = shouldThrottleKeyFrameRequestLocked()
            } else if (queue.size >= maxQueueSize) {
                // Decoder is falling behind: purge stale queued non-config frames to cap latency
                val evicted = purgeNonConfigFramesLocked()
                if (evicted > 0) {
                    droppedCount.addAndGet(evicted.toLong())
                }
                if (frame.isKeyFrame) {
                    // This frame itself is a clean IDR, enqueue immediately
                    queue.offer(frame)
                } else {
                    // Drop this P-frame and wait for a fresh IDR so decoder never shows artifacts
                    droppedCount.incrementAndGet()
                    droppingUntilKeyFrame = true
                    shouldRequestKeyFrame = shouldThrottleKeyFrameRequestLocked()
                }
            } else {
                queue.offer(frame)
            }
        }

        if (shouldRequestKeyFrame) {
            onRequestKeyFrame()
        }
    }

    override fun onVideoStopped() {
        stopWorker()
        synchronized(queueLock) {
            queue.clear()
            droppingUntilKeyFrame = false
        }
        droppedCount.set(0L)
        decoderPort.reset()
        onStats(VideoStats())
    }

    fun shutdown() {
        onVideoStopped()
    }

    private fun ensureWorkerStarted() {
        if (!running.compareAndSet(false, true)) return
        val thread = Thread({
            var windowStartMs = clockMs()
            var decodedInWindow = 0
            var totalDecodeNsInWindow = 0L

            while (running.get()) {
                val frame = try {
                    queue.poll(50, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    break
                } ?: continue

                val startNs = nanoTime()
                val rendered = try {
                    decoderPort.decodeFrame(frame)
                } catch (_: Exception) {
                    false
                }
                val elapsedNs = (nanoTime() - startNs).coerceAtLeast(0L)

                if (rendered && !frame.isConfig) {
                    decodedInWindow++
                    totalDecodeNsInWindow += elapsedNs
                }

                val nowMs = clockMs()
                val windowMs = nowMs - windowStartMs
                if (windowMs >= 1000L) {
                    val fps = ((decodedInWindow * 1000L) / windowMs).toInt()
                    val avgDecodeMs = if (decodedInWindow > 0) {
                        (totalDecodeNsInWindow / decodedInWindow) / 1_000_000L
                    } else {
                        0L
                    }
                    onStats(
                        VideoStats(
                            fps = fps,
                            decodeMs = avgDecodeMs,
                            droppedFrames = droppedCount.get()
                        )
                    )
                    windowStartMs = nowMs
                    decodedInWindow = 0
                    totalDecodeNsInWindow = 0L
                }
            }
        }, "VideoDecodeWorker").apply { isDaemon = true }
        workerThread = thread
        thread.start()
    }

    private fun stopWorker() {
        if (!running.compareAndSet(true, false)) return
        val t = workerThread
        workerThread = null
        t?.interrupt()
        try {
            t?.join(250)
        } catch (_: Exception) {
        }
    }

    private fun evictOldestNonConfigLocked() {
        val it = queue.iterator()
        while (it.hasNext()) {
            if (!it.next().isConfig) {
                it.remove()
                droppedCount.incrementAndGet()
                return
            }
        }
    }

    private fun purgeNonConfigFramesLocked(): Int {
        var removed = 0
        val it = queue.iterator()
        while (it.hasNext()) {
            if (!it.next().isConfig) {
                it.remove()
                removed++
            }
        }
        return removed
    }

    private fun shouldThrottleKeyFrameRequestLocked(): Boolean {
        val now = clockMs()
        if (now - lastKeyFrameRequestMs >= keyFrameRequestMinIntervalMs) {
            lastKeyFrameRequestMs = now
            return true
        }
        return false
    }
}
