package org.oncraft.physics.jolt

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JoltRaycastTest {

    @Test
    fun `raycast returns the closest hit point normal distance and body`() {
        assumeJoltAvailable()

        JoltPhysicsWorld(ZERO_GRAVITY).use { world ->
            val box = world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Box(Vec3(1f, 1f, 1f)),
                    type = JoltBodyType.STATIC,
                    filter = CollisionFilter3(layer = 2),
                ),
            )

            val hit = assertNotNull(
                world.raycast(
                    origin = Vec3(0f, 5f, 0f),
                    direction = Vec3(0f, -1f, 0f),
                    maxDistance = 10f,
                ),
            )
            assertEquals(box, hit.body)
            assertEquals(4f, hit.distance, 1e-4f)
            assertEquals(1f, hit.point.y, 1e-4f)
            assertEquals(0f, hit.point.x, 1e-4f)
            assertTrue(hit.normal.y > 0.9f)
        }
    }

    @Test
    fun `raycast honours the layer mask`() {
        assumeJoltAvailable()

        JoltPhysicsWorld(ZERO_GRAVITY).use { world ->
            val body = world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Sphere(1f),
                    type = JoltBodyType.STATIC,
                    transform = PhysicsTransform3(Vec3(0f, 0f, 0f)),
                    filter = CollisionFilter3(layer = 2),
                ),
            )

            assertNull(
                world.raycast(Vec3(0f, 5f, 0f), Vec3(0f, -1f, 0f), 10f, layerMask = 1 shl 1),
            )
            val hit = assertNotNull(
                world.raycast(Vec3(0f, 5f, 0f), Vec3(0f, -1f, 0f), 10f, layerMask = 1 shl 2),
            )
            assertEquals(body, hit.body)
        }
    }

    @Test
    fun `raycast misses beyond max distance and rejects a zero direction`() {
        assumeJoltAvailable()

        JoltPhysicsWorld(ZERO_GRAVITY).use { world ->
            world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Box(Vec3(1f, 1f, 1f)),
                    type = JoltBodyType.STATIC,
                ),
            )

            assertNull(
                world.raycast(Vec3(0f, 5f, 0f), Vec3(0f, -1f, 0f), 3.9f),
            )
            assertFailsWith<IllegalArgumentException> {
                world.raycast(Vec3(0f, 5f, 0f), Vec3.ZERO, 10f)
            }
        }
    }

    @Test
    fun `raycast against a plane returns the ground normal`() {
        assumeJoltAvailable()

        JoltPhysicsWorld(ZERO_GRAVITY).use { world ->
            val ground = world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Plane(),
                    type = JoltBodyType.STATIC,
                ),
            )

            val hit = assertNotNull(
                world.raycast(Vec3(0f, 5f, 0f), Vec3(0f, -1f, 0f), 10f),
            )
            assertEquals(ground, hit.body)
            assertEquals(5f, hit.distance, 1e-4f)
            assertEquals(1f, hit.normal.y, 1e-3f)
        }
    }

    @Test
    fun `raycast returns the nearest of two bodies`() {
        assumeJoltAvailable()

        JoltPhysicsWorld(ZERO_GRAVITY).use { world ->
            val near = world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Box(Vec3(0.5f, 0.5f, 0.5f)),
                    type = JoltBodyType.STATIC,
                    transform = PhysicsTransform3(Vec3(0f, 0f, 0f)),
                ),
            )
            world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Box(Vec3(0.5f, 0.5f, 0.5f)),
                    type = JoltBodyType.STATIC,
                    transform = PhysicsTransform3(Vec3(3f, 0f, 0f)),
                ),
            )

            val hit = assertNotNull(
                world.raycast(Vec3(-5f, 0f, 0f), Vec3(1f, 0f, 0f), 10f),
            )
            assertEquals(near, hit.body)
            assertEquals(4.5f, hit.distance, 1e-4f)
        }
    }

    private companion object {
        val ZERO_GRAVITY = JoltPhysicsConfig(
            gravity = Vec3.ZERO,
            maxBodies = 16,
            maxBodyPairs = 64,
            maxContactConstraints = 64,
            maxCollisionFilterSlots = 8,
        )
    }
}
