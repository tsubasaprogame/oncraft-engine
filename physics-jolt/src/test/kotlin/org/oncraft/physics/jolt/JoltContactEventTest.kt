package org.oncraft.physics.jolt

import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

class JoltContactEventTest {

    @Test
    fun `dynamic body contacts produce begin and end events`() {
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
            val floor = world.createBody(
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

            repeat(60) { world.stepFixed() }
            val begins = world.drainContactEvents().filter { it.type == JoltContactType.BEGIN }
            assertTrue(
                begins.any { it.matches(floor, ball) },
                "expected a begin event between floor and ball, got $begins",
            )

            world.destroyBody(ball)
            val ends = world.drainContactEvents().filter { it.type == JoltContactType.END }
            assertTrue(
                ends.any { it.matches(floor, ball) },
                "expected an end event when the ball was destroyed, got $ends",
            )
        }
    }

    private fun JoltContactEvent.matches(first: BodyId, second: BodyId): Boolean =
        (this.first == first && this.second == second) ||
            (this.first == second && this.second == first)
}
