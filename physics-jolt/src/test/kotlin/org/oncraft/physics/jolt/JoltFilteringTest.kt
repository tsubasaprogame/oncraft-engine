package org.oncraft.physics.jolt

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JoltFilteringTest {

    @Test
    fun `mismatched masks let a body fall through a static floor`() {
        assumeJoltAvailable()

        JoltPhysicsWorld(GRAVITY).use { world ->
            world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Box(Vec3(5f, 0.5f, 5f)),
                    type = JoltBodyType.STATIC,
                    transform = PhysicsTransform3(Vec3(0f, -0.5f, 0f)),
                    filter = CollisionFilter3(layer = 1, mask = 1 shl 1),
                ),
            )
            val ball = world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Sphere(0.5f),
                    transform = PhysicsTransform3(Vec3(0f, 2f, 0f)),
                    filter = CollisionFilter3(layer = 2, mask = 1 shl 2),
                ),
            )

            repeat(120) { world.stepFixed() }

            assertTrue(world.transform(ball).position.y < 0f)
        }
    }

    @Test
    fun `matching masks stop a body on the floor`() {
        assumeJoltAvailable()

        JoltPhysicsWorld(GRAVITY).use { world ->
            world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Box(Vec3(5f, 0.5f, 5f)),
                    type = JoltBodyType.STATIC,
                    transform = PhysicsTransform3(Vec3(0f, -0.5f, 0f)),
                    filter = CollisionFilter3(layer = 1, mask = 1 shl 2),
                ),
            )
            val ball = world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Sphere(0.5f),
                    transform = PhysicsTransform3(Vec3(0f, 2f, 0f)),
                    filter = CollisionFilter3(layer = 2, mask = 1 shl 1),
                ),
            )

            repeat(180) { world.stepFixed() }

            val position = world.transform(ball).position
            assertTrue(position.y > 0.3f, "ball should rest on the floor, was $position")
            assertTrue(position.y < 0.7f, "ball should not sink into the floor, was $position")
        }
    }

    @Test
    fun `more distinct filters than slots are rejected clearly`() {
        assumeJoltAvailable()

        JoltPhysicsWorld(GRAVITY.copy(maxCollisionFilterSlots = 1)).use { world ->
            world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Sphere(0.5f),
                    filter = CollisionFilter3(layer = 0, mask = 1),
                ),
            )
            val error = kotlin.runCatching {
                world.createBody(
                    JoltBodyDef(
                        shape = JoltShape.Sphere(0.5f),
                        filter = CollisionFilter3(layer = 1, mask = 2),
                    ),
                )
            }.exceptionOrNull()
            assertTrue(error is IllegalStateException)
        }
    }

    private companion object {
        val GRAVITY = JoltPhysicsConfig(
            gravity = Vec3(0f, -9.81f, 0f),
            maxBodies = 16,
            maxBodyPairs = 64,
            maxContactConstraints = 64,
            maxCollisionFilterSlots = 8,
        )
    }
}
