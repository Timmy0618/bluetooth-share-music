package com.soundlink.app.transport

import com.soundlink.app.model.DiscoveredPeer
import com.soundlink.app.model.PendingConnection
import com.soundlink.app.model.QrConnectionPayload
import com.soundlink.app.model.TransportMode
import com.soundlink.app.video.VideoWireCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory

class LanConnectivityTransportTest {

    @Test
    fun nsdStartsOnDiscoveryAndStopsAutomaticallyOnConnect() {
        val port = ServerSocket(0).use { it.localPort }
        val connectedLatch = CountDownLatch(2)
        val serverNsd = FakeNsdPort()
        val clientNsd = FakeNsdPort()

        val server = LanConnectivityTransport(
            listenPort = port,
            listener = object : NoOpListener() {
                override fun onConnected(peerId: String, peerName: String, mode: TransportMode) {
                    connectedLatch.countDown()
                }
            },
            nsdPort = serverNsd,
            hotspotPort = FakeHotspotPort(),
            localIpProvider = { "127.0.0.1" }
        )
        val client = LanConnectivityTransport(
            listenPort = port + 1,
            listener = object : NoOpListener() {
                override fun onConnected(peerId: String, peerName: String, mode: TransportMode) {
                    connectedLatch.countDown()
                }
            },
            nsdPort = clientNsd,
            hotspotPort = FakeHotspotPort(),
            localIpProvider = { "127.0.0.1" }
        )

        try {
            server.startDiscoveryAndAdvertising("HostPhone")
            assertTrue("NSD should start during discovery", serverNsd.running.get())

            Thread.sleep(150)
            client.connectToPeer("127.0.0.1:$port", "GuestPhone")
            assertTrue("Failed to connect over loopback", connectedLatch.await(5, TimeUnit.SECONDS))

            assertFalse("Server NSD must stop on connect to save battery", serverNsd.running.get())
            assertTrue("NSD stop must have been invoked", serverNsd.stopCalls.get() >= 1)
        } finally {
            client.disconnect()
            server.disconnect()
        }
    }

    @Test
    fun qrSmartConnectFallsBackToHotspotWhenLanIsUnreachable() {
        val hostPort = ServerSocket(0).use { it.localPort }
        val unreachablePort = ServerSocket(0).use { it.localPort } // closed immediately -> fast ECONNREFUSED
        val connectedLatch = CountDownLatch(2)
        val hotspotJoined = AtomicBoolean(false)

        val host = LanConnectivityTransport(
            listenPort = hostPort,
            listener = object : NoOpListener() {
                override fun onConnected(peerId: String, peerName: String, mode: TransportMode) {
                    connectedLatch.countDown()
                }
            },
            nsdPort = FakeNsdPort(),
            hotspotPort = FakeHotspotPort(),
            localIpProvider = { "127.0.0.1" }
        )
        val fakeHotspot = FakeHotspotPort(onJoin = { _, _, onConnected, _ ->
            hotspotJoined.set(true)
            onConnected(SocketFactory.getDefault())
        })
        val guest = LanConnectivityTransport(
            listenPort = hostPort + 1,
            listener = object : NoOpListener() {
                override fun onConnected(peerId: String, peerName: String, mode: TransportMode) {
                    connectedLatch.countDown()
                }
            },
            nsdPort = FakeNsdPort(),
            hotspotPort = fakeHotspot,
            localIpProvider = { "127.0.0.1" },
            lanFallbackTimeoutMs = 500
        )

        try {
            host.startDiscoveryAndAdvertising("HostPhone")
            Thread.sleep(150)

            // Point lanIp at a closed port? Since QrConnectionPayload uses one port,
            // give an unreachable loopback host/port by using 127.0.0.1 on hostPort after testing
            // unreachable IP, or better: point lanIp to closed host "127.0.0.254" on Windows/mac?
            // On macOS, 127.0.0.2 refuses immediately or times out; let's bind lanIp to "192.0.2.1" (TEST-NET-1) with 250ms timeout!
            val qrPayload = QrConnectionPayload(
                name = "HostPhone",
                lanIp = "192.0.2.1",
                port = hostPort,
                hotspotSsid = "SoundLink_TestAP",
                hotspotPass = "12345678",
                hotspotIp = "127.0.0.1"
            )
            val statuses = mutableListOf<String>()
            guest.connectViaQrCode(qrPayload, "GuestPhone") { statuses.add(it) }

            assertTrue("QR hotspot fallback failed to connect", connectedLatch.await(5, TimeUnit.SECONDS))
            assertTrue("Hotspot fallback should have been invoked", hotspotJoined.get())
            assertTrue("Should report LAN attempt then hotspot switch", statuses.size >= 2)
        } finally {
            guest.disconnect()
            host.disconnect()
        }
    }

