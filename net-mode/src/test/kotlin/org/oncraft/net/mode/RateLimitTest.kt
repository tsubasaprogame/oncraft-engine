package org.oncraft.net.mode

import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class RateLimitTest {

    @Test
    fun `burst permits are consumed and the next frame is denied`() {
        var now = 0L
        val limiter = TokenBucketRateLimiter(
            permitsPerSecond = 10,
            burst = 3,
            nanoClock = { now },
        )

        repeat(3) { assertTrue(limiter.tryAcquire(), "burst frame ${it + 1} must pass") }
        assertFalse(limiter.tryAcquire(), "frame above the burst must be denied")
    }

    @Test
    fun `tokens refill at the configured rate`() {
        var now = 0L
        val limiter = TokenBucketRateLimiter(
            permitsPerSecond = 4,
            burst = 2,
            nanoClock = { now },
        )
        repeat(2) { assertTrue(limiter.tryAcquire()) }
        assertFalse(limiter.tryAcquire())

        // A quarter of a second refills exactly one permit at 4 permits/second.
        now += 250_000_000L
        assertTrue(limiter.tryAcquire(), "one refilled permit must pass")
        assertFalse(limiter.tryAcquire(), "the bucket must be empty again")

        // Refill is capped at burst: a long pause must not accumulate an unbounded budget.
        now += 60_000_000_000L
        repeat(2) { assertTrue(limiter.tryAcquire()) }
        assertFalse(limiter.tryAcquire())
    }

    @Test
    fun `a clock that does not advance never refills`() {
        val limiter = TokenBucketRateLimiter(
            permitsPerSecond = 100,
            burst = 1,
            nanoClock = { 42L },
        )
        assertTrue(limiter.tryAcquire())
        assertFalse(limiter.tryAcquire())
    }

    @Test
    fun `invalid configuration is rejected`() {
        assertFailsWith<IllegalArgumentException> {
            TokenBucketRateLimiter(permitsPerSecond = 0)
        }
        assertFailsWith<IllegalArgumentException> {
            TokenBucketRateLimiter(permitsPerSecond = 10, burst = 0)
        }
    }
}
