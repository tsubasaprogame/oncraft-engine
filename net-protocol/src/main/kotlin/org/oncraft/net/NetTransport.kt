package org.oncraft.net

import org.oncraft.core.errors.Result

/**
 * Minimal transport boundary used by [NetSession].
 *
 * Implementations carry decoded [NetEnvelope] values; JSON framing belongs to [NetJson] and is
 * deliberately not part of this interface. The interface starts no threads and reads no wall
 * clock: a caller decides when messages are delivered and when [NetSession.receive] is polled.
 */
interface NetTransport {
    fun send(envelope: NetEnvelope): Result<Unit>

    /** Returns the next queued envelope, or `null` when the transport is empty. */
    fun receive(): Result<NetEnvelope?>

    fun close()
}

/**
 * Deterministic in-memory transport pair.
 *
 * Each endpoint has an inbox and an outbox. [send] appends to the outbox; [deliver] or
 * [deliverOne] moves envelopes to the linked peer's inbox in FIFO order. Nothing is delivered
 * implicitly, so tests and loopback callers fully control ordering.
 */
class LoopbackTransport internal constructor() : NetTransport {
    private val inbox = ArrayDeque<NetEnvelope>()
    private val outbox = ArrayDeque<NetEnvelope>()
    private var peer: LoopbackTransport? = null
    private var closed = false

    override fun send(envelope: NetEnvelope): Result<Unit> {
        if (closed) {
            return Result.Failure(
                NetProtocolException(NetErrorCode.TRANSPORT_CLOSED, "Loopback transport is closed"),
            )
        }
        outbox.addLast(envelope)
        return Result.Success(Unit)
    }

    override fun receive(): Result<NetEnvelope?> {
        if (closed) {
            return Result.Failure(
                NetProtocolException(NetErrorCode.TRANSPORT_CLOSED, "Loopback transport is closed"),
            )
        }
        return Result.Success(inbox.removeFirstOrNull())
    }

    override fun close() {
        closed = true
        inbox.clear()
        outbox.clear()
    }

    fun pendingInbound(): Int = inbox.size

    fun pendingOutbound(): Int = outbox.size

    fun isClosed(): Boolean = closed

    /** Returns the next queued outbound envelope without delivering it. */
    fun peekOutbound(): NetEnvelope? = outbox.firstOrNull()

    /** Moves every queued outbound envelope to the linked peer, FIFO. Returns the count. */
    fun deliver(): Int {
        val target = peer ?: return 0
        var delivered = 0
        while (outbox.isNotEmpty()) {
            target.inbox.addLast(outbox.removeFirst())
            delivered += 1
        }
        return delivered
    }

    /** Moves one queued outbound envelope to the linked peer. */
    fun deliverOne(): Boolean {
        val target = peer ?: return false
        val next = outbox.removeFirstOrNull() ?: return false
        target.inbox.addLast(next)
        return true
    }

    internal fun link(other: LoopbackTransport) {
        peer = other
        other.peer = this
    }

    companion object {
        /** Creates two linked endpoints. The first is conventionally the client. */
        fun pair(): Pair<LoopbackTransport, LoopbackTransport> {
            val first = LoopbackTransport()
            val second = LoopbackTransport()
            first.link(second)
            return first to second
        }
    }
}
