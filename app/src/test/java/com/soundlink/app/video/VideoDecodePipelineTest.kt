package com.soundlink.app.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class VideoDecodePipelineTest {

    @Test
    fun slowDecoderNeverBlocksIncomingNetworkThread() {
        // Simulate a lagging hardware decoder taking 35ms per frame
        val decodedCount = AtomicInteger(0)
        val slowDecoder = object : VideoHardwareDecoderPort {
            override fun decodeFrame(frame: VideoFramePacket): Boolean {
                Thread.sleep(35)
                decodedCount.incrementAndGet()
                return true
            }

            override fun reset() = Unit
        }

        val pipeline = VideoDecodePipeline(
            decoderPort = slowDecoder,
            onRequestKeyFrame = {},
            maxQueueSize = 4
        )

        try {
            val startMs = System.currentTimeMillis()
            // Burst 60 frames as if arriving on the TCP read thread
            repeat(60) { idx ->
                val flags = if (idx == 0) VideoWireCodec.FLAG_KEY_FRAME else 0
                val pkt = VideoWireCodec.encode(flags, 1280, 720, idx * 33_000L, ByteArray(1024))
                pipeline.onVideoFrame(pkt)
            }
            val enqueueElapsedMs = System.currentTimeMillis() - startMs

            assertTrue(
                "Enqueueing 60 frames must NEVER block TCP thread (took ${enqueueElapsedMs}ms)",
                enqueueElapsedMs < 100L
            )
        } finally {
            pipeline.shutdown()
        }
    }

    @Test
    fun congestionDropsStaleFramesThrottlesKeyFrameRequestsAndRecoversOnIdr() {
        val decodedPts = CopyOnWriteArrayList<Long>()
        val gate = CountDownLatch(1)
        val idrDecodedLatch = CountDownLatch(1)
        val keyFrameRequests = AtomicInteger(0)
        val statsHistory = CopyOnWriteArrayList<VideoStats>()

        val decoder = object : VideoHardwareDecoderPort {
            override fun decodeFrame(frame: VideoFramePacket): Boolean {
                // Hold the worker on the first frame so the queue overflows deterministically
                if (frame.ptsUs == 1L) {
                    gate.await(2, TimeUnit.SECONDS)
                }
                decodedPts.add(frame.ptsUs)
                if (frame.ptsUs == 999L) {
                    idrDecodedLatch.countDown()
                }
                return true
            }

            override fun reset() = Unit
        }

        val pipeline = VideoDecodePipeline(
            decoderPort = decoder,
            onRequestKeyFrame = { keyFrameRequests.incrementAndGet() },
            onStats = { statsHistory.add(it) },
            maxQueueSize = 4,
            keyFrameRequestMinIntervalMs = 500L
        )

        try {
            // 1. Send initial keyframe (worker blocks on it)
            pipeline.onVideoFrame(VideoWireCodec.encode(VideoWireCodec.FLAG_KEY_FRAME, 1280, 720, 1L, ByteArray(16)))
            Thread.sleep(40) // let worker pick up frame 1

            // 2. Flood 25 P-frames while decoder is busy -> must overflow, drop stale frames, request keyframe once
            for (i in 2..26) {
                pipeline.onVideoFrame(VideoWireCodec.encode(0, 1280, 720, i.toLong(), ByteArray(16)))
            }

            // 3. Also send SPS/PPS config -> must NEVER be dropped
            pipeline.onVideoFrame(VideoWireCodec.encode(VideoWireCodec.FLAG_CONFIG, 1280, 720, 500L, ByteArray(8)))

            // 4. Send fresh IDR keyframe (pts = 999) -> must resume cleanly
            pipeline.onVideoFrame(VideoWireCodec.encode(VideoWireCodec.FLAG_KEY_FRAME, 1280, 720, 999L, ByteArray(16)))

            // Release worker
            gate.countDown()
            assertTrue("Fresh IDR keyframe was not decoded after congestion", idrDecodedLatch.await(3, TimeUnit.SECONDS))

            assertEquals(
                "KeyFrame requests must be throttled to 1 during a single congestion burst",
                1,
                keyFrameRequests.get()
            )
            assertTrue("SPS/PPS config packet (pts=500) must be preserved", decodedPts.contains(500L))
            assertTrue("Fresh IDR (pts=999) must be decoded", decodedPts.contains(999L))
            assertTrue(
                "Most stale P-frames should have been dropped to prevent lag buildup (decoded=${decodedPts.size})",
                decodedPts.size <= 5
            )
        } finally {
            pipeline.shutdown()
        }
    }

    @Test
    fun telemetryReportsFpsAndResetsOnStop() {
        val statsList = CopyOnWriteArrayList<VideoStats>()
        val statsLatch = CountDownLatch(1)
        var fakeClockMs = 1000L

        val decoder = object : VideoHardwareDecoderPort {
            override fun decodeFrame(frame: VideoFramePacket): Boolean {
                // Advance synthetic clock by 500ms on the 3rd frame to cross 1s reporting window
                if (frame.ptsUs == 3L) {
                    fakeClockMs += 1000L
                }
                return true
            }

            override fun reset() = Unit
        }

        val pipeline = VideoDecodePipeline(
            decoderPort = decoder,
            onRequestKeyFrame = {},
            onStats = {
                statsList.add(it)
                if (it.fps > 0) statsLatch.countDown()
            },
            clockMs = { fakeClockMs }
        )

        try {
            pipeline.onVideoFrame(VideoWireCodec.encode(VideoWireCodec.FLAG_KEY_FRAME, 1280, 720, 1L, ByteArray(8)))
            pipeline.onVideoFrame(VideoWireCodec.encode(0, 1280, 720, 2L, ByteArray(8)))
            pipeline.onVideoFrame(VideoWireCodec.encode(0, 1280, 720, 3L, ByteArray(8)))

            assertTrue("Telemetry should emit FPS after 1s window", statsLatch.await(3, TimeUnit.SECONDS))
            val reported = statsList.first { it.fps > 0 }
            assertEquals(3, reported.fps)

            pipeline.onVideoStopped()
            assertEquals(VideoStats(), statsList.last())
        } finally {
            pipeline.shutdown()
        }
    }

    @Test
    fun wifiBurstIsDecodedInsteadOfDiscarded() {
        // Wi-Fi Direct power save / channel hops deliver ~400ms of 30fps video at once
        val decoded = CountDownLatch(12)
        val requests = AtomicInteger(0)
        val pipeline = VideoDecodePipeline(
            decoderPort = object : VideoHardwareDecoderPort {
                override fun decodeFrame(frame: VideoFramePacket): Boolean {
                    Thread.sleep(5)
                    decoded.countDown()
                    return true
                }
                override fun reset() = Unit
            },
            onRequestKeyFrame = { requests.incrementAndGet() }
        )
        try {
            repeat(12) {
                val flags = if (it == 0) VideoWireCodec.FLAG_KEY_FRAME else 0
                pipeline.onVideoFrame(VideoWireCodec.encode(flags, 1280, 720, it.toLong(), ByteArray(64)))
            }
            assertTrue("${decoded.count} of 12 frames lost", decoded.await(2, TimeUnit.SECONDS))
            assertEquals(0, requests.get())
        } finally {
            pipeline.shutdown()
        }
    }

    @Test
    fun keepsRequestingKeyFrameWhileFrozen() {
        var now = 1000L
        val requests = AtomicInteger(0)
        val gate = CountDownLatch(1)
        val pipeline = VideoDecodePipeline(
            decoderPort = object : VideoHardwareDecoderPort {
                override fun decodeFrame(frame: VideoFramePacket): Boolean = gate.await(5, TimeUnit.SECONDS)
                override fun reset() = Unit
            },
            onRequestKeyFrame = { requests.incrementAndGet() },
            maxQueueSize = 2,
            clockMs = { now }
        )
        try {
            repeat(10) { pipeline.onVideoFrame(VideoWireCodec.encode(0, 1280, 720, it.toLong(), ByteArray(8))) }
            assertEquals(1, requests.get())
            now += 600L
            pipeline.onVideoFrame(VideoWireCodec.encode(0, 1280, 720, 11L, ByteArray(8)))
            assertEquals(2, requests.get())
        } finally {
            gate.countDown()
            pipeline.shutdown()
        }
    }
}
