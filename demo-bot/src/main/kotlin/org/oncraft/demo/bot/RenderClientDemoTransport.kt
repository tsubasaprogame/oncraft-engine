package org.oncraft.demo.bot

import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.client.RenderClient
import java.time.Duration
import java.util.concurrent.TimeUnit

class RenderClientDemoTransport(
    port: Int = 4747,
    ackTimeout: Duration = Duration.ofSeconds(5),
    pollInterval: Duration = Duration.ofMillis(5),
) : DemoTransport {
    private val ackTimeoutNanos = ackTimeout.toNanos()
    private val pollIntervalNanos = pollInterval.toNanos()
    private val snapshotMonitor = Object()
    private var snapshotSignalled = false

    @Volatile
    private var latest: RenderSnapshot? = null

    @Volatile
    private var closed = false

    private val client: RenderClient

    init {
        require(ackTimeoutNanos >= 0) { "ackTimeout must not be negative" }
        require(pollIntervalNanos > 0) { "pollInterval must be positive" }
        client = RenderClient(port, snapshotSink = { snapshot ->
            synchronized(snapshotMonitor) {
                latest = snapshot
                snapshotSignalled = true
                snapshotMonitor.notifyAll()
            }
            true
        })
    }

    override fun latestSnapshot(): RenderSnapshot? = latest

    override fun send(command: RenderCommand): CommandAck {
        throwIfUnavailable()
        client.send(command)
        val deadline = System.nanoTime() + ackTimeoutNanos
        while (true) {
            client.ackFor(command.commandId)?.let { return it }
            throwIfUnavailable()
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) {
                throw DemoTransportException("ACK_TIMEOUT", "Timed out waiting for ${command.commandId}")
            }
            sleep(minOf(pollIntervalNanos, remaining))
        }
    }

    override fun awaitNextSnapshot(afterSequence: Long, timeout: Duration): RenderSnapshot {
        require(!timeout.isNegative) { "timeout must not be negative" }
        val deadline = System.nanoTime() + timeout.toNanos()
        while (true) {
            throwIfUnavailable()
            synchronized(snapshotMonitor) {
                latest?.let { snapshot ->
                    if (snapshot.sequence > afterSequence) {
                        snapshotSignalled = false
                        return snapshot
                    }
                }
                if (snapshotSignalled) {
                    snapshotSignalled = false
                } else {
                    val remaining = deadline - System.nanoTime()
                    if (remaining <= 0) {
                        throw DemoTransportException(
                            "SNAPSHOT_TIMEOUT",
                            "Timed out waiting for snapshot after sequence $afterSequence",
                        )
                    }
                    waitForSignal(minOf(pollIntervalNanos, remaining))
                }
            }
        }
    }

    override fun protocolError(): RenderProtocolError? = client.protocolError() ?: if (closed) {
        RenderProtocolError(code = "DISCONNECTED", message = "Demo transport closed")
    } else {
        null
    }

    override fun close() {
        closed = true
        client.close()
        synchronized(snapshotMonitor) {
            snapshotMonitor.notifyAll()
        }
    }

    private fun throwIfUnavailable() {
        client.protocolError()?.let { throw DemoTransportException(it.code, it.message) }
        if (closed) throw DemoTransportException("DISCONNECTED", "Demo transport closed")
    }

    private fun sleep(nanos: Long) {
        val millis = TimeUnit.NANOSECONDS.toMillis(nanos)
        val remainder = (nanos - TimeUnit.MILLISECONDS.toNanos(millis)).toInt()
        Thread.sleep(millis, remainder)
    }

    private fun waitForSignal(nanos: Long) {
        val millis = TimeUnit.NANOSECONDS.toMillis(nanos)
        val remainder = (nanos - TimeUnit.MILLISECONDS.toNanos(millis)).toInt()
        snapshotMonitor.wait(millis, remainder)
    }
}
