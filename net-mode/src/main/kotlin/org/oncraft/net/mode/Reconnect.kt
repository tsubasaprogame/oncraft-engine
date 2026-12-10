package org.oncraft.net.mode

/**
 * Client-side heartbeat supervision.
 *
 * The client sends one `ping` every [intervalMillis] while its session is ready. Any inbound
 * frame, including the host's automatic `pong`, refreshes the liveness deadline. When no frame
 * arrives for [timeoutMillis], the client abandons the connection and lets its reconnect policy
 * take over.
 *
 * Both values are transport supervision only; they never participate in simulation state or
 * replay. [timeoutMillis] must be at least [intervalMillis].
 */
data class HeartbeatOptions(
    val intervalMillis: Long = DEFAULT_INTERVAL_MILLIS,
    val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
) {
    init {
        require(intervalMillis in 1..MAX_MILLIS) {
            "heartbeat intervalMillis must be in 1..$MAX_MILLIS, got $intervalMillis"
        }
        require(timeoutMillis in intervalMillis..MAX_MILLIS) {
            "heartbeat timeoutMillis must be in $intervalMillis..$MAX_MILLIS, got $timeoutMillis"
        }
    }

    companion object {
        const val DEFAULT_INTERVAL_MILLIS: Long = 2_000L
        const val DEFAULT_TIMEOUT_MILLIS: Long = 6_000L
        const val MAX_MILLIS: Long = 300_000L
    }
}

/**
 * Automatic client reconnect with exponential backoff.
 *
 * The first retry waits [initialDelayMillis]; every later retry grows by [multiplier] up to
 * [maxDelayMillis]. A successful connection resets the attempt counter. [maxAttempts] `0` retries
 * until [NetworkClient.close] is called; a positive value gives up after that many failed
 * attempts and closes the client with the last error.
 *
 * [connectTimeoutMillis] bounds each reconnect attempt so a dead LAN peer cannot stall the
 * worker for the full initial connect timeout.
 */
data class ReconnectPolicy(
    val initialDelayMillis: Long = DEFAULT_INITIAL_DELAY_MILLIS,
    val maxDelayMillis: Long = DEFAULT_MAX_DELAY_MILLIS,
    val multiplier: Double = DEFAULT_MULTIPLIER,
    val maxAttempts: Int = 0,
    val connectTimeoutMillis: Int = DEFAULT_CONNECT_TIMEOUT_MILLIS,
) {
    init {
        require(initialDelayMillis in 0..MAX_DELAY_MILLIS) {
            "initialDelayMillis must be in 0..$MAX_DELAY_MILLIS, got $initialDelayMillis"
        }
        require(maxDelayMillis in initialDelayMillis..MAX_DELAY_MILLIS) {
            "maxDelayMillis must be in $initialDelayMillis..$MAX_DELAY_MILLIS, got $maxDelayMillis"
        }
        require(multiplier >= 1.0 && multiplier.isFinite() && multiplier <= MAX_MULTIPLIER) {
            "multiplier must be in 1.0..$MAX_MULTIPLIER, got $multiplier"
        }
        require(maxAttempts >= 0) { "maxAttempts must be >= 0, got $maxAttempts" }
        require(connectTimeoutMillis in 1..MAX_CONNECT_TIMEOUT_MILLIS) {
            "connectTimeoutMillis must be in 1..$MAX_CONNECT_TIMEOUT_MILLIS, " +
                "got $connectTimeoutMillis"
        }
    }

    /** Next backoff delay after [current], clamped to [initialDelayMillis]..[maxDelayMillis]. */
    internal fun nextDelay(current: Long): Long {
        val grown = if (multiplier <= 1.0) {
            current
        } else {
            (current.toDouble() * multiplier).toLong()
        }
        return grown.coerceIn(initialDelayMillis, maxDelayMillis)
    }

    companion object {
        const val DEFAULT_INITIAL_DELAY_MILLIS: Long = 250L
        const val DEFAULT_MAX_DELAY_MILLIS: Long = 2_000L
        const val DEFAULT_MULTIPLIER: Double = 2.0
        const val DEFAULT_CONNECT_TIMEOUT_MILLIS: Int = 1_000
        const val MAX_DELAY_MILLIS: Long = 60_000L
        const val MAX_MULTIPLIER: Double = 10.0
        const val MAX_CONNECT_TIMEOUT_MILLIS: Int = 60_000
    }
}