    @Test
    fun prepareQrHostWithHotspotEmitsHybridQrPayload() {
        val fakeHotspot = FakeHotspotPort(onStart = { onStarted, _ ->
            onStarted("SoundLink_AP", "pass1234")
        })
        val transport = LanConnectivityTransport(
            listenPort = ServerSocket(0).use { it.localPort },
            listener = NoOpListener(),
            nsdPort = FakeNsdPort(),
            hotspotPort = fakeHotspot,
            localIpProvider = { "192.168.1.50" }
        )

        val updates = mutableListOf<QrHostInfo>()
        try {
            transport.prepareQrHost("PixelHost", withLocalHotspot = true) { info, _ ->
                updates.add(info)
            }
            assertEquals(2, updates.size)
            assertFalse(updates[0].isLocalHotspotActive)
            assertTrue(updates[1].isLocalHotspotActive)
            assertEquals("SoundLink_AP", updates[1].hotspotSsid)
            assertEquals("pass1234", updates[1].hotspotPassphrase)
            val parsed = QrConnectionPayload.parse(updates[1].qrPayloadString)
            assertEquals("192.168.1.50", parsed?.lanIp)
            assertEquals("SoundLink_AP", parsed?.hotspotSsid)
        } finally {
            transport.disconnect()
        }
    }

    @Test
    fun secondConsecutiveConnectionExchangesControlFramesCleanly() {
        val port = ServerSocket(0).use { it.localPort }

        repeat(2) { round ->
            val connectedLatch = CountDownLatch(2)
            val pongLatch = CountDownLatch(1)

            lateinit var server: LanTcpTransport
            server = LanTcpTransport(port, object : NoOpListener() {
                override fun onConnected(peerId: String, peerName: String, mode: TransportMode) {
                    connectedLatch.countDown()
                }

                override fun onControlReceived(json: String) {
                    if (json.contains("PING")) {
                        server.sendControl("""{"cmd":"PONG","t":42}""")
                    }
                }
            })

            val client = LanTcpTransport(port + 1, object : NoOpListener() {
                override fun onConnected(peerId: String, peerName: String, mode: TransportMode) {
                    connectedLatch.countDown()
                }

                override fun onControlReceived(json: String) {
                    if (json.contains("PONG")) {
                        pongLatch.countDown()
                    }
                }
            })

            try {
                server.startDiscoveryAndAdvertising("HostPhone")
                Thread.sleep(150)
                client.connectToPeer("127.0.0.1:$port", "GuestPhone")
                assertTrue("Round ${round + 1}: failed to connect", connectedLatch.await(5, TimeUnit.SECONDS))

                client.sendControl("""{"cmd":"PING","t":42}""")
                assertTrue("Round ${round + 1}: Ping/Pong did not arrive", pongLatch.await(5, TimeUnit.SECONDS))
            } finally {
                client.disconnect()
                server.disconnect()
                Thread.sleep(100)
            }
        }
    }

    @Test
    fun lanTcpDeliversVideoFramesAndStopSignalOverLoopback() {
        val port = ServerSocket(0).use { it.localPort }
        val connectedLatch = CountDownLatch(2)
        val frameLatch = CountDownLatch(1)
        val stopLatch = CountDownLatch(1)
        var receivedPacket: ByteArray? = null

        val server = LanTcpTransport(port, object : NoOpListener() {
            override fun onConnected(peerId: String, peerName: String, mode: TransportMode) {
                connectedLatch.countDown()
            }

            override fun onVideoFrameReceived(packet: ByteArray) {
                receivedPacket = packet
                frameLatch.countDown()
            }

            override fun onVideoStopped() {
                stopLatch.countDown()
            }
        })
        val client = LanTcpTransport(port + 1, object : NoOpListener() {
            override fun onConnected(peerId: String, peerName: String, mode: TransportMode) {
                connectedLatch.countDown()
            }
        })

        try {
            server.startDiscoveryAndAdvertising("Host")
            Thread.sleep(150)
            client.connectToPeer("127.0.0.1:$port", "Guest")
            assertTrue(connectedLatch.await(5, TimeUnit.SECONDS))

            val sent = VideoWireCodec.encode(
                flags = VideoWireCodec.FLAG_KEY_FRAME,
                width = 1280,
                height = 720,
                ptsUs = 42_000L,
                payload = byteArrayOf(0, 0, 0, 1, 0x65, 0x11, 0x22)
            )
            client.sendVideoFrame(sent)
            assertTrue("Video frame did not arrive", frameLatch.await(5, TimeUnit.SECONDS))
            assertArrayEquals(sent, receivedPacket)

            client.sendVideoStop()
            assertTrue("Video stop did not arrive", stopLatch.await(5, TimeUnit.SECONDS))
        } finally {
            client.disconnect()
            server.disconnect()
        }
    }

