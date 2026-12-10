package org.oncraft.net.prediction

import org.junit.jupiter.api.Test
import org.oncraft.net.mode.NetworkWorld
import org.oncraft.net.mode.PlayerWorldState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteInterpolationBufferTest {

    @Test
    fun `position and velocity are linearly interpolated between snapshots`() {
        val buffer = buffer()
        buffer.observe(0L, listOf(player(REMOTE, x = 0.0, y = 0.0, vx = 0.0, vy = 0.0)))
        buffer.observe(2L, listOf(player(REMOTE, x = 10.0, y = 20.0, vx = 4.0, vy = 8.0)))

        val sample = assertNotNull(buffer.samplePlayer(REMOTE, 1.0))
        assertEquals(5.0, sample.x, 1e-12)
        assertEquals(10.0, sample.y, 1e-12)
        assertEquals(2.0, sample.vx, 1e-12)
        assertEquals(4.0, sample.vy, 1e-12)
        assertEquals(0L, sample.fromTick)
        assertEquals(2L, sample.toTick)
        assertEquals(0.5, sample.alpha, 1e-12)
        assertTrue(!sample.clamped)
        assertEquals(2.5, assertNotNull(buffer.samplePlayer(REMOTE, 0.5)).x, 1e-12)
    }

    @Test
    fun `heading uses the shortest wrapped path across PI`() {
        val buffer = buffer()
        buffer.observe(0L, listOf(player(REMOTE, heading = 3.1)))
        buffer.observe(2L, listOf(player(REMOTE, heading = -3.1)))

        val middle = assertNotNull(buffer.samplePlayer(REMOTE, 1.0))
        // Naive linear blending would land near zero; the shortest path crosses PI.
        assertTrue(abs(middle.heading) > 3.14, "heading was ${middle.heading}")
        assertEquals(PI, abs(middle.heading), 1e-6)
        assertTrue(
            abs(NetworkWorld.normalizeAngle(middle.heading - PI)) < 1e-6,
            "heading must be at the wrapped midpoint, got ${middle.heading}",
        )
    }

    @Test
    fun `sampling before the first or after the last snapshot clamps`() {
        val buffer = buffer()
        buffer.observe(2L, listOf(player(REMOTE, x = 2.0)))
        buffer.observe(4L, listOf(player(REMOTE, x = 4.0)))

        val before = assertNotNull(buffer.samplePlayer(REMOTE, 0.0))
        assertTrue(before.clamped)
        assertEquals(2L, before.fromTick)
        assertEquals(2L, before.toTick)
        assertEquals(0.0, before.alpha)
        assertEquals(2.0, before.x, 1e-12)

        val after = assertNotNull(buffer.samplePlayer(REMOTE, 9.0))
        assertTrue(after.clamped)
        assertEquals(4.0, after.x, 1e-12)

        val single = buffer()
        single.observe(5L, listOf(player(REMOTE, x = 7.0)))
        val only = assertNotNull(single.samplePlayer(REMOTE, 100.0))
        assertTrue(only.clamped)
        assertEquals(7.0, only.x, 1e-12)
    }

    @Test
    fun `history is bounded and duplicates or older snapshots are ignored`() {
        val buffer = buffer(maxSnapshots = 3)
        for (tick in 0L..4L) {
            assertEquals(1, buffer.observe(tick, listOf(player(REMOTE, x = tick.toDouble()))))
        }

        assertEquals(3, buffer.bufferedSnapshotCount)
        assertEquals(5L, buffer.recordedSnapshotCount)
        val oldest = assertNotNull(buffer.samplePlayer(REMOTE, 0.0))
        assertTrue(oldest.clamped)
        assertEquals(2L, oldest.fromTick, "only the newest three ticks may remain")

        val ignoredBefore = buffer.ignoredSnapshotCount
        assertEquals(0, buffer.observe(4L, listOf(player(REMOTE, x = 99.0))), "duplicate tick")
        assertEquals(0, buffer.observe(3L, listOf(player(REMOTE, x = 99.0))), "older tick")
        assertEquals(ignoredBefore + 2L, buffer.ignoredSnapshotCount)
        assertEquals(3, buffer.bufferedSnapshotCount)
        assertEquals(4.0, assertNotNull(buffer.samplePlayer(REMOTE, 4.0)).x, 1e-12)
    }

    @Test
    fun `missing player and player join or leave are reflected`() {
        val buffer = buffer()
        buffer.observe(0L, listOf(player("alpha"), player("bravo")))
        buffer.observe(1L, listOf(player("alpha"), player("bravo")))
        assertEquals(listOf("alpha", "bravo"), buffer.playerIds)
        assertNull(buffer.samplePlayer("charlie", 0.5))

        buffer.observe(2L, listOf(player("alpha")))
        assertEquals(listOf("alpha"), buffer.playerIds)
        assertEquals(1, buffer.sample(1.5).size, "a departed player must not be sampled")

        buffer.observe(3L, listOf(player("alpha"), player("bravo")))
        assertEquals(listOf("alpha", "bravo"), buffer.playerIds)
        val rejoined = assertNotNull(buffer.samplePlayer("bravo", 3.0))
        assertTrue(rejoined.clamped, "a rejoin starts with one snapshot")
    }

    @Test
    fun `local player is never recorded or sampled`() {
        val buffer = buffer(local = LOCAL)
        buffer.observe(0L, listOf(player(LOCAL, x = 1.0), player(REMOTE, x = 2.0)))

        assertEquals(listOf(REMOTE), buffer.playerIds)
        assertNull(buffer.samplePlayer(LOCAL, 0.0))
        assertEquals(listOf(REMOTE), buffer.sample(0.0).map { it.playerId })
    }

    @Test
    fun `repeated samples are deterministic and sorted by player id`() {
        val buffer = buffer()
        buffer.observe(
            0L,
            listOf(player("zulu", x = 0.0), player("alpha", x = 0.0), player(REMOTE, x = 0.0)),
        )
        buffer.observe(
            2L,
            listOf(player("zulu", x = 2.0), player("alpha", x = 4.0), player(REMOTE, x = 6.0)),
        )

        val first = buffer.sample(0.75).map { it.playerId to it.x }
        val second = buffer.sample(0.75).map { it.playerId to it.x }
        assertEquals(first, second)
        assertEquals(listOf("alpha", REMOTE, "zulu"), first.map { it.first })
        assertEquals(listOf(1.5, 2.25, 0.75), first.map { it.second })
    }

    @Test
    fun `sample tick subtracts the configured delay and clamps at zero`() {
        val buffer = buffer(delayTicks = 3)
        assertNull(buffer.sampleTick())
        buffer.observe(10L, listOf(player(REMOTE)))
        assertEquals(7.0, assertNotNull(buffer.sampleTick()))
        val early = buffer(delayTicks = 50)
        early.observe(4L, listOf(player(REMOTE)))
        assertEquals(0.0, assertNotNull(early.sampleTick()))
    }

    @Test
    fun `configuration and inputs are validated`() {
        assertEquals(2, RemoteInterpolationConfig().interpolationDelayTicks)
        assertEquals(120, RemoteInterpolationConfig().maxSnapshots)
        assertFailsWith<IllegalArgumentException> {
            RemoteInterpolationConfig(interpolationDelayTicks = -1)
        }
        assertFailsWith<IllegalArgumentException> {
            RemoteInterpolationConfig(
                interpolationDelayTicks = RemoteInterpolationConfig.MAX_INTERPOLATION_DELAY_TICKS + 1,
            )
        }
        assertFailsWith<IllegalArgumentException> { RemoteInterpolationConfig(maxSnapshots = 0) }
        assertFailsWith<IllegalArgumentException> {
            RemoteInterpolationConfig(maxSnapshots = RemoteInterpolationConfig.MAX_SNAPSHOTS + 1)
        }
        assertFailsWith<IllegalArgumentException> {
            RemoteInterpolationBuffer("bad id")
        }
        val buffer = buffer()
        assertFailsWith<IllegalArgumentException> { buffer.observe(-1L, emptyList()) }
        assertFailsWith<IllegalArgumentException> { buffer.sample(Double.NaN) }
    }

    private fun buffer(
        local: String = LOCAL,
        delayTicks: Int = 0,
        maxSnapshots: Int = 8,
    ) = RemoteInterpolationBuffer(
        local,
        RemoteInterpolationConfig(
            interpolationDelayTicks = delayTicks,
            maxSnapshots = maxSnapshots,
        ),
    )

    private fun player(
        id: String,
        x: Double = 0.0,
        y: Double = 0.0,
        vx: Double = 0.0,
        vy: Double = 0.0,
        heading: Double = 0.0,
    ) = PlayerWorldState(id, x, y, vx, vy, heading)

    companion object {
        private const val LOCAL = "player-1"
        private const val REMOTE = "player-2"
    }
}
