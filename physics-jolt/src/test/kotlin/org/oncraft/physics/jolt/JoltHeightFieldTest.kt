package org.oncraft.physics.jolt

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class JoltHeightFieldTest {

    @Test
    fun `height field samples map row-major z rows and apply offset and scale`() {
        assumeJoltAvailable()

        val sampleCount = 4
        val heights = FloatArray(sampleCount * sampleCount) { index ->
            val x = index % sampleCount
            val z = index / sampleCount
            (z * 10 + x).toFloat()
        }
        val shape = JoltShape.HeightField(
            sampleCount = sampleCount,
            heights = heights,
            scale = Vec3(1f, 0.5f, 1f),
            offset = Vec3(-1.5f, 5f, -1.5f),
        )

        JoltPhysicsWorld(JoltPhysicsConfig(gravity = Vec3.ZERO)).use { world ->
            val ground = world.createBody(
                JoltBodyDef(
                    shape = shape,
                    type = JoltBodyType.STATIC,
                    filter = CollisionFilter3(layer = 2),
                ),
            )

            for (zIndex in 0 until sampleCount) {
                for (xIndex in 0 until sampleCount) {
                    val worldX = -1.5f + xIndex
                    val worldZ = -1.5f + zIndex
                    val expectedY = 5f + 0.5f * (zIndex * 10 + xIndex)
                    val hit = assertNotNull(
                        world.raycast(
                            origin = Vec3(worldX, 100f, worldZ),
                            direction = Vec3(0f, -1f, 0f),
                            maxDistance = 200f,
                            layerMask = 1 shl 2,
                        ),
                        "expected height field hit at sample ($xIndex, $zIndex)",
                    )
                    assertEquals(ground, hit.body)
                    assertEquals(worldX, hit.point.x, 1e-3f)
                    assertEquals(worldZ, hit.point.z, 1e-3f)
                    assertEquals(expectedY, hit.point.y, 1e-3f)
                    assertTrue(hit.normal.y > 0f)
                }
            }

            // Outside the field there is no collision.
            assertEquals(
                null,
                world.raycast(
                    origin = Vec3(5f, 100f, 0f),
                    direction = Vec3(0f, -1f, 0f),
                    maxDistance = 200f,
                    layerMask = 1 shl 2,
                ),
            )
        }
    }

    @Test
    fun `height field validates sample count dimensions and scale`() {
        kotlin.test.assertFailsWith<IllegalArgumentException> {
            JoltShape.HeightField(sampleCount = 3, heights = FloatArray(9))
        }
        kotlin.test.assertFailsWith<IllegalArgumentException> {
            JoltShape.HeightField(sampleCount = 4, heights = FloatArray(15))
        }
        kotlin.test.assertFailsWith<IllegalArgumentException> {
            JoltShape.HeightField(
                sampleCount = 4,
                heights = FloatArray(16),
                scale = Vec3(1f, 0f, 1f),
            )
        }
        kotlin.test.assertFailsWith<IllegalArgumentException> {
            JoltShape.HeightField(
                sampleCount = 4,
                heights = FloatArray(16) { if (it == 0) Float.NaN else 0f },
            )
        }
    }
}

