package org.oncraft.net.mode

import org.oncraft.core.errors.Result
import org.oncraft.net.NetEnvelope
import org.oncraft.net.NetErrorCode
import org.oncraft.net.NetProtocolException
import org.oncraft.net.NetTransport
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Framed TCP server socket.
 *
 * [bind] defaults to `127.0.0.1` and accepts `port = 0` (OS-assigned ephemeral port); pass an
 * explicit address for a LAN listener. The actual port is exposed by [port] after binding.
 * Accepting itself is blocking; callers that need a non-blocking host run it on a daemon thread,
 * as [NetworkHost] does.
 */
class TcpServer private constructor(
    private val serverSocket: ServerSocket,
    private val maxFrameBytes: Int,
) : FramedServer {
    /** Actual bound port. Never `0` once [TcpServer.bind] returned. */
    override val port: Int get() = serverSocket.localPort

    val host: String get() = serverSocket.inetAddress.hostAddress

    /** Blocks until a client connects or the listener is closed. */
    override fun accept(): Result<TcpNetTransport> = try {
        val socket = serverSocket.accept()
        socket.tcpNoDelay = true
        socket.keepAlive = true
        Result.Success(TcpNetTransport(socket, maxFrameBytes))
    } catch (error: SocketException) {
        if (serverSocket.isClosed) {
            Result.Failure(
                NetProtocolException(NetErrorCode.TRANSPORT_CLOSED, "TCP listener is closed"),
            )
        } else {
            Result.Failure(
                NetProtocolException(
                    NetErrorCode.TRANSPORT_IO,
                    "TCP accept failed: ${error.message}",
                    error,
                ),
            )
        }
    } catch (error: IOException) {
        Result.Failure(
            NetProtocolException(
                NetErrorCode.TRANSPORT_IO,
                "TCP accept failed: ${error.message}",
                error,
            ),
        )
    }

    override fun close() {
        runCatching { serverSocket.close() }
    }

    companion object {
        const val LOOPBACK: String = "127.0.0.1"

        private val LOOPBACK_ADDRESS: InetAddress =
            InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

        /** Binds the IPv4 loopback listener. [port] `0` asks the OS for an ephemeral port. */
        fun bind(
            port: Int = 0,
            maxFrameBytes: Int = NetFrames.MAX_FRAME_BYTES,
        ): Result<TcpServer> = bind(LOOPBACK_ADDRESS, port, maxFrameBytes)

        /**
         * Binds [address]:[port]. [port] `0` asks the OS for an ephemeral port.
         *
         * Pass a LAN address (or `0.0.0.0`) for a LAN session; the default stays loopback.
         */
        fun bind(
            address: InetAddress,
            port: Int = 0,
            maxFrameBytes: Int = NetFrames.MAX_FRAME_BYTES,
        ): Result<TcpServer> {
            if (port !in 0..65_535) {
                return Result.Failure(
                    NetProtocolException(
                        NetErrorCode.INVALID_FIELD,
                        "TCP port must be in 0..65535, got $port",
                    ),
                )
            }
            if (maxFrameBytes <= 0) {
                return Result.Failure(
                    NetProtocolException(
                        NetErrorCode.INVALID_FIELD,
                        "maxFrameBytes must be > 0, got $maxFrameBytes",
                    ),
                )
            }
            return try {
                val socket = ServerSocket()
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(address, port), 16)
                Result.Success(TcpServer(socket, maxFrameBytes))
            } catch (error: IOException) {
                Result.Failure(
                    NetProtocolException(
                        NetErrorCode.TRANSPORT_IO,
                        "Failed to bind TCP listener on ${address.hostAddress}:$port: " +
                            error.message,
                        error,
                    ),
                )
            }
        }
    }
}

/**
 * TCP implementation of the existing [NetTransport] contract.
 *
 * Threading:
 * * one daemon reader thread performs blocking frame reads and appends decoded envelopes to a
 *   thread-safe FIFO;
 * * one daemon writer thread drains an outbound FIFO and writes frames in call order.
 *
 * [send] and [receive] only touch the queues, so the simulation thread is never blocked by a
 * socket. Ordering is FIFO per connection in both directions. [close] is idempotent.
 */
