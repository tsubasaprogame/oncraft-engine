package org.oncraft.render.bridge

import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.LimitedLineReader
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderServerMessage
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.SnapshotDeltaBuilder
import org.oncraft.render.protocol.v2.RenderBinaryCodec
import org.oncraft.render.protocol.v2.RenderBinaryFrame
import org.oncraft.render.protocol.v2.RenderCodecException
import org.oncraft.render.protocol.v2.RenderHello
import org.oncraft.render.schema.v2.RenderEnvelope
import java.io.PushbackInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal fun logUnexpectedTransportFailure(
    context: String,
    error: Exception,
    sink: (String) -> Unit = { System.err.println(it) },
) {
    if (error is SocketException) return
    sink("Render TCP $context failed: ${error.message ?: error.javaClass.simpleName}")
}

private enum class WireMode { UNDECIDED, JSON, BINARY }

/**
 * Single-client loopback transport. Socket I/O never runs on the game thread.
 * Each client retains only the newest snapshot not yet sent; on reconnect, the client receives
 * the latest snapshot.
 *
 * `protocolMode` is opt-in:
 * * [RenderProtocolMode.JSON] — schema v1 JSON Lines, byte-for-byte as before;
 * * [RenderProtocolMode.BINARY] — schema v2 frames in both directions;
 * * [RenderProtocolMode.DUAL] — starts as JSON and switches the connection to
 *   binary on its first binary frame (normally a client hello).
 */
