package org.oncraft.physics.jolt

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class JoltSleepingTest {

    @Test
    fun `a resting body falls asleep and can be activated again`() {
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
            val box = world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Box(Vec3(0.5f, 0.5f, 0.5f)),
                    transform = PhysicsTransform3(Vec3(0f, 2f, 0f)),
                ),
            )

            repeat(300) { world.stepFixed() }

            assertEquals(false, world.isActive(box))
            assertEquals(0.5f, world.transform(box).position.y, 0.05f)

            world.activate(box)
            assertEquals(true, world.isActive(box))
            world.sleep(box)
            assertEquals(false, world.isActive(box))
        }
    }
}
