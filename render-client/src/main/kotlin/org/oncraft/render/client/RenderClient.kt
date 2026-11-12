package org.oncraft.render.client

import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.LimitedLineReader
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderSnapshotDelta
import org.oncraft.render.api.applyDelta
import java.io.Closeable
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** Socket reader only: this class never calls GLFW or OpenGL. */
class RenderClient(
    port: Int = 4747,
    private val acknowledgementRetention: Int = 1024,
    private val snapshotSink: (RenderSnapshot) -> Boolean,
) : Closeable {
    init {
        require(acknowledgementRetention > 0) { "acknowledgementRetention must be positive" }
    }

    private val socket = Socket(InetAddress.getLoopbackAddress(), port)
    private val writer = socket.getOutputStream().bufferedWriter(Charsets.UTF_8)
    private val acknowledgementLock = Any()
    private val acknowledgements = LinkedHashMap<String, CommandAck>()
    private val lastError = AtomicReference<RenderProtocolError?>()

    @Volatile
    private var running = true

    /**
     * Последний полный снапшот, собранный на клиенте.
     *
     * Нужен только когда сервер присылает дельты: чтобы применить дельту,
     * надо знать состояние, к которому она относится. При обычном режиме
     * поле не используется.
     */
    private val assembled = AtomicReference<RenderSnapshot?>()

    private val reader = thread(isDaemon = true, name = "render-client-reader") {
        val lines = LimitedLineReader(socket.getInputStream())
        try {
            while (running) {
                val line = lines.readLine() ?: break
                when (val message = RenderJson.decodeServerMessage(line)) {
                    is RenderSnapshot -> accept(message)
                    is RenderSnapshotDelta -> acceptDelta(message)
                    is CommandAck -> recordAcknowledgement(message)
                    is RenderProtocolError -> lastError.set(message)
                }
            }
        } catch (_: Exception) {
            // The disconnect state below is the renderer-facing diagnostic.
        } finally {
            if (running) disconnect()
        }
    }

    private fun accept(snapshot: RenderSnapshot) {
        if (snapshot.schemaVersion != RENDER_SCHEMA_VERSION) {
            lastError.set(
                RenderProtocolError(
                    code = "INCOMPATIBLE_SCHEMA",
                    message = "Expected $RENDER_SCHEMA_VERSION but received ${snapshot.schemaVersion}",
                ),
            )
            return
        }
        if (!snapshotSink(snapshot)) return
        assembled.set(snapshot)
        when (lastError.get()?.code) {
            "LOCATION_REFRESH_FAILED", "INTERACTION_REFRESH_FAILED", "INCOMPATIBLE_SCHEMA" -> lastError.set(null)
        }
    }

    /**
     * Применить дельту к собранному состоянию.
     *
     * Если база неизвестна (клиент переподключился или пропустил кадр),
     * дельта отбрасывается, а последний полный снапшот сохраняется как есть:
     * следующий кадр сервер всё равно пришлёт полным — база живёт
     * в соединении на стороне сервера.
     */
    private fun acceptDelta(delta: RenderSnapshotDelta) {
        if (delta.schemaVersion != RENDER_SCHEMA_VERSION) {
            lastError.set(
                RenderProtocolError(
                    code = "INCOMPATIBLE_SCHEMA",
                    message = "Expected $RENDER_SCHEMA_VERSION but received ${delta.schemaVersion}",
                ),
            )
            return
        }
        val base = assembled.get() ?: return
        val next = base.applyDelta(delta) ?: return
        if (!snapshotSink(next)) return
        assembled.set(next)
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

    fun ackFor(commandId: String): CommandAck? = synchronized(acknowledgementLock) {
        acknowledgements[commandId]
    }

    fun protocolError(): RenderProtocolError? = lastError.get()

    @Synchronized
    fun send(command: RenderCommand) {
        if (!running) return
        try {
            writer.write(RenderJson.encode(command))
            writer.newLine()
            writer.flush()
        } catch (_: Exception) {
            if (running) disconnect()
        }
    }

    private fun disconnect() {
        lastError.set(RenderProtocolError(code = "DISCONNECTED", message = "Connection to render bridge closed"))
        close()
    }

    override fun close() {
        running = false
        runCatching { socket.close() }
    }
}
