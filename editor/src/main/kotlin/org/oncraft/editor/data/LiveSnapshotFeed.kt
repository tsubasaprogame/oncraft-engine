package org.oncraft.editor.data

import java.io.Closeable
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.LimitedLineReader
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderServerMessage
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderSnapshotDelta

/** Default loopback port used by the render bridge. */
const val EDITOR_RENDER_PORT: Int = 4747

/**
 * Blocking snapshot feed used on a background thread.
 *
 * [read] must return when the connection ends or [close] is called. It must
 * never write to the bridge: the editor consumes the versioned contract only.
 */
interface LiveSnapshotFeed : Closeable {
    fun read(handler: LiveSnapshotHandler)
}

fun interface LiveSnapshotFeedFactory {
    /** Connect and return a feed. May block, but only on a background thread. */
    fun open(): LiveSnapshotFeed
}

/** Receives decoded render-contract server messages. */
interface LiveSnapshotHandler {
    fun onMessage(message: RenderServerMessage)

    fun onProtocolError(error: RenderProtocolError)
}

/**
 * Connects to the render bridge over loopback TCP and decodes JSON Lines.
 *
 * The socket is opened read-only: only [Socket.getInputStream] is used, so the
 * editor cannot send commands or full-snapshot requests through this adapter.
 */
class RenderContractFeedFactory(
    private val port: Int = EDITOR_RENDER_PORT,
) : LiveSnapshotFeedFactory {
    override fun open(): LiveSnapshotFeed = RenderContractFeed(port)
}

private class RenderContractFeed(
    port: Int,
) : LiveSnapshotFeed {

    private val socket = Socket(InetAddress.getLoopbackAddress(), port).apply {
        tcpNoDelay = true
    }
    private val closed = AtomicBoolean(false)

    override fun read(handler: LiveSnapshotHandler) {
        val reader = LimitedLineReader(socket.getInputStream())
        while (!closed.get()) {
            val line = reader.readLine() ?: return
            when (val message = RenderJson.decodeServerMessage(line)) {
                is RenderSnapshot -> handler.onMessage(message)
                is RenderSnapshotDelta -> handler.onMessage(message)
                is RenderProtocolError -> handler.onProtocolError(message)
                // No commands are sent, so acknowledgements are not expected;
                // if one arrives it is ignored rather than treated as an error.
                is CommandAck -> Unit
            }
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            runCatching { socket.close() }
        }
    }
}
