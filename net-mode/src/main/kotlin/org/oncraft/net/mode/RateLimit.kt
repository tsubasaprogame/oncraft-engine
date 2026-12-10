package org.oncraft.net.mode

/**
 * Decides whether one inbound frame may be processed.
 *
 * The host creates one limiter per accepted connection and calls [tryAcquire] once for every
 * decoded envelope, before the envelope is handed to the session. Denial closes only that
 * connection and records a `RATE_LIMITED` rejection; the world is never touched.
 *
 * Implementations are single-threaded from the host's point of view and do not need to be
 * thread-safe.
 */
fun interface InboundRateLimiter {
    /** Returns `true` when the frame fits the budget, `false` when it must be rejected. */
    fun tryAcquire(): Boolean
}

/** Creates a fresh [InboundRateLimiter] for every accepted connection. */
fun interface InboundRateLimiterFactory {
    fun create(): InboundRateLimiter

    companion object {
        /** Default factory: no limit. Keeps existing hosts behaviour-identical. */
        @JvmField
        val UNLIMITED: InboundRateLimiterFactory =
            InboundRateLimiterFactory { InboundRateLimiter { true } }
    }
}

/**
 * Token-bucket limiter: [burst] frames may be processed back-to-back, then the budget refills
 * at [permitsPerSecond]. A sustained client that stays at or below the refill rate is never
 * rejected; a flood exhausts the bucket and the next frame closes the connection.
 *
 * [nanoClock] is injectable so tests never sleep. The production default is [System.nanoTime];
 * this is transport protection only and never participates in simulation state or replay.
 */
class TokenBucketRateLimiter(
    private val permitsPerSecond: Int,
    private val burst: Int = permitsPerSecond,
    private val nanoClock: () -> Long = System::nanoTime,
) : InboundRateLimiter {
    private var tokens: Double
    private var lastNanos: Long

    init {
        require(permitsPerSecond > 0) {
            "permitsPerSecond must be > 0, got $permitsPerSecond"
        }
        require(burst > 0) { "burst must be > 0, got $burst" }
        tokens = burst.toDouble()
        lastNanos = nanoClock()
    }

    override fun tryAcquire(): Boolean {
        val now = nanoClock()
        val elapsedNanos = now - lastNanos
        if (elapsedNanos > 0L) {
            val refill = elapsedNanos.toDouble() * permitsPerSecond / NANOS_PER_SECOND
            tokens = minOf(burst.toDouble(), tokens + refill)
            lastNanos = now
        }
        if (tokens < 1.0) return false
        tokens -= 1.0
        return true
    }

    private companion object {
        const val NANOS_PER_SECOND = 1_000_000_000.0
    }
}
