package org.oncraft.render.bridge

import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.LimitedLineReader
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderServerMessage
import org.oncraft.render.api.RenderSnapshot
import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicReference

internal fun logUnexpectedTransportFailure(
    context: String,
    error: Exception,
    sink: (String) -> Unit = { System.err.println(it) },
) {
    if (error is SocketException) return
    sink("Render TCP $context failed: ${error.message ?: error.javaClass.simpleName}")
}

/**
 * Single-client loopback transport. Socket I/O never runs on the game thread.
 * Each client retains only the newest snapshot not yet sent; on reconnect, the client receives
 * the latest snapshot.
 */
class RenderTcpServer(
    private val port: Int,
    private val onCommand: (RenderCommand) -> CommandAck?,
    disconnectedAckRetention: Int,
) : AutoCloseable {
    constructor(
        port: Int,
        onCommand: (RenderCommand) -> CommandAck?,
    ) : this(port, onCommand, disconnectedAckRetention = 256)

    private class ClientConnection(val socket: Socket) {
        val pendingSnapshot = AtomicReference<RenderSnapshot?>()
        val outbound = ArrayBlockingQueue<RenderServerMessage>(256)
        private val work = ArrayBlockingQueue<Unit>(1)

        @Volatile
        var running = true

        fun signal() {
            work.offer(Unit)
        }

        fun awaitWork() {
            work.take()
        }
    }

    private val latestSnapshot = AtomicReference<RenderSnapshot?>()
    private val activeClient = AtomicReference<ClientConnection?>()
    private val clientLock = Any()
    private val pendingAcks: ArrayBlockingQueue<CommandAck>

    @Volatile
    private var running = false

    @Volatile
    private var serverSocket: ServerSocket? = null

    init {
        require(disconnectedAckRetention > 0) { "disconnectedAckRetention must be positive" }
        pendingAcks = ArrayBlockingQueue(disconnectedAckRetention)
    }

    val localPort: Int
        get() = serverSocket?.localPort ?: port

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
            client.pendingSnapshot.set(snapshot)
            client.signal()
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
                    pendingAcks.drainTo(client.outbound)
                    replaced
                }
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
            val reader = LimitedLineReader(client.socket.getInputStream())
            while (running && client.running) {
                val line = reader.readLine() ?: break
                try {
                    val ack = onCommand(RenderJson.decodeCommand(line))
                    if (ack != null) {
                        if (!client.outbound.offer(ack)) break
                        client.signal()
                    }
                } catch (error: Exception) {
                    val protocolError = RenderProtocolError(
                        code = "INVALID_MESSAGE",
                        message = error.message ?: "Invalid render command",
                    )
                    client.pendingSnapshot.set(null)
                    if (!client.outbound.offer(protocolError)) break
                    client.signal()
                }
            }
        } catch (error: Exception) {
            if (running && client.running) logUnexpectedTransportFailure("reader", error)
        } finally {
            closeClient(client)
        }
    }

    private fun writerLoop(client: ClientConnection) {
        try {
            val writer = BufferedWriter(OutputStreamWriter(client.socket.getOutputStream(), Charsets.UTF_8))
            while (running && client.running) {
                val priorityMessage = client.outbound.poll()
                if (priorityMessage != null) {
                    writeMessage(writer, priorityMessage)
                    continue
                }
                val snapshot = client.pendingSnapshot.getAndSet(null)
                if (snapshot != null) {
                    writeMessage(writer, snapshot)
                } else {
                    client.awaitWork()
                }
            }
        } catch (error: Exception) {
            if (running && client.running) logUnexpectedTransportFailure("writer", error)
        } finally {
            closeClient(client)
        }
    }

    private fun writeMessage(writer: BufferedWriter, message: RenderServerMessage) {
        writer.write(RenderJson.encode(message))
        writer.newLine()
        writer.flush()
    }

    private fun closeClient(client: ClientConnection) {
        client.running = false
        client.signal()
        activeClient.compareAndSet(client, null)
        runCatching { client.socket.close() }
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
