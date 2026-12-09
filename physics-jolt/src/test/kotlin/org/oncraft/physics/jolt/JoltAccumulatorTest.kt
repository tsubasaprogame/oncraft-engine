package org.oncraft.physics.jolt

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class JoltAccumulatorTest {

    @Test
    fun `irregular frame deltas produce a stable tick count`() {
        assumeJoltAvailable()

        val deltas = floatArrayOf(
            0.013f, 0.027f, 0.041f, 0.005f, 0.09f, 0.034f, 0.1f, 0.07f, 0.08f,
        )
        val reordered = floatArrayOf(
            0.1f, 0.08f, 0.09f, 0.07f, 0.041f, 0.034f, 0.027f, 0.013f, 0.005f,
        )

        val first = JoltPhysicsWorld(emptyConfig()).use { world ->
            deltas.forEach { delta -> world.step(delta) }
            world.tickCount
        }
        val second = JoltPhysicsWorld(emptyConfig()).use { world ->
            reordered.forEach { delta -> world.step(delta) }
            world.tickCount
        }

        assertEquals(27L, first)
        assertEquals(first, second)
    }

    @Test
    fun `alpha reports leftover time inside one fixed step`() {
        assumeJoltAvailable()

        JoltPhysicsWorld(emptyConfig()).use { world ->
            val alpha = world.step(0.01f)
            assertEquals(0L, world.tickCount)
            assertEquals(0.6f, alpha, 1e-4f)
        }
    }

    @Test
    fun `maxSubSteps clamps a long frame instead of spiralling`() {
        assumeJoltAvailable()

        JoltPhysicsWorld(
            emptyConfig().copy(maxSubSteps = 4),
        ).use { world ->
            val alpha = world.step(1f)
            assertEquals(4L, world.tickCount)
            assertTrue(alpha in 0f..1f)
        }
    }

    @Test
    fun `delta time is validated`() {
        assumeJoltAvailable()

        JoltPhysicsWorld(emptyConfig()).use { world ->
            assertFailsWith<IllegalArgumentException> { world.step(-0.01f) }
            assertFailsWith<IllegalArgumentException> { world.step(Float.NaN) }
        }
    }

    private fun emptyConfig(): JoltPhysicsConfig = JoltPhysicsConfig(
        gravity = Vec3.ZERO,
        fixedStepSeconds = 1f / 60f,
        maxSubSteps = 8,
        maxBodies = 8,
        maxBodyPairs = 32,
        maxContactConstraints = 32,
        maxCollisionFilterSlots = 4,
    )
}
