package org.oncraft.physics.jolt

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class JoltConstraintTest {

    @Test
    fun `fixed constraint creation and removal use a stable handle`() {
        assumeJoltAvailable()

        JoltPhysicsWorld(noGravityConfig()).use { world ->
            val first = world.createBody(
                JoltBodyDef(shape = JoltShape.Box(Vec3(0.5f, 0.5f, 0.5f))),
            )
            val second = world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Box(Vec3(0.5f, 0.5f, 0.5f)),
                    transform = PhysicsTransform3(Vec3(2f, 0f, 0f)),
                ),
            )

            val constraint = world.createFixedConstraint(first, second)
            assertEquals(1, world.constraintCount)
            assertTrue(world.isConstraintAlive(constraint))
            assertEquals(first to second, world.constraintBodies(constraint))

            repeat(5) { world.stepFixed() }
            assertTrue(world.isConstraintAlive(constraint))

            world.removeConstraint(constraint)
            assertEquals(0, world.constraintCount)
            assertFalse(world.isConstraintAlive(constraint))
            assertFailsWith<IllegalStateException> { world.removeConstraint(constraint) }
        }
    }

    @Test
    fun `destroying a body removes its constraints before the native body`() {
        assumeJoltAvailable()

        JoltPhysicsWorld(noGravityConfig()).use { world ->
            val first = world.createBody(JoltBodyDef(shape = JoltShape.Sphere(0.4f)))
            val second = world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Sphere(0.4f),
                    transform = PhysicsTransform3(Vec3(1.5f, 0f, 0f)),
                ),
            )
            val constraint = world.createFixedConstraint(first, second)
            assertTrue(world.isConstraintAlive(constraint))

            world.destroyBody(second)
            assertEquals(0, world.constraintCount)
            assertFalse(world.isConstraintAlive(constraint))
            assertEquals(1, world.bodyCount)
            world.destroyBody(first)
        }
    }

    @Test
    fun `closing a world with live constraints is clean`() {
        assumeJoltAvailable()

        val world = JoltPhysicsWorld(noGravityConfig())
        val first = world.createBody(JoltBodyDef(shape = JoltShape.Sphere(0.4f)))
        val second = world.createBody(
            JoltBodyDef(
                shape = JoltShape.Sphere(0.4f),
                transform = PhysicsTransform3(Vec3(1.5f, 0f, 0f)),
            ),
        )
        world.createFixedConstraint(first, second, Vec3(0.75f, 0f, 0f))
        world.close()
        assertTrue(world.isClosed)
        assertEquals(0, world.bodyCount)
    }

    @Test
    fun `constraint validation rejects bad body pairs`() {
        assumeJoltAvailable()

        JoltPhysicsWorld(noGravityConfig()).use { world ->
            val dynamic = world.createBody(JoltBodyDef(shape = JoltShape.Sphere(0.4f)))
            val staticBody = world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Box(Vec3(2f, 0.5f, 2f)),
                    type = JoltBodyType.STATIC,
                    transform = PhysicsTransform3(Vec3(0f, -1f, 0f)),
                ),
            )
            val otherStatic = world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Box(Vec3(2f, 0.5f, 2f)),
                    type = JoltBodyType.STATIC,
                    transform = PhysicsTransform3(Vec3(0f, -3f, 0f)),
                ),
            )

            assertFailsWith<IllegalArgumentException> {
                world.createFixedConstraint(dynamic, dynamic)
            }
            assertFailsWith<IllegalArgumentException> {
                world.createFixedConstraint(staticBody, otherStatic)
            }

            val constraint = world.createFixedConstraint(staticBody, dynamic)
            assertEquals(1, world.constraintCount)
            world.removeConstraint(constraint)
        }
    }

    @Test
    fun `contact begin events carry a plausible relative speed`() {
        assumeJoltAvailable()

        JoltPhysicsWorld(
            JoltPhysicsConfig(
                gravity = Vec3(0f, -9.81f, 0f),
                maxBodies = 16,
                maxBodyPairs = 64,
                maxContactConstraints = 64,
                maxCollisionFilterSlots = 8,
            ),
        ).use { world ->
            world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Box(Vec3(5f, 0.5f, 5f)),
                    type = JoltBodyType.STATIC,
                    transform = PhysicsTransform3(Vec3(0f, -0.5f, 0f)),
                ),
            )
            val ball = world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Sphere(0.5f),
                    transform = PhysicsTransform3(Vec3(0f, 2f, 0f)),
                ),
            )

            var impact: JoltContactEvent? = null
            for (step in 0 until 120) {
                world.stepFixed()
                val events = world.drainContactEvents()
                impact = events.firstOrNull { event ->
                    event.type == JoltContactType.BEGIN &&
                        (event.first == ball || event.second == ball)
                }
                if (impact != null) break
            }
            assertNotNull(impact)
            val speed = impact.relativeSpeed
            assertNotNull(speed)
            // Falling from 2 m onto a floor whose top is at y = 0: about 6.3 m/s minus the
            // sphere radius means a few m/s. Keep a generous plausibility window.
            assertTrue(speed in 1f..20f, "unexpected contact speed: $speed")

            world.destroyBody(ball)
            val ends = world.drainContactEvents().filter { it.type == JoltContactType.END }
            assertTrue(ends.isNotEmpty())
            assertTrue(ends.all { it.relativeSpeed == null })
        }
    }

    private fun noGravityConfig(): JoltPhysicsConfig = JoltPhysicsConfig(
        gravity = Vec3.ZERO,
        maxBodies = 16,
        maxBodyPairs = 64,
        maxContactConstraints = 64,
        maxCollisionFilterSlots = 8,
    )
}
