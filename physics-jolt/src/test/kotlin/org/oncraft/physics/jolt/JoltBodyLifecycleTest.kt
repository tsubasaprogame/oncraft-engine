package org.oncraft.physics.jolt

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class JoltBodyLifecycleTest {

    @Test
    fun `body transforms velocities impulses and forces round-trip`() {
        assumeJoltAvailable()

        JoltPhysicsWorld(zeroGravityConfig()).use { world ->
            val body = world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Box(Vec3(0.5f, 0.5f, 0.5f)),
                    transform = PhysicsTransform3(Vec3(1f, 2f, 3f)),
                ),
            )

            val moved = PhysicsTransform3(Vec3(2f, 3f, 4f), Quat(0f, 0.38268343f, 0f, 0.9238795f))
            world.setTransform(body, moved)
            val afterMove = world.transform(body)
            assertEquals(2f, afterMove.position.x, 1e-5f)
            assertEquals(3f, afterMove.position.y, 1e-5f)
            assertEquals(4f, afterMove.position.z, 1e-5f)
            assertEquals(moved.rotation.y, afterMove.rotation.y, 1e-5f)

            world.setLinearVelocity(body, Vec3(1f, 0f, 0f))
            assertEquals(1f, world.linearVelocity(body).x, 1e-5f)
            world.setAngularVelocity(body, Vec3(0f, 2f, 0f))
            assertEquals(2f, world.angularVelocity(body).y, 1e-5f)

            val speedBeforeImpulse = world.linearVelocity(body).x
            world.applyImpulse(body, Vec3(50f, 0f, 0f))
            assertTrue(world.linearVelocity(body).x > speedBeforeImpulse)

            world.setLinearVelocity(body, Vec3.ZERO)
            world.applyForce(body, Vec3(0f, 100f, 0f))
            world.stepFixed()
            assertTrue(world.linearVelocity(body).y > 0f)

            world.sleep(body)
            assertFalse(world.isActive(body))
            world.activate(body)
            assertTrue(world.isActive(body))
        }
    }

    @Test
    fun `destroyed handles are stale even after the slot is reused`() {
        assumeJoltAvailable()

        JoltPhysicsWorld(zeroGravityConfig()).use { world ->
            val first = world.createBody(
                JoltBodyDef(shape = JoltShape.Sphere(0.5f)),
            )
            assertEquals(1, world.bodyCount)
            world.destroyBody(first)
            assertEquals(0, world.bodyCount)
            assertFalse(world.isAlive(first))

            assertFailsWith<IllegalStateException> { world.transform(first) }
            assertFailsWith<IllegalStateException> { world.destroyBody(first) }

            val second = world.createBody(
                JoltBodyDef(shape = JoltShape.Sphere(0.5f)),
            )
            assertEquals(first.index, second.index)
            assertNotEquals(first.generation, second.generation)
            assertFalse(world.isAlive(first))
            assertTrue(world.isAlive(second))
            world.transform(second)
        }
    }

    @Test
    fun `close is idempotent and use after close is rejected`() {
        assumeJoltAvailable()

        val world = JoltPhysicsWorld(zeroGravityConfig())
        world.createBody(JoltBodyDef(shape = JoltShape.Sphere(0.25f)))
        world.close()
        world.close()
        assertTrue(world.isClosed)
        assertEquals(0, world.bodyCount)

        assertFailsWith<IllegalStateException> { world.stepFixed() }
        assertFailsWith<IllegalStateException> {
            world.createBody(JoltBodyDef(shape = JoltShape.Sphere(0.25f)))
        }
        assertFailsWith<IllegalStateException> { world.raycast(Vec3.ZERO, Vec3.UNIT_Y, 1f) }
    }

    private fun zeroGravityConfig(): JoltPhysicsConfig = JoltPhysicsConfig(
        gravity = Vec3.ZERO,
        maxBodies = 16,
        maxBodyPairs = 64,
        maxContactConstraints = 64,
        maxCollisionFilterSlots = 8,
    )
}