class RenderTcpServer(
    private val port: Int,
    private val onCommand: (RenderCommand) -> CommandAck?,
    disconnectedAckRetention: Int,
    /**
     * Включать ли дельта-снапшоты.
     *
     * По умолчанию выключено: старый клиент не знает про SNAPSHOT_DELTA
     * и отбросит такое сообщение. Дельта — это оптимизация протокола,
     * и её включают осознанно, вместе с обновлённым клиентом.
     */
    private val deltaEnabled: Boolean = false,
    private val protocolMode: RenderProtocolMode = RenderProtocolMode.JSON,
    /**
     * How long a dual connection may stay silent before the server commits to
     * JSON. This gives a binary client just enough time to send its hello
     * without changing JSON clients' observable output.
     */
    private val dualHandshakeGraceMs: Long = 200,
    private val statsSink: (String) -> Unit = { System.out.println(it) },
    /** Invoked on the accept thread after a new client replaces the previous one. */
    private val onClientConnected: () -> Unit = {},
    /**
     * Optional merge for two snapshots collapsed while one is still queued in
     * [ClientConnection.pendingSnapshot]: `(pendingOlder, nextNewer) -> merged`.
     *
     * Default is plain last-wins (`{ _, next -> next }`), byte-for-byte the old
     * behavior. Hosts with incremental payload channels (e.g. IRON YARD dynamic
     * mesh geometry whose dirty flags are consumed when building a snapshot) pass
     * a merger that carries unsent payload from `pendingOlder` into `nextNewer` so
     * snapshot coalescing never drops unsent updates.
     */
    private val mergePendingSnapshots: (RenderSnapshot, RenderSnapshot) -> RenderSnapshot = { _, next -> next },
) : AutoCloseable {
    /** Source-compatible shorthand used by tests and simple hosts. */
    constructor(
        port: Int,
        onCommand: (RenderCommand) -> CommandAck?,
    ) : this(port, onCommand, disconnectedAckRetention = 256, deltaEnabled = false)

    private inner class ClientConnection(val socket: Socket) {
        val pendingSnapshot = AtomicReference<RenderSnapshot?>()
        val outbound = ArrayBlockingQueue<RenderServerMessage>(256)

        /**
         * База для дельт этого клиента.
         *
         * Живёт в соединении, а не в сервере: у каждого клиента своя
         * точка отсчёта, и после переподключения она сбрасывается.
         */
        val deltaBuilder = SnapshotDeltaBuilder()

        /**
         * Требование прислать полный снапшот.
         *
         * Выставляется при подключении и когда клиент не смог применить
         * дельту; сбрасывается после отправки полного снапшота.
         */
        @Volatile
        var needsFullSnapshot = true

        private val work = ArrayBlockingQueue<Unit>(1)
        val running = AtomicBoolean(true)

        val input = PushbackInputStream(socket.getInputStream(), RenderBinaryFrame.MAGIC.size)
        val output = socket.getOutputStream()
        val lineReader = LimitedLineReader(input)
        val counters = RenderConnectionCounters(protocolMode)
        val wireMode = AtomicReference(
            when (protocolMode) {
                RenderProtocolMode.JSON -> WireMode.JSON
                RenderProtocolMode.BINARY -> WireMode.BINARY
                RenderProtocolMode.DUAL -> WireMode.UNDECIDED
            },
        )

        fun signal() {
            work.offer(Unit)
        }

        fun awaitWork() {
            work.take()
        }

        fun awaitWork(timeoutNanos: Long): Boolean =
            work.poll(timeoutNanos, TimeUnit.NANOSECONDS) != null

        fun confirmJson() {
            wireMode.compareAndSet(WireMode.UNDECIDED, WireMode.JSON)
        }

        fun switchToBinary() {
            wireMode.set(WireMode.BINARY)
            signal()
        }

        fun effectiveProtocol(): String = when (wireMode.get()) {
            WireMode.BINARY -> "binary"
            WireMode.JSON -> "json"
            WireMode.UNDECIDED -> "undecided"
        }

        fun stats(): RenderConnectionStats = counters.snapshot(effectiveProtocol())
    }

    private val latestSnapshot = AtomicReference<RenderSnapshot?>()
    private val activeClient = AtomicReference<ClientConnection?>()
    private val lastConnectionStats = AtomicReference<RenderConnectionStats?>()
    private val clientLock = Any()
    private val pendingAcks: ArrayBlockingQueue<CommandAck>

    @Volatile
    private var running = false

    @Volatile
    private var serverSocket: ServerSocket? = null

    init {
        require(disconnectedAckRetention > 0) { "disconnectedAckRetention must be positive" }
        require(dualHandshakeGraceMs >= 0) { "dualHandshakeGraceMs must be non-negative" }
        pendingAcks = ArrayBlockingQueue(disconnectedAckRetention)
    }

    val localPort: Int
        get() = serverSocket?.localPort ?: port

    /** Test/diagnostic hook: the accept loop has registered a writer. */
    internal fun hasActiveClient(): Boolean = activeClient.get() != null

    /** Read-only counters for the active connection. */
    fun activeConnectionStats(): RenderConnectionStats? = activeClient.get()?.stats()

    /** Counters for the most recently closed connection. */
    fun lastConnectionStats(): RenderConnectionStats? = lastConnectionStats.get()

    fun start() {
        check(serverSocket == null) { "Render TCP server is already started" }
        val socket = ServerSocket()
        socket.bind(InetSocketAddress(InetAddress.getLoopbackAddress(), port))
        serverSocket = socket
        running = true
        daemonThread("render-tcp-accept") { acceptLoop(socket) }
    }

    fun publish(snapshot: RenderSnapshot) {
        latestSnapshot.set(snapshot)
        activeClient.get()?.let { client ->
            offerSnapshot(client, snapshot)
        }
    }

    private fun offerSnapshot(client: ClientConnection, snapshot: RenderSnapshot) {
        while (true) {
            val previous = client.pendingSnapshot.get()
            val merged = if (previous != null) mergePendingSnapshots(previous, snapshot) else snapshot
            if (client.pendingSnapshot.compareAndSet(previous, merged)) {
                client.signal()
                return
            }
        }
    }

    fun sendAck(ack: CommandAck) {
        synchronized(clientLock) {
            val client = activeClient.get()
            if (client == null) {
                if (!pendingAcks.offer(ack)) {
                    pendingAcks.poll()
                    pendingAcks.offer(ack)
                }
            } else if (!client.outbound.offer(ack)) {
                closeClient(client)
            } else {
                client.signal()
            }
        }
    }

    fun sendError(error: RenderProtocolError) {
        latestSnapshot.set(null)
        val client = activeClient.get() ?: return
        client.pendingSnapshot.set(null)
        // После ошибки протокола клиент сбрасывает состояние —
        // следующий кадр обязан быть полным.
        client.needsFullSnapshot = true
        client.deltaBuilder.reset()
        if (!client.outbound.offer(error)) closeClient(client) else client.signal()
    }

    private fun acceptLoop(server: ServerSocket) {
        while (running) {
            try {
                val socket = server.accept()
                socket.tcpNoDelay = true
                val client = ClientConnection(socket)
                val previous = synchronized(clientLock) {
                    val replaced = activeClient.getAndSet(client)
                    client.pendingSnapshot.set(latestSnapshot.get())
                    // Новое соединение всегда начинается с полного снапшота.
                    client.needsFullSnapshot = true
                    client.deltaBuilder.reset()
                    pendingAcks.drainTo(client.outbound)
                    replaced
                }
                onClientConnected()
                if (previous != null) closeClient(previous)
                daemonThread("render-tcp-writer") { writerLoop(client) }
                daemonThread("render-tcp-reader") { readerLoop(client) }
            } catch (_: SocketException) {
                if (running && serverSocket === server) continue
                break
            } catch (error: Exception) {
                if (!running) break
                logUnexpectedTransportFailure("accept", error)
            }
        }
    }

    private fun readerLoop(client: ClientConnection) {
        try {
            while (running && client.running.get()) {
                val mode = client.wireMode.get()
                val keepGoing = when {
                    mode == WireMode.BINARY -> readBinary(client)
                    protocolMode == RenderProtocolMode.JSON -> readJsonLine(client)
                    protocolMode == RenderProtocolMode.BINARY -> readBinary(client)
                    else -> readDual(client)
                }
                if (!keepGoing) break
            }
        } catch (error: Exception) {
            if (running && client.running.get()) logUnexpectedTransportFailure("reader", error)
        } finally {
            closeClient(client)
        }
    }

    /**
     * Dual mode: JSON remains available until the first binary frame. A v1
     * client always sends `{`, so it never enters the binary branch.
     */
    private fun readDual(client: ClientConnection): Boolean {
        val first = peekFirstByte(client.input)
        if (first < 0) return false
        return if (first == RenderBinaryFrame.MAGIC[0].toInt()) {
            // Switch output before reading, so this frame's response and all
            // subsequent output use binary.
            client.switchToBinary()
            readBinary(client)
        } else {
            client.confirmJson()
            readJsonLine(client)
        }
    }

    private fun readJsonLine(client: ClientConnection): Boolean {
        val line = client.lineReader.readLine() ?: return false
        client.counters.addBytesIn(line.toByteArray(Charsets.UTF_8).size + 1L)
        try {
            val command = RenderJson.decodeCommand(line)
            client.counters.recordIn("COMMAND")
            val ack = onCommand(command)
            if (ack != null && !enqueue(client, ack)) return false
        } catch (error: Exception) {
            client.counters.recordDecodeError()
            client.pendingSnapshot.set(null)
            if (!enqueue(
                    client,
                    RenderProtocolError(
                        code = "INVALID_MESSAGE",
                        message = error.message ?: "Invalid render command",
                    ),
                )
            ) {
                return false
            }
        }
        return true
    }

    private fun readBinary(client: ClientConnection): Boolean {
        val payload = try {
            RenderBinaryFrame.read(client.input) ?: return false
        } catch (error: RenderBinaryFrame.FrameException) {
            client.counters.recordDecodeError()
            // Framing is not recoverable: the stream is no longer aligned.
            enqueue(client, RenderProtocolError(code = "INVALID_FRAME", message = error.message ?: "Invalid frame"))
            return false
        }
        client.counters.addBytesIn((RenderBinaryFrame.HEADER_BYTES + payload.size).toLong())
        val envelope = try {
            RenderBinaryCodec.decodeEnvelope(payload)
        } catch (error: RenderCodecException) {
            client.counters.recordDecodeError()
            return enqueue(
                client,
                RenderProtocolError(code = "INVALID_MESSAGE", message = error.message ?: "Invalid envelope"),
            )
        }
        return when (envelope.messageCase) {
            RenderEnvelope.MessageCase.HELLO -> {
                val hello = try {
                    RenderBinaryCodec.decodeHello(envelope)
                } catch (error: RenderCodecException) {
                    client.counters.recordDecodeError()
                    return enqueue(
                        client,
                        RenderProtocolError(code = "INVALID_MESSAGE", message = error.message ?: "Invalid hello"),
                    )
                }
                client.counters.recordIn("HELLO")
                handleHello(hello)
                true
            }

            RenderEnvelope.MessageCase.COMMAND -> {
                val command = try {
                    RenderBinaryCodec.decodeCommand(envelope)
                } catch (error: RenderCodecException) {
                    client.counters.recordDecodeError()
                    return enqueue(
                        client,
                        RenderProtocolError(code = "INVALID_MESSAGE", message = error.message ?: "Invalid command"),
                    )
                }
                client.counters.recordIn("COMMAND")
                val ack = try {
                    onCommand(command)
                } catch (error: Exception) {
                    client.counters.recordDecodeError()
                    client.pendingSnapshot.set(null)
                    return enqueue(
                        client,
                        RenderProtocolError(
                            code = "INVALID_MESSAGE",
                            message = error.message ?: "Invalid render command",
                        ),
                    )
                }
                ack == null || enqueue(client, ack)
            }

            RenderEnvelope.MessageCase.MESSAGE_NOT_SET -> {
                client.counters.recordDecodeError()
                enqueue(client, RenderProtocolError(code = "INVALID_MESSAGE", message = "Empty render envelope"))
            }

            else -> {
                client.counters.recordDecodeError()
                enqueue(
                    client,
                    RenderProtocolError(
                        code = "INVALID_MESSAGE",
                        message = "Client sent ${envelope.messageCase}",
                    ),
                )
            }
        }
    }

    private fun handleHello(hello: RenderHello) {
        val capabilities = hello.capabilities.joinToString(",").ifEmpty { "<none>" }
        statsSink(
            "Render TCP client hello: client=${hello.client.ifEmpty { "<unknown>" }}, " +
                "protocolVersion=${hello.protocolVersion}, capabilities=$capabilities",
        )
    }

    private fun enqueue(client: ClientConnection, message: RenderServerMessage): Boolean {
        if (!client.outbound.offer(message)) return false
        client.signal()
        return true
    }

    private fun writerLoop(client: ClientConnection) {
        try {
            while (running && client.running.get()) {
                awaitProtocol(client)
                val priorityMessage = client.outbound.poll()
                if (priorityMessage != null) {
                    writeMessage(client, priorityMessage)
                    continue
                }
                val snapshot = client.pendingSnapshot.getAndSet(null)
                if (snapshot != null) {
                    val useDelta = deltaEnabled && !client.needsFullSnapshot && client.deltaBuilder.base() != null
                    val delta = if (useDelta) client.deltaBuilder.build(snapshot) else null
                    if (delta == null) {
                        writeMessage(client, snapshot)
                        client.deltaBuilder.rememberFull(snapshot)
                        client.needsFullSnapshot = false
                    } else {
                        writeMessage(client, delta)
                        client.deltaBuilder.commit(delta, snapshot)
                    }
                } else {
                    client.awaitWork()
                }
            }
        } catch (error: Exception) {
            if (running && client.running.get()) logUnexpectedTransportFailure("writer", error)
        } finally {
            closeClient(client)
        }
    }

    /**
     * In dual mode the writer holds output briefly so a binary hello can win the
     * race without delaying JSON clients by more than [dualHandshakeGraceMs].
     */
    private fun awaitProtocol(client: ClientConnection) {
        if (client.wireMode.get() != WireMode.UNDECIDED) return
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(dualHandshakeGraceMs)
        while (client.wireMode.get() == WireMode.UNDECIDED) {
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) {
                client.confirmJson()
                return
            }
            client.awaitWork(remaining)
        }
    }

    private fun writeMessage(client: ClientConnection, message: RenderServerMessage) {
        try {
            val written = if (client.wireMode.get() == WireMode.BINARY) {
                val envelope = RenderBinaryCodec.envelope(message)
                val frame = RenderBinaryFrame.encode(envelope.toByteArray())
                client.output.write(frame)
                client.output.flush()
                frame.size.toLong()
            } else {
                // Exactly the v1 JSON Lines bytes: payload + '\n', UTF-8.
                val line = "${RenderJson.encode(message)}\n".toByteArray(Charsets.UTF_8)
                client.output.write(line)
                client.output.flush()
                line.size.toLong()
            }
            client.counters.addBytesOut(written)
            client.counters.recordOut(messageType(message))
        } catch (error: Exception) {
            client.counters.recordEncodeError()
            throw error
        }
    }

    private fun messageType(message: RenderServerMessage): String = when (message) {
        is RenderSnapshot -> "SNAPSHOT"
        is org.oncraft.render.api.RenderSnapshotDelta -> "SNAPSHOT_DELTA"
        is CommandAck -> "COMMAND_ACK"
        is RenderProtocolError -> "PROTOCOL_ERROR"
    }

    private fun peekFirstByte(input: PushbackInputStream): Int {
        val first = input.read()
        if (first >= 0) input.unread(first)
        return first
    }

    private fun closeClient(client: ClientConnection) {
        val firstClose = client.running.compareAndSet(true, false)
        client.signal()
        activeClient.compareAndSet(client, null)
        runCatching { client.socket.close() }
        if (firstClose) {
            val stats = client.stats()
            lastConnectionStats.set(stats)
            statsSink(
                "Render TCP client disconnected: protocol=${stats.protocol}, " +
                    "messagesIn=${stats.messagesIn}, messagesOut=${stats.messagesOut}, " +
                    "bytesIn=${stats.bytesIn}, bytesOut=${stats.bytesOut}, " +
                    "decodeErrors=${stats.decodeErrors}, encodeErrors=${stats.encodeErrors}, " +
                    "lastMessageType=${stats.lastMessageType ?: "<none>"}",
            )
        }
    }

    override fun close() {
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        activeClient.getAndSet(null)?.let(::closeClient)
    }

    private fun daemonThread(name: String, action: () -> Unit) {
        Thread(action, name).apply {
            isDaemon = true
            start()
        }
    }
}


