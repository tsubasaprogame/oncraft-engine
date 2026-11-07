package org.oncraft.demo.bot

import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderSnapshot
import java.time.Duration

interface DemoTransport : AutoCloseable {
    fun latestSnapshot(): RenderSnapshot?
    fun send(command: RenderCommand): CommandAck
    fun awaitNextSnapshot(afterSequence: Long, timeout: Duration): RenderSnapshot
    fun protocolError(): RenderProtocolError?
}

class DemoTransportException(
    val code: String,
    message: String,
    cause: Throwable? = null,
) : IllegalStateException("[$code] $message", cause)
