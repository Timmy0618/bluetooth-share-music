package com.soundlink.app.audio

import com.soundlink.app.model.DiscoveredPeer
import com.soundlink.app.model.PendingConnection
import com.soundlink.app.model.TransportMode
import com.soundlink.app.transport.LanTcpTransport
import com.soundlink.app.transport.TransportListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin

/**
 * Automated end-to-end audio quality, sender-gating, prebuffer, and continuity tests.
 * Exercises the real [AudioStreamSender] and [AudioPlaybackSession] modules directly.
 */
class AudioStreamQualityTest {

    @Test
    fun nearby32KbBurstsHaveZeroDropsAndBitExact_pcmLossless() {
        val totalFrames = 100 // 1.0 second
        val expectedPcm = generateContinuousStereoSine(totalFrames)
        val wireBytes = encodeViaRealSender(expectedPcm, AudioCodec.PCM_LOSSLESS)

        val (stats, receivedPcm) = runThroughBurstPipe(wireBytes, burstSizeBytes = 32_768)

        assertNotNull(stats)
        assertEquals(AudioCodec.PCM_LOSSLESS, stats!!.codec)
        assertEquals("Normal 32KB Nearby bursts must NOT trigger frame drops", 0, stats.framesDropped)
        assertEquals(totalFrames, stats.framesEmitted)
        assertEquals("Should start playback once after prebuffer", 1, stats.playCount)
        assertTrue("Lossless PCM must be bit-exact", expectedPcm.contentEquals(receivedPcm))
        assertEquals("Expected zero audible clicks", 0, countPhaseClicks(receivedPcm))
    }

    @Test
    fun nearby32KbBurstsHaveZeroDropsAndCleanAudio_adpcm() {
        val totalFrames = 100 // 1.0 second
        val expectedPcm = generateContinuousStereoSine(totalFrames)
        val wireBytes = encodeViaRealSender(expectedPcm, AudioCodec.ADPCM_LOW_BW)

        // Nearby delivers ~16KB-32KB bursts; for ADPCM (48.6 KB/s), 12KB is ~250ms
        val (stats, receivedPcm) = runThroughBurstPipe(wireBytes, burstSizeBytes = 12_000)

        assertNotNull(stats)
        assertEquals(AudioCodec.ADPCM_LOW_BW, stats!!.codec)
        assertEquals("Normal ADPCM bursts must NOT trigger frame drops", 0, stats.framesDropped)
        assertEquals(totalFrames, stats.framesEmitted)
        assertEquals("Expected zero audible clicks in ADPCM output", 0, countPhaseClicks(receivedPcm, threshold = 6500))

        val snrDb = computeSnrDb(expectedPcm, receivedPcm)
        assertTrue("Expected ADPCM SNR > 24 dB, got $snrDb dB", snrDb > 24.0)
    }

    @Test
    fun extremeBacklogCatchupStaysFrameAlignedWithNoStatic() {
        val totalFrames = 60
        val expectedPcm = generateContinuousStereoSine(totalFrames)
        val wireBytes = encodeViaRealSender(expectedPcm, AudioCodec.PCM_LOSSLESS)

        val pipeIn = PipedInputStream(wireBytes.size + 1024)
        val pipeOut = PipedOutputStream(pipeIn)
        pipeOut.write(wireBytes)
        pipeOut.close()

        val sink = RecordingAudioSink()
        val session = AudioPlaybackSession().apply { setListening(true) }
        val stats = session.processStream(pipeIn, sink, isRunning = { true })

        assertNotNull(stats)
        assertTrue("Expected gentle catchup to drop at least 1 stale frame on 600ms backlog", stats!!.framesDropped > 0)
        assertEquals(totalFrames, stats.framesEmitted + stats.framesDropped)

        val lastExpected = expectedPcm.copyOfRange(
            (totalFrames - 1) * AudioConfig.FRAME_BYTES,
            totalFrames * AudioConfig.FRAME_BYTES
        )
        assertTrue(
            "After catchup drops, audio stream must remain 100% byte-aligned (no static!)",
            lastExpected.contentEquals(sink.frames.last())
        )
    }

    @Test
    fun senderSkipsPacketsWhenPeerMutedAndThrottlesMeterTo12_5Hz() {
        val levelReports = AtomicInteger(0)
        val sender = AudioStreamSender(onLevel = { levelReports.incrementAndGet() })
        val out = ByteArrayOutputStream()
        var frameIdx = 0

        val stats = sender.sendLoop(
            source = TestToneFrameSource(paceRealtime = false, maxFrames = 16),
            outputStream = out,
            codec = AudioCodec.ADPCM_LOW_BW,
            shouldSendPacket = {
                // Mute first 8 frames, unmute next 8 frames
                val send = frameIdx >= 8
                frameIdx++
                send
            }
        )

        assertEquals(16, stats.framesRead)
        assertEquals(8, stats.framesSkippedByMute)
        assertEquals(8, stats.framesSent)
        assertEquals(
            AudioConfig.STREAM_HEADER_BYTES + 8 * ImaAdpcmCodec.BLOCK_BYTES,
            out.size()
        )
        // 16 frames -> reported at frame 0, frame 8, plus 1 reset(0f) in finally = 3
        assertEquals(3, levelReports.get())
    }