class TcpNetTransport(
    private val socket: Socket,
    private val maxFrameBytes: Int = NetFrames.MAX_FRAME_BYTES,
) : FramedNetTransport, AutoCloseable {
    private val inbound = ConcurrentLinkedQueue<NetEnvelope>()
    private val outbound = LinkedBlockingQueue<ByteArray>(OUTBOUND_CAPACITY)
    private val running = AtomicBoolean(true)
    private val closeError = AtomicReference<NetProtocolException?>(null)
    private val pendingWrites = AtomicInteger(0)
    private val reader = Thread(::readLoop, "oncraft-net-reader-${THREAD_COUNTER.incrementAndGet()}")
        .apply { isDaemon = true }
    private val writer = Thread(::writeLoop, "oncraft-net-writer-${THREAD_COUNTER.incrementAndGet()}")
        .apply { isDaemon = true }

    init {
        reader.start()
        writer.start()
    }

    override val isClosed: Boolean get() = !running.get()

    override fun send(envelope: NetEnvelope): Result<Unit> {
        if (!running.get()) {
            return Result.Failure(
                closeError.get()
                    ?: NetProtocolException(NetErrorCode.TRANSPORT_CLOSED, "TCP transport is closed"),
            )
        }
        val frame = when (val encoded = NetFrames.encode(envelope, maxFrameBytes)) {
            is Result.Failure -> return encoded
            is Result.Success -> encoded.value
        }
        pendingWrites.incrementAndGet()
        if (!outbound.offer(frame)) {
            pendingWrites.decrementAndGet()
            return Result.Failure(
                NetProtocolException(
                    NetErrorCode.TRANSPORT_IO,
                    "TCP outbound queue is full ($OUTBOUND_CAPACITY frames)",
                ),
            )
        }
        return Result.Success(Unit)
    }

    override fun receive(): Result<NetEnvelope?> {
        val next = inbound.poll()
        if (next != null) return Result.Success(next)
        if (!running.get()) {
            return Result.Failure(
                closeError.get()
                    ?: NetProtocolException(NetErrorCode.TRANSPORT_CLOSED, "TCP transport is closed"),
            )
        }
        return Result.Success(null)
    }

    /**
     * Waits until every frame accepted by [send] has been written and flushed.
     * Used for graceful disconnects and tests; returns `false` on timeout.
     */
    override fun awaitFlushed(timeoutMillis: Long): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (System.nanoTime() < deadline) {
            if (pendingWrites.get() == 0 && outbound.isEmpty()) return true
            Thread.sleep(1)
        }
        return pendingWrites.get() == 0 && outbound.isEmpty()
    }

    override fun close() {
        finish(
            NetProtocolException(NetErrorCode.TRANSPORT_CLOSED, "TCP transport closed by caller"),
        )
        if (Thread.currentThread() !== reader) reader.join(CLOSE_JOIN_MILLIS)
        if (Thread.currentThread() !== writer) writer.join(CLOSE_JOIN_MILLIS)
    }

    private fun readLoop() {
        try {
            val input = BufferedInputStream(socket.getInputStream())
            while (running.get()) {
                when (val read = NetFrames.read(input, maxFrameBytes)) {
                    is Result.Failure -> {
                        finish(errorOf(read))
                        return
                    }
                    is Result.Success -> {
                        val envelope = read.value ?: break
                        inbound.add(envelope)
                    }
                }
            }
            finish(
                NetProtocolException(
                    NetErrorCode.TRANSPORT_CLOSED,
                    "TCP peer closed the connection",
                ),
            )
        } catch (error: IOException) {
            finish(
                NetProtocolException(
                    NetErrorCode.TRANSPORT_IO,
                    "TCP read failed: ${error.message}",
                    error,
                ),
            )
        } catch (error: Exception) {
            finish(
                NetProtocolException(
                    NetErrorCode.TRANSPORT_IO,
                    "TCP reader failed: ${error.message}",
                    error,
                ),
            )
        }
    }

    private fun writeLoop() {
        try {
            val output = BufferedOutputStream(socket.getOutputStream())
            while (running.get()) {
                val frame = outbound.poll(WRITER_POLL_MILLIS, TimeUnit.MILLISECONDS) ?: continue
                try {
                    output.write(frame)
                    output.flush()
                } finally {
                    pendingWrites.decrementAndGet()
                }
            }
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (error: IOException) {
            finish(
                NetProtocolException(
                    NetErrorCode.TRANSPORT_IO,
                    "TCP write failed: ${error.message}",
                    error,
                ),
            )
        } catch (error: Exception) {
            finish(
                NetProtocolException(
                    NetErrorCode.TRANSPORT_IO,
                    "TCP writer failed: ${error.message}",
                    error,
                ),
            )
        }
    }

    @Synchronized
    private fun finish(error: NetProtocolException) {
        if (!running.compareAndSet(true, false)) return
        closeError.set(error)
        outbound.clear()
        runCatching { socket.close() }
        writer.interrupt()
    }

    private fun errorOf(read: Result.Failure): NetProtocolException =
        read.error as? NetProtocolException
            ?: NetProtocolException(
                NetErrorCode.TRANSPORT_IO,
                "TCP frame read failed: ${read.error.message}",
                read.error,
            )

    companion object {
        const val OUTBOUND_CAPACITY: Int = 1024
        private const val WRITER_POLL_MILLIS = 50L
        private const val CLOSE_JOIN_MILLIS = 500L
        private val THREAD_COUNTER = AtomicLong()

        /** Connects to a TCP listener. [host] defaults to IPv4 loopback. */
        fun connect(
            port: Int,
            host: String = TcpServer.LOOPBACK,
            connectTimeoutMillis: Int = 5_000,
            maxFrameBytes: Int = NetFrames.MAX_FRAME_BYTES,
        ): Result<TcpNetTransport> {
            if (port !in 1..65_535) {
                return Result.Failure(
                    NetProtocolException(
                        NetErrorCode.INVALID_FIELD,
                        "TCP port must be in 1..65535 for a client, got $port",
                    ),
                )
            }
            if (connectTimeoutMillis <= 0) {
                return Result.Failure(
                    NetProtocolException(
                        NetErrorCode.INVALID_FIELD,
                        "connectTimeoutMillis must be > 0, got $connectTimeoutMillis",
                    ),
                )
            }
            if (maxFrameBytes <= 0) {
                return Result.Failure(
                    NetProtocolException(
                        NetErrorCode.INVALID_FIELD,
                        "maxFrameBytes must be > 0, got $maxFrameBytes",
                    ),
                )
            }
            return try {
                val socket = Socket()
                socket.tcpNoDelay = true
                socket.keepAlive = true
                socket.connect(InetSocketAddress(host, port), connectTimeoutMillis)
                Result.Success(TcpNetTransport(socket, maxFrameBytes))
            } catch (error: IOException) {
                Result.Failure(
                    NetProtocolException(
                        NetErrorCode.TRANSPORT_IO,
                        "Failed to connect to $host:$port: ${error.message}",
                        error,
                    ),
                )
            }
        }
    }
}
