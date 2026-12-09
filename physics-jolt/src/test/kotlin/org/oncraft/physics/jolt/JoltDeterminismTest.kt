package org.oncraft.physics.jolt

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JoltDeterminismTest {

    @Test
    fun `two worlds with identical creation order produce identical transforms for 120 steps`() {
        assumeJoltAvailable()

        val first = runScenario()
        val second = runScenario()

        assertEquals(120L, first.tickCount)
        assertEquals(120L, second.tickCount)
        assertEquals(first.transforms, second.transforms)
        first.transforms.values.forEach { transform ->
            assertTrue(transform.position.x.isFinite())
            assertTrue(transform.position.y.isFinite())
            assertTrue(transform.position.z.isFinite())
        }
    }

    private fun runScenario(): ScenarioResult {
        val world = JoltPhysicsWorld(
            JoltPhysicsConfig(
                gravity = Vec3(0f, -9.81f, 0f),
                fixedStepSeconds = 1f / 60f,
                maxSubSteps = 1,
                maxBodies = 64,
                maxBodyPairs = 256,
                maxContactConstraints = 512,
            ),
        )
        world.use {
            val floor = world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Plane(),
                    type = JoltBodyType.STATIC,
                    material = PhysicsMaterial3(friction = 0.6f, restitution = 0.1f),
                ),
            )
            val wall = world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Box(Vec3(0.25f, 2f, 2f)),
                    type = JoltBodyType.STATIC,
                    transform = PhysicsTransform3(Vec3(4f, 2f, 0f)),
                ),
            )
            val box = world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Box(Vec3(0.5f, 0.5f, 0.5f)),
                    transform = PhysicsTransform3(Vec3(-0.5f, 2f, 0f)),
                    material = PhysicsMaterial3(friction = 0.4f, restitution = 0.2f),
                    linearDamping = 0.01f,
                    angularDamping = 0.01f,
                ),
            )
            val sphere = world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Sphere(0.4f),
                    transform = PhysicsTransform3(Vec3(0.5f, 4f, 0.25f)),
                    material = PhysicsMaterial3(friction = 0.3f, restitution = 0.35f),
                ),
            )
            val capsule = world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Capsule(0.3f, 0.5f),
                    transform = PhysicsTransform3(Vec3(-0.75f, 3f, 0.5f)),
                ),
            )
            val hull = world.createBody(
                JoltBodyDef(
                    shape = JoltShape.ConvexHull(
                        listOf(
                            Vec3(-0.4f, -0.4f, -0.4f),
                            Vec3(0.4f, -0.4f, -0.4f),
                            Vec3(0.4f, 0.4f, -0.4f),
                            Vec3(-0.4f, 0.4f, -0.4f),
                            Vec3(-0.4f, -0.4f, 0.4f),
                            Vec3(0.4f, -0.4f, 0.4f),
                            Vec3(0.4f, 0.4f, 0.4f),
                            Vec3(-0.4f, 0.4f, 0.4f),
                        ),
                    ),
                    transform = PhysicsTransform3(Vec3(0.75f, 5f, -0.25f)),
                ),
            )
            val ids = listOf(floor, wall, box, sphere, capsule, hull)

            repeat(120) { index ->
                if (index == 10) {
                    world.applyImpulse(box, Vec3(2f, 3f, 0.5f), Vec3(-0.5f, 2.1f, 0f))
                    world.applyImpulse(sphere, Vec3(-1f, 2f, 1f))
                }
                if (index == 50) {
                    world.applyForce(hull, Vec3(1f, 0f, 0.5f))
                }
                world.stepFixed()
            }

            return ScenarioResult(
                tickCount = world.tickCount,
                transforms = ids.associateWith(world::transform),
            )
        }
    }

    private data class ScenarioResult(
        val tickCount: Long,
        val transforms: Map<BodyId, PhysicsTransform3>,
    )
}
