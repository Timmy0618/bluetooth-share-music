package com.soundlink.app.transport

import android.util.Log
import com.soundlink.app.model.TransportMode
import com.soundlink.app.video.VideoWireCodec
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.SocketFactory

/**
 * Framed TCP transport for same Wi-Fi LAN and local dual-emulator testing (via adb forward + 10.0.2.2).
 * Wire format: [1 byte type][4 bytes length][payload bytes]
 */
class LanTcpTransport(
    private val listenPort: Int = DEFAULT_PORT,
    private val listener: TransportListener
) : PeerTransport {

    companion object {
        private const val TAG = "LanTcpTransport"
        const val DEFAULT_PORT = 45678

        private const val FRAME_HELLO: Byte = 0x01
        private const val FRAME_CONTROL: Byte = 0x02
        private const val FRAME_AUDIO_START: Byte = 0x03
        private const val FRAME_AUDIO_CHUNK: Byte = 0x04
        private const val FRAME_AUDIO_STOP: Byte = 0x05
        private const val FRAME_VIDEO_FRAME: Byte = 0x06
        private const val FRAME_VIDEO_STOP: Byte = 0x07

        // Must exceed AudioPlaybackSession's 35-frame (67KB) catch-up threshold or catch-up never triggers
        private const val PIPE_BUFFER_SIZE = 128 * 1024
        // ~0.5s at 30fps: rides out Wi-Fi Direct stalls; P-frames are small so the backlog drains fast
        private const val MAX_QUEUED_VIDEO_FRAMES = 15
        // Keeps backlog in our droppable queue instead of seconds of it in the kernel
        private const val SEND_BUFFER_BYTES = 256 * 1024
    }

    override val mode: TransportMode = TransportMode.LAN
    override val supportsVideo: Boolean = true

    private val executorLock = Any()
    private var ioExecutor: ExecutorService? = null
    private val writeLock = Any()

    @Volatile
    private var activeSendStream: OutputStream? = null

    private fun executor(): ExecutorService = synchronized(executorLock) {
        val current = ioExecutor
        if (current == null || current.isShutdown) {
            Executors.newCachedThreadPool().also { ioExecutor = it }
        } else {
            current
        }
    }

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var activeSocket: Socket? = null

    @Volatile
    private var dataOut: DataOutputStream? = null

    @Volatile
    private var incomingAudioPipeOut: PipedOutputStream? = null

    @Volatile
    private var incomingAudioPipeIn: PipedInputStream? = null

    private val videoQueueLock = Any()
    private val videoSendQueue = LinkedBlockingQueue<ByteArray>()
    private val videoSenderRunning = AtomicBoolean(false)
    private var awaitingKeyFrame = false // guarded by videoQueueLock

    @Volatile
    private var videoSenderThread: Thread? = null

    private val isListeningServer = AtomicBoolean(false)
    private var localName: String = "Android"

    override fun startDiscoveryAndAdvertising(deviceName: String) {
        localName = deviceName
        if (!isListeningServer.compareAndSet(false, true)) return

        executor().execute {
            try {
                val server = ServerSocket()
                server.reuseAddress = true
                server.bind(InetSocketAddress(listenPort))
                serverSocket = server
                Log.i(TAG, "LAN server listening on port $listenPort")

                while (isListeningServer.get() && !server.isClosed) {
                    val client = server.accept()
                    if (activeSocket != null) {
                        client.close()
                        continue
                    }
                    attachSocket(client, localName)
                }
            } catch (e: IOException) {
                if (isListeningServer.get()) {
                    Log.e(TAG, "LAN server error", e)
                    listener.onError("無法開啟區域網監聽埠 $listenPort：${e.localizedMessage}")
                }
            } finally {
                isListeningServer.set(false)
            }
        }
    }

    override fun stopDiscoveryAndAdvertising() {
        isListeningServer.set(false)
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
    }

    override fun connectToPeer(peerId: String, localDeviceName: String) {
        val parts = peerId.trim().split(":")
        val host = parts[0]
        val port = parts.getOrNull(1)?.toIntOrNull() ?: listenPort
        connectToPeerOnNetwork(host, port, localDeviceName, socketFactory = null, timeoutMs = 4000)
    }

    fun connectToPeerOnNetwork(
        host: String,
        port: Int,
        localDeviceName: String,
        socketFactory: SocketFactory? = null,
        timeoutMs: Int = 4000,
        onFailure: ((Exception) -> Unit)? = null
    ) {
        localName = localDeviceName
        executor().execute {
            try {
                val socket = socketFactory?.createSocket() ?: Socket()
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                attachSocket(socket, localDeviceName)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to connect to $host:$port", e)
                if (onFailure != null) {
                    onFailure(e)
                } else {
                    listener.onError("連線至 $host:$port 失敗：${e.localizedMessage}")
                }
            }
        }
    }

    override fun acceptConnection(endpointId: String) {
        // LAN direct socket connects immediately upon handshake.
    }

    override fun rejectConnection(endpointId: String) {
        disconnect()
    }

    private fun attachSocket(socket: Socket, myName: String) {
        try {
            socket.tcpNoDelay = true
            socket.keepAlive = true
            socket.sendBufferSize = SEND_BUFFER_BYTES
            // Ping runs every 5s; if zero bytes arrive for 15s, break out of half-open zombie socket
            socket.soTimeout = 15_000
            activeSocket = socket
            val outStream = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), 8192))
            val inStream = DataInputStream(BufferedInputStream(socket.getInputStream(), 8192))
            dataOut = outStream

            // Send HELLO with our device name
            sendFrame(FRAME_HELLO, myName.toByteArray(Charsets.UTF_8))

            val remoteAddr = socket.inetAddress?.hostAddress ?: "LAN"
            var connectedNotified = false

            while (!socket.isClosed) {
                val frameType = inStream.readByte()
                val length = inStream.readInt()
                if (length < 0 || length > 2_000_000) {
                    throw IOException("Invalid frame length: $length")
                }
                val payload = ByteArray(length)
                if (length > 0) {
                    inStream.readFully(payload)
                }

                when (frameType) {
                    FRAME_HELLO -> {
                        val peerName = String(payload, Charsets.UTF_8).ifBlank { remoteAddr }
                        if (!connectedNotified) {
                            connectedNotified = true
                            listener.onConnected(remoteAddr, peerName, TransportMode.LAN)
                        }
                    }
                    FRAME_CONTROL -> {
                        listener.onControlReceived(String(payload, Charsets.UTF_8))
                    }
                    FRAME_AUDIO_START -> {
                        closeIncomingAudioPipe()
                        val pipeIn = PipedInputStream(PIPE_BUFFER_SIZE)
                        val pipeOut = PipedOutputStream(pipeIn)
                        incomingAudioPipeIn = pipeIn
                        incomingAudioPipeOut = pipeOut
                        listener.onAudioStreamReceived(pipeIn)
                    }
                    FRAME_AUDIO_CHUNK -> {
                        try {
                            // A full pipe would block this thread and freeze video behind audio playback, so
                            // drop the chunk instead (chunks are whole codec blocks: framing stays aligned)
                            val queued = incomingAudioPipeIn?.available() ?: 0
                            if (queued + length <= PIPE_BUFFER_SIZE) {
                                incomingAudioPipeOut?.let {
                                    it.write(payload)
                                    it.flush() // write() alone doesn't wake a blocked reader (1s poll)
                                }
                            }
                        } catch (_: IOException) {
                            closeIncomingAudioPipe()
                        }
                    }
                    FRAME_AUDIO_STOP -> {
                        closeIncomingAudioPipe()
                    }
                    FRAME_VIDEO_FRAME -> {
                        listener.onVideoFrameReceived(payload)
                    }
                    FRAME_VIDEO_STOP -> {
                        listener.onVideoStopped()
                    }
                }
            }
        } catch (e: Exception) {
            Log.i(TAG, "LAN socket closed: ${e.message}")
        } finally {
            closeIncomingAudioPipe()
            val wasConnected = activeSocket != null
            cleanupActiveSocket()
            if (wasConnected) {
                listener.onDisconnected("區域網連線已中斷")
            }
        }
    }

    private fun sendFrame(type: Byte, data: ByteArray, offset: Int = 0, length: Int = data.size) {
        synchronized(writeLock) {
            val out = dataOut ?: return
            try {
                out.writeByte(type.toInt())
                out.writeInt(length)
                if (length > 0) {
                    out.write(data, offset, length)
                }
                out.flush()
            } catch (e: IOException) {
                Log.w(TAG, "sendFrame failed, closing dead socket: ${e.message}")
                cleanupActiveSocket()
            }
        }
    }

    override fun sendControl(json: String) {
        executor().execute {
            sendFrame(FRAME_CONTROL, json.toByteArray(Charsets.UTF_8))
        }
    }

    override fun openAudioSendStream(): OutputStream? {
        if (activeSocket == null || dataOut == null) return null
        val stream = object : OutputStream() {
            private val started = AtomicBoolean(false)
            private val closed = AtomicBoolean(false)

            override fun write(b: Int) {
                write(byteArrayOf(b.toByte()), 0, 1)
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                if (closed.get() || len <= 0) return
                if (started.compareAndSet(false, true)) {
                    sendFrame(FRAME_AUDIO_START, ByteArray(0))
                }
                sendFrame(FRAME_AUDIO_CHUNK, b, off, len)
            }

            override fun close() {
                if (closed.compareAndSet(false, true)) {
                    if (activeSendStream === this) {
                        activeSendStream = null
                    }
                    if (started.get()) {
                        executor().execute {
                            sendFrame(FRAME_AUDIO_STOP, ByteArray(0))
                        }
                    }
                }
            }
        }
        activeSendStream = stream
        return stream
    }

    override fun closeAudioSendStream() {
        val stream = activeSendStream ?: return
        activeSendStream = null
        try {
            stream.close()
        } catch (_: Exception) {
        }
    }

    override fun sendVideoFrame(packet: ByteArray) {
        if (activeSocket == null || dataOut == null || packet.isEmpty()) return
        ensureVideoSenderStarted()
        val flags = packet[0].toInt() and 0xFF
        val isConfig = (flags and VideoWireCodec.FLAG_CONFIG) != 0
        val isKeyFrame = (flags and VideoWireCodec.FLAG_KEY_FRAME) != 0
        var congested = false
        synchronized(videoQueueLock) {
            val full = videoSendQueue.size >= MAX_QUEUED_VIDEO_FRAMES
            when {
                isConfig -> videoSendQueue.offer(packet)
                isKeyFrame -> {
                    // An IDR needs nothing before it, so stale queued frames only add latency
                    if (full) {
                        videoSendQueue.removeAll {
                            ((it[0].toInt() and 0xFF) and VideoWireCodec.FLAG_CONFIG) == 0
                        }
                    }
                    awaitingKeyFrame = false
                    videoSendQueue.offer(packet)
                }
                awaitingKeyFrame -> Unit // references a dropped frame: undecodable, don't waste airtime
                full -> {
                    awaitingKeyFrame = true
                    congested = true
                }
                else -> videoSendQueue.offer(packet)
            }
        }
        if (congested) {
            Log.w(TAG, "Video send queue full, dropping to next keyframe")
            listener.onVideoSendCongested()
        }
    }

    override fun sendVideoStop() {
        stopVideoSender()
        if (activeSocket == null || dataOut == null) return
        executor().execute {
            sendFrame(FRAME_VIDEO_STOP, ByteArray(0))
        }
    }

    private fun ensureVideoSenderStarted() {
        if (!videoSenderRunning.compareAndSet(false, true)) return
        val thread = Thread({
            while (videoSenderRunning.get() && activeSocket != null) {
                val packet = try {
                    videoSendQueue.poll(50, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    break
                } ?: continue
                if (activeSocket == null || dataOut == null) break
                sendFrame(FRAME_VIDEO_FRAME, packet)
            }
        }, "LanVideoSender").apply { isDaemon = true }
        videoSenderThread = thread
        thread.start()
    }

    private fun stopVideoSender() {
        videoSenderRunning.set(false)
        val t = videoSenderThread
        videoSenderThread = null
        t?.interrupt()
        synchronized(videoQueueLock) {
            videoSendQueue.clear()
            awaitingKeyFrame = false
        }
    }

    private fun closeIncomingAudioPipe() {
        try {
            incomingAudioPipeOut?.close()
        } catch (_: Exception) {
        }
        incomingAudioPipeOut = null
        incomingAudioPipeIn = null
    }

    private fun cleanupActiveSocket() {
        stopVideoSender()
        try {
            activeSocket?.close()
        } catch (_: Exception) {
        }
        activeSocket = null
        dataOut = null
    }

    override fun disconnect() {
        activeSendStream = null
        closeIncomingAudioPipe()
        cleanupActiveSocket()
        stopDiscoveryAndAdvertising()
        synchronized(executorLock) {
            ioExecutor?.shutdownNow()
            ioExecutor = null
        }
    }
}
