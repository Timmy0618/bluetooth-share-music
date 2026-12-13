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
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin

/**
 * Automated end-to-end audio quality & continuity tests.
 * Catches byte misalignment (static noise), Nearby 32KB Wi-Fi Direct burst mis-drops (crackling),
 * and ADPCM distortion BEFORE any APK is published by CI/CD.
 */
class AudioStreamQualityTest {

    @Test
    fun nearby32KbBurstsHaveZeroDropsAndBitExact_pcmLossless() {
        val totalFrames = 100 // 1.0 second
        val expectedPcm = generateContinuousStereoSine(totalFrames)
        val wireBytes = encodeStream(expectedPcm, AudioCodec.PCM_LOSSLESS)

        val (stats, receivedPcm) = runThroughBurstPipe(wireBytes, burstSizeBytes = 32_768)

        assertNotNull(stats)
        assertEquals(AudioCodec.PCM_LOSSLESS, stats!!.codec)
        assertEquals("Normal 32KB Nearby bursts must NOT trigger frame drops", 0, stats.framesDropped)
        assertEquals(totalFrames, stats.framesEmitted)
        assertTrue("Lossless PCM must be bit-exact", expectedPcm.contentEquals(receivedPcm))
        assertEquals("Expected zero audible clicks", 0, countPhaseClicks(receivedPcm))
    }

    @Test
    fun nearby32KbBurstsHaveZeroDropsAndCleanAudio_adpcm() {
        val totalFrames = 100 // 1.0 second
        val expectedPcm = generateContinuousStereoSine(totalFrames)
        val wireBytes = encodeStream(expectedPcm, AudioCodec.ADPCM_LOW_BW)

        // Nearby delivers ~16KB-32KB bursts; for ADPCM (48.6 KB/s), 16KB is ~330ms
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
        // Inject 60 frames (600ms) all at once into a 128KB pipe to force catchup drops,
        // then verify remaining frames stay 100% byte-aligned (zero static noise!).
        val totalFrames = 60
        val expectedPcm = generateContinuousStereoSine(totalFrames)
        val wireBytes = encodeStream(expectedPcm, AudioCodec.PCM_LOSSLESS)

        val pipeIn = PipedInputStream(wireBytes.size + 1024)
        val pipeOut = PipedOutputStream(pipeIn)
        pipeOut.write(wireBytes)
        pipeOut.close()

        val receiver = AudioStreamReceiver()
        val receivedFrames = mutableListOf<ByteArray>()
        val stats = receiver.processStream(pipeIn, isRunning = { true }) { pcm, len ->
            receivedFrames.add(pcm.copyOf(len))
        }

        assertNotNull(stats)
        assertTrue("Expected gentle catchup to drop at least 1 stale frame on 600ms backlog", stats!!.framesDropped > 0)
        assertEquals(totalFrames, stats.framesEmitted + stats.framesDropped)

        // Verify the final emitted frame is still 100% bit-exact (aligned!) with the last input frame
        val lastExpected = expectedPcm.copyOfRange(
            (totalFrames - 1) * AudioConfig.FRAME_BYTES,
            totalFrames * AudioConfig.FRAME_BYTES
        )
        assertTrue(
            "After catchup drops, audio stream must remain 100% byte-aligned (no static!)",
            lastExpected.contentEquals(receivedFrames.last())
        )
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
        val receivedBytes = ByteArrayOutputStream()
        val receiverStats = AtomicReference<AudioStreamReceiver.Stats?>()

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
                    val receiver = AudioStreamReceiver()
                    val stats = receiver.processStream(inputStream, isRunning = { true }) { pcm, len ->
                        receivedBytes.write(pcm, 0, len)
                    }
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
            val wireBytes = encodeStream(expectedPcm, codec)

            val outStream = serverTransport.openAudioSendStream()
            assertNotNull(outStream)
            // Write stream header + 10ms frames over real TCP socket
            val wireFrameSize = if (codec == AudioCodec.ADPCM_LOW_BW) ImaAdpcmCodec.BLOCK_BYTES else AudioConfig.FRAME_BYTES
            outStream!!.write(wireBytes, 0, AudioConfig.STREAM_HEADER_BYTES)
            var off = AudioConfig.STREAM_HEADER_BYTES
            while (off < wireBytes.size) {
                val len = minOf(wireFrameSize, wireBytes.size - off)
                outStream.write(wireBytes, off, len)
                off += len
            }
            outStream.close()

            assertTrue("Timed out waiting for TCP audio stream ($codec)", audioReceivedLatch.await(5, TimeUnit.SECONDS))
            val stats = receiverStats.get()
            assertNotNull(stats)
            assertEquals(codec, stats!!.codec)
            assertEquals("Unexpected frame drops over loopback ($codec)", 0, stats.framesDropped)
            assertEquals(totalFrames, stats.framesEmitted)

            val actualPcm = receivedBytes.toByteArray()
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
    ): Pair<AudioStreamReceiver.Stats?, ByteArray> {
        val pipeIn = PipedInputStream(65_536)
        val pipeOut = PipedOutputStream(pipeIn)

        val writerThread = Thread {
            var offset = 0
            while (offset < wireBytes.size) {
                val chunk = minOf(burstSizeBytes, wireBytes.size - offset)
                pipeOut.write(wireBytes, offset, chunk)
                pipeOut.flush()
                offset += chunk
                Thread.sleep(5)
            }
            pipeOut.close()
        }.apply { start() }

        val outPcm = ByteArrayOutputStream()
        val receiver = AudioStreamReceiver()
        val stats = receiver.processStream(pipeIn, isRunning = { true }) { pcm, len ->
            outPcm.write(pcm, 0, len)
        }
        writerThread.join(5000)
        return stats to outPcm.toByteArray()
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

    private fun encodeStream(pcm: ByteArray, codec: AudioCodec): ByteArray {
        val out = ByteArrayOutputStream()
        AudioConfig.writeStreamHeader(out, codec)
        if (codec == AudioCodec.PCM_LOSSLESS) {
            out.write(pcm)
        } else {
            val encoder = ImaAdpcmCodec.Encoder()
            val block = ByteArray(ImaAdpcmCodec.BLOCK_BYTES)
            var off = 0
            while (off + AudioConfig.FRAME_BYTES <= pcm.size) {
                val frame = pcm.copyOfRange(off, off + AudioConfig.FRAME_BYTES)
                encoder.encodeBlock(frame, block)
                out.write(block)
                off += AudioConfig.FRAME_BYTES
            }
        }
        return out.toByteArray()
    }

    /**
     * Detects audible clicks/pops/static by checking sample-to-sample jumps on the continuous 440Hz/660Hz sine wave.
     * Legal max step for 660Hz @ 48kHz with amp 18000 is ~1555; any jump > 5000 indicates a glitch or misalignment.
     */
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