    @Test
    fun videoBurstDoesNotStallControlPingOverLoopback() {
        val port = ServerSocket(0).use { it.localPort }
        val connectedLatch = CountDownLatch(2)
        val pongLatch = CountDownLatch(1)

        lateinit var server: LanTcpTransport
        server = LanTcpTransport(port, object : NoOpListener() {
            override fun onConnected(peerId: String, peerName: String, mode: TransportMode) {
                connectedLatch.countDown()
            }

            override fun onControlReceived(json: String) {
                if (json.contains("PING")) {
                    server.sendControl("""{"cmd":"PONG","t":99}""")
                }
            }
        })
        val client = LanTcpTransport(port + 1, object : NoOpListener() {
            override fun onConnected(peerId: String, peerName: String, mode: TransportMode) {
                connectedLatch.countDown()
            }

            override fun onControlReceived(json: String) {
                if (json.contains("PONG")) {
                    pongLatch.countDown()
                }
            }
        })

        try {
            server.startDiscoveryAndAdvertising("Host")
            Thread.sleep(150)
            client.connectToPeer("127.0.0.1:$port", "Guest")
            assertTrue(connectedLatch.await(5, TimeUnit.SECONDS))

            // Burst 40 large video frames (64KB each) and immediately send a Ping
            val bigFrame = VideoWireCodec.encode(0, 1920, 1080, 1000L, ByteArray(64 * 1024))
            val burstStartMs = System.currentTimeMillis()
            repeat(40) { client.sendVideoFrame(bigFrame) }
            val sendElapsedMs = System.currentTimeMillis() - burstStartMs
            assertTrue("Bounded video send queue must not block caller (took ${sendElapsedMs}ms)", sendElapsedMs < 100L)

            val pingStartMs = System.currentTimeMillis()
            client.sendControl("""{"cmd":"PING","t":99}""")
            assertTrue("Ping/Pong stalled behind video burst", pongLatch.await(2, TimeUnit.SECONDS))
            val rttMs = System.currentTimeMillis() - pingStartMs
            assertTrue("Ping RTT during video burst should stay low (was ${rttMs}ms)", rttMs < 500L)
        } finally {
            client.disconnect()
            server.disconnect()
        }
    }

    @Test
    fun audioBacklogNeverStallsVideoOnTheSharedSocket() {
        val port = ServerSocket(0).use { it.localPort }
        val audioOpened = CountDownLatch(1)
        val videoArrived = CountDownLatch(1)
        val connected = CountDownLatch(1)
        val server = LanTcpTransport(port, object : NoOpListener() {
            // Nobody reads the pipe: stands in for playback that is behind after a Wi-Fi stall
            override fun onAudioStreamReceived(inputStream: InputStream) = audioOpened.countDown()
            override fun onVideoFrameReceived(packet: ByteArray) = videoArrived.countDown()
        })
        val client = LanTcpTransport(port, object : NoOpListener() {
            override fun onConnected(peerId: String, peerName: String, mode: TransportMode) = connected.countDown()
        })
        try {
            server.startDiscoveryAndAdvertising("S")
            Thread.sleep(200)
            client.connectToPeer("127.0.0.1:$port", "C")
            assertTrue(connected.await(5, TimeUnit.SECONDS))
            val audio = client.openAudioSendStream()!!
            repeat(200) { audio.write(ByteArray(1920)) } // 2s of PCM
            assertTrue(audioOpened.await(2, TimeUnit.SECONDS))
            client.sendVideoFrame(VideoWireCodec.encode(VideoWireCodec.FLAG_KEY_FRAME, 1280, 720, 1L, ByteArray(64)))
            assertTrue("Video stuck behind audio backlog", videoArrived.await(2, TimeUnit.SECONDS))
        } finally {
            client.disconnect()
            server.disconnect()
        }
    }