    @Test
    fun playbackPrebuffersBeforePlayAndFlushesOnMuteToggle() {
        val totalFrames = 20
        val pcm = generateContinuousStereoSine(totalFrames)
        val wireBytes = encodeViaRealSender(pcm, AudioCodec.PCM_LOSSLESS)

        val session = AudioPlaybackSession(prebufferFrames = 4)
        session.setListening(true)

        var framesSeen = 0
        val sink = object : RecordingAudioSink() {
            override fun write(pcm: ByteArray, offset: Int, length: Int) {
                super.write(pcm, offset, length)
                framesSeen++
                if (framesSeen == 6) {
                    // Mute mid-stream: next frame must pause & flush
                    session.setListening(false)
                }
            }
        }

        val stats = session.processStream(ByteArrayInputStream(wireBytes), sink)
        assertNotNull(stats)
        assertEquals(1, stats!!.playCount)
        assertEquals(1, stats.pauseFlushCount)
        assertEquals("Play must occur exactly after 4 prebuffer frames", 4, sink.framesWrittenAtFirstPlay)
        assertEquals(1, sink.pauseAndFlushCalls)
        assertTrue(sink.closed)
    }

    @Test
    fun realTcpLoopbackStreamingEndToEnd_bothCodecs() {
        for (codec in AudioCodec.entries) {
            verifyTcpLoopback(codec)
        }
    }

    private fun verifyTcpLoopback(codec: AudioCodec) {
        val port = ServerSocket(0).use { it.localPort }
        val connectedLatch = CountDownLatch(2)
        val audioReceivedLatch = CountDownLatch(1)
        val sink = RecordingAudioSink()
        val receiverStats = AtomicReference<AudioPlaybackSession.Stats?>()

        val serverTransport = LanTcpTransport(port, object : NoOpListener() {
            override fun onConnected(peerId: String, peerName: String, mode: TransportMode) {
                connectedLatch.countDown()
            }
        })
        val clientTransport = LanTcpTransport(port + 1, object : NoOpListener() {
            override fun onConnected(peerId: String, peerName: String, mode: TransportMode) {
                connectedLatch.countDown()
            }

            override fun onAudioStreamReceived(inputStream: InputStream) {
                Thread {
                    val session = AudioPlaybackSession().apply { setListening(true) }
                    val stats = session.processStream(inputStream, sink)
                    receiverStats.set(stats)
                    audioReceivedLatch.countDown()
                }.start()
            }
        })

        try {
            serverTransport.startDiscoveryAndAdvertising("ServerPhone")
            Thread.sleep(150)
            clientTransport.connectToPeer("127.0.0.1:$port", "ClientPhone")
            assertTrue("TCP loopback failed to connect", connectedLatch.await(5, TimeUnit.SECONDS))

            val totalFrames = 50 // 500ms
            val expectedPcm = generateContinuousStereoSine(totalFrames)
            val outStream = serverTransport.openAudioSendStream()
            assertNotNull(outStream)

            // Use the REAL AudioStreamSender over real TCP socket!
            val sender = AudioStreamSender()
            sender.sendLoop(
                source = ByteArrayFrameSource(expectedPcm),
                outputStream = outStream!!,
                codec = codec,
                // Live capture is paced; an instant 500ms burst would rightly trigger latency catch-up
                shouldSendPacket = { Thread.sleep(5); true }
            )

            assertTrue("Timed out waiting for TCP audio stream ($codec)", audioReceivedLatch.await(5, TimeUnit.SECONDS))
            val stats = receiverStats.get()
            assertNotNull(stats)
            assertEquals(codec, stats!!.codec)
            assertEquals("Unexpected frame drops over loopback ($codec)", 0, stats.framesDropped)
            assertEquals(totalFrames, stats.framesEmitted)

            val actualPcm = sink.allBytes()
            val clickThreshold = if (codec == AudioCodec.PCM_LOSSLESS) 5000 else 6500
            assertEquals("Clicks detected in TCP loopback ($codec)", 0, countPhaseClicks(actualPcm, clickThreshold))
            if (codec == AudioCodec.PCM_LOSSLESS) {
                assertTrue("Lossless TCP audio mismatch", expectedPcm.contentEquals(actualPcm))
            } else {
                val snr = computeSnrDb(expectedPcm, actualPcm)
                assertTrue("ADPCM TCP SNR too low: $snr dB", snr > 20.0)
            }
        } finally {
            clientTransport.disconnect()
            serverTransport.disconnect()
        }
    }

    private fun runThroughBurstPipe(
        wireBytes: ByteArray,
        burstSizeBytes: Int
    ): Pair<AudioPlaybackSession.Stats?, ByteArray> {
        val burstInput = DeterministicBurstInputStream(wireBytes, burstSizeBytes)
        val sink = RecordingAudioSink()
        val session = AudioPlaybackSession().apply { setListening(true) }
        val stats = session.processStream(burstInput, sink)
        return stats to sink.allBytes()
    }

