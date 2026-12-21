package org.oncraft.physics.jolt

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JoltTerrainTrackTest {

    @Test
    fun `terrain track builds a height field ground and omits arena walls`() {
        assumeJoltAvailable()

        val terrain = JoltShape.HeightField(
            sampleCount = 4,
            heights = FloatArray(16) { 2.5f },
            scale = Vec3(10f, 1f, 10f),
            offset = Vec3(-15f, 0f, -15f),
        )
        val track = RaceTrack(
            name = "terrain-test",
            startPose = PhysicsTransform3(Vec3(0f, 3.65f, 0f)),
            terrain = terrain,
            checkpoints = emptyList(),
        )

        JoltPhysicsWorld(testWorldConfig()).use { world ->
            val instance = track.build(world)
            assertEquals(1, instance.bodies.size)
            assertTrue(instance.walls.isEmpty())
            val hit = world.raycast(
                origin = Vec3(0f, 20f, 0f),
                direction = Vec3(0f, -1f, 0f),
                maxDistance = 50f,
                layerMask = RaceCollisionLayers.DRIVABLE_MASK,
            )
            assertTrue(hit != null)
            assertEquals(instance.ground, hit!!.body)
            assertEquals(2.5f, hit.point.y, 1e-3f)
        }
    }

    @Test
    fun `vehicle rests on an elevated terrain height field`() {
        assumeJoltAvailable()

        // Jolt local grid spans x/z = -15..15 m at a constant elevation of 3.5 m.
        val terrain = JoltShape.HeightField(
            sampleCount = 4,
            heights = FloatArray(16) { 3.5f },
            scale = Vec3(10f, 1f, 10f),
            offset = Vec3(-15f, 0f, -15f),
        )
        val track = RaceTrack(
            name = "elevated-terrain",
            startPose = PhysicsTransform3(Vec3(0f, 3.5f + 1.15f, 0f)),
            terrain = terrain,
            checkpoints = emptyList(),
        )

        RaceSimulation(track = track, physicsConfig = testWorldConfig()).use { simulation ->
            repeat(180) { simulation.step(1f / 60f) }
            val y = simulation.snapshot().carTransform.position.y
            assertTrue(
                y > 3.5f + 0.5f,
                "car should rest on terrain around y=4.65, got $y",
            )
            assertTrue(simulation.groundContact() != null)
        }
    }

    private fun testWorldConfig(): JoltPhysicsConfig = JoltPhysicsConfig(
        maxBodies = 64,
        maxBodyPairs = 256,
        maxContactConstraints = 256,
        maxCollisionFilterSlots = 8,
    )
}