    @Test
    fun congestedSenderNeverSendsFramesWhoseReferenceWasDropped() {
        ServerSocket(0).use { raw ->
            val connected = CountDownLatch(1)
            val client = LanTcpTransport(raw.localPort, object : NoOpListener() {
                override fun onConnected(peerId: String, peerName: String, mode: TransportMode) = connected.countDown()
            })
            try {
                client.connectToPeer("127.0.0.1:${raw.localPort}", "C")
                val socket = raw.accept().apply { soTimeout = 1000 }
                java.io.DataOutputStream(socket.getOutputStream()).apply { writeByte(1); writeInt(1); writeByte(65); flush() }
                assertTrue(connected.await(5, TimeUnit.SECONDS))

                fun send(range: IntRange, size: Int) = range.forEach {
                    val flags = if (it == 0 || it == 80) VideoWireCodec.FLAG_KEY_FRAME else 0
                    client.sendVideoFrame(VideoWireCodec.encode(flags, 1280, 720, it.toLong(), ByteArray(size)))
                    Thread.sleep(2)
                }
                send(0..59, 256 * 1024) // peer is not reading -> congestion

                val received = java.util.Collections.synchronizedList(mutableListOf<Long>())
                val reader = Thread {
                    val input = java.io.DataInputStream(socket.getInputStream().buffered())
                    try {
                        while (true) {
                            val type = input.readByte()
                            val body = ByteArray(input.readInt()).also(input::readFully)
                            if (type.toInt() == 6) received.add(VideoWireCodec.decode(body)!!.ptsUs)
                        }
                    } catch (_: java.io.IOException) {
                    }
                }.apply { start() }
                Thread.sleep(300) // congestion clears
                send(60..89, 1024)
                reader.join(5000)

                assertTrue("Test never caused congestion", received.size < 90)
                assertTrue("Keyframe must get through", received.contains(80L))
                val broken = received.zipWithNext().filter { (a, b) -> b != a + 1 && b != 80L }
                assertTrue("Undecodable frames sent after gaps $broken", broken.isEmpty())
            } finally {
                client.disconnect()
            }
        }
    }

    @Test
    fun audioChunkWakesBlockedReaderPromptly() {
        val port = ServerSocket(0).use { it.localPort }
        val connectedLatch = CountDownLatch(2)
        val firstChunk = CountDownLatch(1)
        val secondChunk = CountDownLatch(1)

        val server = LanTcpTransport(port, object : NoOpListener() {
            override fun onConnected(peerId: String, peerName: String, mode: TransportMode) {
                connectedLatch.countDown()
            }

            override fun onAudioStreamReceived(inputStream: InputStream) {
                Thread {
                    try {
                        val buf = ByteArray(972)
                        if (inputStream.read(buf) > 0) firstChunk.countDown()
                        if (inputStream.read(buf) > 0) secondChunk.countDown()
                    } catch (_: java.io.IOException) {
                    }
                }.apply { isDaemon = true }.start()
            }
        })
        val client = LanTcpTransport(port + 1, object : NoOpListener() {
            override fun onConnected(peerId: String, peerName: String, mode: TransportMode) {
                connectedLatch.countDown()
            }
        })

        try {
            server.startDiscoveryAndAdvertising("Host")
            Thread.sleep(150)
            client.connectToPeer("127.0.0.1:$port", "Guest")
            assertTrue(connectedLatch.await(5, TimeUnit.SECONDS))

            val out = client.openAudioSendStream()!!
            out.write(ByteArray(972))
            assertTrue(firstChunk.await(5, TimeUnit.SECONDS))
            Thread.sleep(50) // let the reader block on the now-empty pipe

            // Without flush() the reader only notices on PipedInputStream's 1s poll
            out.write(ByteArray(972))
            assertTrue("Audio chunk sat in the pipe", secondChunk.await(500, TimeUnit.MILLISECONDS))
        } finally {
            client.disconnect()
            server.disconnect()
        }
    }

    private class FakeNsdPort : NsdPort {
        val running = AtomicBoolean(false)
        val stopCalls = AtomicInteger(0)

        override fun start(
            deviceName: String,
            port: Int,
            onPeerFound: (DiscoveredPeer) -> Unit,
            onPeerLost: (String) -> Unit
        ) {
            running.set(true)
        }

        override fun stop() {
            running.set(false)
            stopCalls.incrementAndGet()
        }
    }

    private class FakeHotspotPort(
        private val onStart: ((String, String) -> Unit, (String) -> Unit) -> Unit = { _, _ -> },
        private val onJoin: (String, String, (SocketFactory) -> Unit, (String) -> Unit) -> Unit = { _, _, _, _ -> }
    ) : HotspotPort {
        override fun startLocalHotspot(onStarted: (String, String) -> Unit, onError: (String) -> Unit) {
            onStart(onStarted, onError)
        }

        override fun stopLocalHotspot() = Unit

        override fun joinHotspotWifi(
            ssid: String,
            passphrase: String,
            onConnected: (SocketFactory) -> Unit,
            onFailed: (String) -> Unit
        ) {
            onJoin(ssid, passphrase, onConnected, onFailed)
        }

        override fun releaseAll() = Unit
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
