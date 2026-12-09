package org.oncraft.physics.jolt

import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

class JoltCcdTest {

    @Test
    fun `linear-cast CCD stops a fast sphere at a thin wall`() {
        assumeJoltAvailable()

        val withoutCcd = runFastSphere(ccd = false)
        val withCcd = runFastSphere(ccd = true)

        assertTrue(
            withoutCcd > 7f,
            "without CCD the sphere should tunnel through the wall, x=$withoutCcd",
        )
        assertTrue(
            withCcd in 4.5f..5.0f,
            "with CCD the sphere should stop in front of the wall, x=$withCcd",
        )
    }

    private fun runFastSphere(ccd: Boolean): Float {
        JoltPhysicsWorld(
            JoltPhysicsConfig(
                gravity = Vec3.ZERO,
                fixedStepSeconds = 1f / 60f,
                maxSubSteps = 1,
                maxBodies = 16,
                maxBodyPairs = 64,
                maxContactConstraints = 64,
                maxCollisionFilterSlots = 8,
            ),
        ).use { world ->
            world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Box(Vec3(0.05f, 5f, 5f)),
                    type = JoltBodyType.STATIC,
                    transform = PhysicsTransform3(Vec3(5f, 0f, 0f)),
                ),
            )
            val ball = world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Sphere(0.1f),
                    transform = PhysicsTransform3(Vec3(0f, 0f, 0f)),
                    ccd = ccd,
                ),
            )
            world.setLinearVelocity(ball, Vec3(1000f, 0f, 0f))
            world.stepFixed()
            return world.transform(ball).position.x
        }
    }
}
