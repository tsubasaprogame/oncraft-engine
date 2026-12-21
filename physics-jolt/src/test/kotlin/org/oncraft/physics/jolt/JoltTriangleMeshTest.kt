package org.oncraft.physics.jolt

import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class JoltTriangleMeshTest {

    private fun quadAtY(y: Float, upFacing: Boolean): JoltShape.TriangleMesh {
        val vertices = floatArrayOf(
            -10f, y, -10f,
            10f, y, -10f,
            10f, y, 10f,
            -10f, y, 10f,
        )
        val indices = if (upFacing) {
            intArrayOf(0, 2, 1, 0, 3, 2)
        } else {
            intArrayOf(0, 1, 2, 0, 2, 3)
        }
        return JoltShape.TriangleMesh(vertices, indices)
    }

    @Test
    fun `triangle mesh collides with rays and falling spheres`() {
        assumeJoltAvailable()

        JoltPhysicsWorld().use { world ->
            val ground = world.createBody(
                JoltBodyDef(
                    shape = quadAtY(2f, upFacing = true),
                    type = JoltBodyType.STATIC,
                    filter = CollisionFilter3(layer = 1, mask = 1 shl 2),
                ),
            )
            val sphere = world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Sphere(0.5f),
                    transform = PhysicsTransform3(Vec3(0f, 4f, 0f)),
                    filter = CollisionFilter3(layer = 2, mask = 1 shl 1),
                ),
            )

            val hit = assertNotNull(
                world.raycast(
                    origin = Vec3(1f, 20f, -1f),
                    direction = Vec3(0f, -1f, 0f),
                    maxDistance = 100f,
                    layerMask = 1 shl 1,
                ),
            )
            assertTrue(hit.body == ground)
            assertEqualsFloat(2f, hit.point.y, 1e-3f)
            assertTrue(hit.normal.y > 0.9f)

            repeat(180) { world.stepFixed() }
            val restingY = world.transform(sphere).position.y
            assertEqualsFloat(2.5f, restingY, 0.15f)
        }
    }

    @Test
    fun `triangle mesh ignores back faces so callers wind toward the drivable side`() {
        assumeJoltAvailable()

        JoltPhysicsWorld().use { world ->
            world.createBody(
                JoltBodyDef(
                    shape = quadAtY(2f, upFacing = false),
                    type = JoltBodyType.STATIC,
                    filter = CollisionFilter3(layer = 1, mask = 1 shl 2),
                ),
            )
            val sphere = world.createBody(
                JoltBodyDef(
                    shape = JoltShape.Sphere(0.5f),
                    transform = PhysicsTransform3(Vec3(0f, 4f, 0f)),
                    filter = CollisionFilter3(layer = 2, mask = 1 shl 1),
                ),
            )

            repeat(180) { world.stepFixed() }
            val y = world.transform(sphere).position.y
            assertTrue(y < 0f, "down-facing triangle should not block the sphere, got y=$y")
        }
    }

    @Test
    fun `triangle mesh validates vertex and index arrays`() {
        assertFailsWith<IllegalArgumentException> {
            JoltShape.TriangleMesh(FloatArray(6), intArrayOf(0, 1, 2))
        }
        assertFailsWith<IllegalArgumentException> {
            JoltShape.TriangleMesh(FloatArray(9), intArrayOf(0, 1))
        }
        assertFailsWith<IllegalArgumentException> {
            JoltShape.TriangleMesh(floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f), intArrayOf(0, 1, 3))
        }
        assertFailsWith<IllegalArgumentException> {
            JoltShape.TriangleMesh(
                floatArrayOf(0f, Float.NaN, 0f, 1f, 0f, 0f, 0f, 0f, 1f),
                intArrayOf(0, 1, 2),
            )
        }
    }

    private fun assertEqualsFloat(expected: Float, actual: Float, tolerance: Float) {
        assertTrue(
            kotlin.math.abs(expected - actual) <= tolerance,
            "expected $expected ± $tolerance but was $actual",
        )
    }
}