    /**
     * Deterministically simulates a transport delivering data in bursts of [burstSizeBytes]
     * without thread-scheduling races on loaded CI runners.
     */
    private class DeterministicBurstInputStream(
        private val data: ByteArray,
        private val burstSizeBytes: Int
    ) : InputStream() {
        private var pos = 0

        override fun available(): Int = minOf(burstSizeBytes, data.size - pos)

        override fun read(): Int {
            if (pos >= data.size) return -1
            return data[pos++].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (pos >= data.size) return -1
            val toRead = minOf(len, burstSizeBytes, data.size - pos)
            System.arraycopy(data, pos, b, off, toRead)
            pos += toRead
            return toRead
        }
    }

    private fun encodeViaRealSender(pcm: ByteArray, codec: AudioCodec): ByteArray {
        val out = ByteArrayOutputStream()
        AudioStreamSender().sendLoop(
            source = ByteArrayFrameSource(pcm),
            outputStream = out,
            codec = codec
        )
        return out.toByteArray()
    }

    private fun generateContinuousStereoSine(frameCount: Int): ByteArray {
        val totalSamples = frameCount * AudioConfig.SAMPLES_PER_FRAME
        val pcm = ByteArray(totalSamples * 4)
        var off = 0
        for (i in 0 until totalSamples) {
            val t = i.toDouble() / AudioConfig.SAMPLE_RATE
            val l = (sin(2.0 * PI * 440.0 * t) * 18000.0).toInt().toShort()
            val r = (sin(2.0 * PI * 660.0 * t) * 18000.0).toInt().toShort()
            pcm[off++] = (l.toInt() and 0xFF).toByte()
            pcm[off++] = ((l.toInt() shr 8) and 0xFF).toByte()
            pcm[off++] = (r.toInt() and 0xFF).toByte()
            pcm[off++] = ((r.toInt() shr 8) and 0xFF).toByte()
        }
        return pcm
    }

    private fun countPhaseClicks(pcm: ByteArray, threshold: Int = 5000): Int {
        var clicks = 0
        var prevL = readShortLe(pcm, 0)
        var prevR = readShortLe(pcm, 2)
        var off = 4
        while (off + 3 < pcm.size) {
            val curL = readShortLe(pcm, off)
            val curR = readShortLe(pcm, off + 2)
            if (abs(curL - prevL) > threshold || abs(curR - prevR) > threshold) {
                clicks++
            }
            prevL = curL
            prevR = curR
            off += 4
        }
        return clicks
    }

    private fun computeSnrDb(expected: ByteArray, actual: ByteArray): Double {
        val len = minOf(expected.size, actual.size)
        var signalPower = 0.0
        var noisePower = 0.0
        var off = 0
        while (off + 1 < len) {
            val s = readShortLe(expected, off).toDouble()
            val a = readShortLe(actual, off).toDouble()
            signalPower += s * s
            val err = s - a
            noisePower += err * err
            off += 2
        }
        if (noisePower == 0.0) return 120.0
        return 10.0 * log10(signalPower / noisePower)
    }

    private fun readShortLe(buf: ByteArray, offset: Int): Int {
        return (buf[offset].toInt() and 0xFF) or (buf[offset + 1].toInt() shl 8)
    }

    private class ByteArrayFrameSource(private val pcm: ByteArray) : PcmFrameSource {
        private var offset = 0
        override fun readFrame(dest: ByteArray, isRunning: () -> Boolean): Boolean {
            if (!isRunning() || offset + dest.size > pcm.size) return false
            System.arraycopy(pcm, offset, dest, 0, dest.size)
            offset += dest.size
            return true
        }
    }

    private open class RecordingAudioSink : AudioSink {
        val frames = mutableListOf<ByteArray>()
        var playCalls = 0
        var framesWrittenAtFirstPlay = -1
        var pauseAndFlushCalls = 0
        var lastVolume = 1f
        var closed = false

        override fun write(pcm: ByteArray, offset: Int, length: Int) {
            frames.add(pcm.copyOfRange(offset, offset + length))
        }

        override fun play() {
            if (playCalls == 0) {
                framesWrittenAtFirstPlay = frames.size
            }
            playCalls++
        }

        override fun pauseAndFlush() {
            pauseAndFlushCalls++
        }

        override fun setVolume(volume: Float) {
            lastVolume = volume
        }

        override fun close() {
            closed = true
        }

        fun allBytes(): ByteArray {
            val out = ByteArrayOutputStream()
            frames.forEach { out.write(it) }
            return out.toByteArray()
        }
    }

    private open class NoOpListener : TransportListener {
        override fun onPeerFound(peer: DiscoveredPeer) = Unit
        override fun onPeerLost(peerId: String) = Unit
        override fun onConnectionInitiated(pending: PendingConnection) = Unit
        override fun onConnected(peerId: String, peerName: String, mode: TransportMode) = Unit
        override fun onDisconnected(reason: String?) = Unit
        override fun onControlReceived(json: String) = Unit
        override fun onAudioStreamReceived(inputStream: InputStream) = Unit
        override fun onError(message: String) = Unit
    }
}
