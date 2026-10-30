package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import org.oncraft.render.api.RenderBody
import org.oncraft.render.api.RenderBodyKind
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SnapshotInterpolatorTest {
    @Test
    fun `interpolates positions and shortest heading at midpoint`() {
        // Arrange
        val interpolator = SnapshotInterpolator(tickNanos = 100)
        interpolator.offer(snapshot(sequence = 1, x = 0f, y = 0f, heading = 350.0), nowNanos = 0)
        interpolator.offer(snapshot(sequence = 2, x = 10f, y = 20f, heading = 10.0), nowNanos = 1_000)

        // Act
        val sampled = assertNotNull(interpolator.sample(1_050)).ships.single()

        // Assert
        assertEquals(5f, sampled.position.x)
        assertEquals(10f, sampled.position.y)
        assertEquals(0.0, sampled.heading, 0.0001)
    }

    @Test
    fun `ignores stale sequence`() {
        // Arrange
        val interpolator = SnapshotInterpolator(tickNanos = 100)
        interpolator.offer(snapshot(sequence = 2, x = 10f), nowNanos = 0)

        // Act
        interpolator.offer(snapshot(sequence = 1, x = 99f), nowNanos = 10)
        val sampled = interpolator.sample(200)

        // Assert
        assertEquals(2, sampled?.sequence)
        assertEquals(10f, sampled?.ships?.single()?.position?.x)
    }

    @Test
    fun `system switch atomically drops previous scene`() {
        // Arrange
        val interpolator = SnapshotInterpolator()
        interpolator.offer(snapshot(sequence = 1, systemId = "sol", x = 1f), nowNanos = 0)
        val newScene = snapshot(sequence = 1, systemId = "alpha", x = 50f)

        // Act
        interpolator.offer(newScene, nowNanos = 10)
        val sampled = interpolator.sample(20)

        // Assert
        assertEquals(newScene, sampled)
        assertEquals(listOf("alpha"), sampled?.ships?.map { it.id })
    }

    @Test
    fun `interpolates bodies by id and shows new bodies immediately`() {
        // Arrange
        val interpolator = SnapshotInterpolator(tickNanos = 100)
        val first = snapshot(sequence = 1).copy(
            bodies = listOf(body("planet", 0f, 0f)),
        )
        val second = snapshot(sequence = 2).copy(
            bodies = listOf(body("planet", 10f, 20f), body("station", 30f, 40f)),
        )
        interpolator.offer(first, nowNanos = 0)
        interpolator.offer(second, nowNanos = 100)

        // Act
        val sampled = assertNotNull(interpolator.sample(150))

        // Assert
        assertEquals(RenderPoint(5f, 10f), sampled.bodies[0].position)
        assertEquals(RenderPoint(30f, 40f), sampled.bodies[1].position)
    }

    private fun snapshot(
        sequence: Long,
        systemId: String = "sol",
        x: Float = 0f,
        y: Float = 0f,
        heading: Double = 0.0,
    ) = RenderSnapshot(
        sequence = sequence,
        tick = sequence,
        systemId = systemId,
        worldPhase = RenderWorldPhase.PLANNING,
        ships = listOf(
            RenderShip(
                systemId, true, RenderPoint(x, y), heading, 0.0,
                100, 100, 0, 0, "scout", emptyList(),
            ),
        ),
        bodies = emptyList(),
    )

    private fun body(id: String, x: Float, y: Float) = RenderBody(
        id = id,
        kind = RenderBodyKind.PLANET,
        position = RenderPoint(x, y),
        radius = 5f,
        modelId = "rocky",
    )
}
