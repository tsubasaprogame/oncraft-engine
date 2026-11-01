package org.oncraft.render.lwjgl

import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.LimitedLineReader
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderSnapshot
import java.io.Closeable
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** Socket reader only: this class never calls GLFW or OpenGL. */
class RenderClient(
    port: Int = 4747,
    private val acknowledgementRetention: Int = 1024,
) : Closeable {
    init {
        require(acknowledgementRetention > 0) { "acknowledgementRetention must be positive" }
    }

    private val socket = Socket(InetAddress.getLoopbackAddress(), port)
    private val writer = socket.getOutputStream().bufferedWriter(Charsets.UTF_8)
    private val latest = AtomicReference<RenderSnapshot?>()

    @Volatile
    private var newest: RenderSnapshot? = null
    private val acknowledgementLock = Any()
    private val acknowledgements = LinkedHashMap<String, CommandAck>()
    private val lastError = AtomicReference<RenderProtocolError?>()

    @Volatile
    private var running = true

    private val reader = thread(isDaemon = true, name = "render-client-reader") {
        val lines = LimitedLineReader(socket.getInputStream())
        try {
            while (running) {
                val line = lines.readLine() ?: break
                when (val message = RenderJson.decodeServerMessage(line)) {
                    is RenderSnapshot -> accept(message)
                    is CommandAck -> recordAcknowledgement(message)
                    is RenderProtocolError -> lastError.set(message)
                }
            }
        } catch (_: Exception) {
            if (running) close()
        }
    }

    private fun accept(snapshot: RenderSnapshot) {
        if (snapshot.schemaVersion != RENDER_SCHEMA_VERSION) return
        val old = newest
        if (old != null && old.systemId == snapshot.systemId && snapshot.sequence <= old.sequence) return
        newest = snapshot
        when (lastError.get()?.code) {
            "LOCATION_REFRESH_FAILED", "INTERACTION_REFRESH_FAILED" -> lastError.set(null)
        }
        latest.set(snapshot)
    }

    private fun recordAcknowledgement(ack: CommandAck) {
        synchronized(acknowledgementLock) {
            acknowledgements[ack.commandId] = ack
            while (acknowledgements.size > acknowledgementRetention) {
                val eldest = acknowledgements.entries.iterator()
                eldest.next()
                eldest.remove()
            }
        }
    }

    fun consumeLatestSnapshot(): RenderSnapshot? = latest.getAndSet(null)

    fun ackFor(commandId: String): CommandAck? = synchronized(acknowledgementLock) {
        acknowledgements[commandId]
    }

    fun protocolError(): RenderProtocolError? = lastError.get()

    @Synchronized
    fun send(command: RenderCommand) {
        writer.write(RenderJson.encode(command))
        writer.newLine()
        writer.flush()
    }

    override fun close() {
        running = false
        runCatching { socket.close() }
    }
}
