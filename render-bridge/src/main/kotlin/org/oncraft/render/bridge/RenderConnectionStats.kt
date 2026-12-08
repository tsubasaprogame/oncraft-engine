package org.oncraft.render.bridge

import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** Wire transport selected by `oncraft.render.protocol`. */
enum class RenderProtocolMode {
    /** Schema v1 JSON Lines in both directions. Default. */
    JSON,

    /** Schema v2 binary frames in both directions. */
    BINARY,

    /** Start as JSON and switch a connection to binary on its first binary frame. */
    DUAL,
    ;

    companion object {
        fun parse(raw: String?): RenderProtocolMode {
            if (raw == null) return JSON
            return when (raw.trim().lowercase()) {
                "", "json", "json-lines", "v1" -> JSON
                "binary", "bin", "v2" -> BINARY
                "dual", "auto" -> DUAL
                else -> throw IllegalArgumentException(
                    "oncraft.render.protocol must be 'json', 'binary' or 'dual', got '$raw'",
                )
            }
        }
    }
}

/**
 * Immutable per-connection counters. `protocol` is the effective wire mode
 * (`json`, `binary` or `undecided` while a dual connection has not spoken yet).
 */
data class RenderConnectionStats(
    val configuredProtocol: String,
    val protocol: String,
    val messagesIn: Long,
    val messagesOut: Long,
    val bytesIn: Long,
    val bytesOut: Long,
    val decodeErrors: Long,
    val encodeErrors: Long,
    val lastMessageType: String?,
)

internal class RenderConnectionCounters(private val configured: RenderProtocolMode) {
    private val messagesIn = AtomicLong()
    private val messagesOut = AtomicLong()
    private val bytesIn = AtomicLong()
    private val bytesOut = AtomicLong()
    private val decodeErrors = AtomicLong()
    private val encodeErrors = AtomicLong()
    private val lastMessageType = AtomicReference<String?>()

    fun recordIn(messageType: String) {
        messagesIn.incrementAndGet()
        lastMessageType.set(messageType)
    }

    fun recordOut(messageType: String) {
        messagesOut.incrementAndGet()
        lastMessageType.set(messageType)
    }

    fun recordDecodeError() {
        decodeErrors.incrementAndGet()
    }

    fun recordEncodeError() {
        encodeErrors.incrementAndGet()
    }

    fun addBytesIn(count: Long) = bytesIn.addAndGet(count)

    fun addBytesOut(count: Long) = bytesOut.addAndGet(count)

    fun snapshot(effectiveProtocol: String): RenderConnectionStats = RenderConnectionStats(
        configuredProtocol = configured.name.lowercase(),
        protocol = effectiveProtocol,
        messagesIn = messagesIn.get(),
        messagesOut = messagesOut.get(),
        bytesIn = bytesIn.get(),
        bytesOut = bytesOut.get(),
        decodeErrors = decodeErrors.get(),
        encodeErrors = encodeErrors.get(),
        lastMessageType = lastMessageType.get(),
    )
}
