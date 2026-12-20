package org.oncraft.race.demo

import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.physics.jolt.JoltShape
import org.oncraft.physics.jolt.PhysicsTransform3
import org.oncraft.physics.jolt.Quat
import org.oncraft.physics.jolt.RaceCheckpoint
import org.oncraft.physics.jolt.RaceCheckpointTrigger
import org.oncraft.physics.jolt.RaceSnapshot
import org.oncraft.physics.jolt.RaceTrack
import org.oncraft.physics.jolt.Vec3
import org.oncraft.render.api.RenderCameraMode
import org.oncraft.render.api.RenderSnapshot

class RaceTerrainCameraTest {

    @Test
    fun `flat height-field track keeps base chase camera`() {
        val heights = FloatArray(16) { 10f }
        val track = syntheticTrack(heights = heights, startY = 10.7f)
        val snapshot = sceneSnapshot(track, Quat(0f, 0f, 0f, 1f))

        val camera = assertNotNull(snapshot.camera)
        assertEquals(RenderCameraMode.CHASE, camera.mode)
        assertEquals(RaceScene.CAR_ID, camera.targetId)
        assertEquals(RaceScene.CHASE_CAMERA.distance, camera.distance)
        assertEquals(RaceScene.CHASE_CAMERA.height, camera.height)
    }

    @Test
    fun `height behind the car raises the chase eye above the sightline terrain`() {
        // Rows grow with +Z: row 2 (z = 0) is a 30 m ridge, rows 0/1 are 10 m and row 3 is 10 m.
        // The car starts on the downhill side at z = 25; the 12 m camera sits uphill at z = 13.
        val heights = FloatArray(16)
        for (row in 0 until 4) {
            for (col in 0 until 4) {
                heights[row * 4 + col] = when (row) {
                    2 -> 30f
                    else -> 10f
                }
            }
        }
        val track = syntheticTrack(heights = heights, startY = 20.7f)
        val terrain = assertNotNull(track.terrain)
        val carGround = assertNotNull(terrain.worldHeightAt(25f, 25f))
        assertEquals(20f, carGround, 1e-4f)

        val snapshot = sceneSnapshot(track, Quat(0f, 0f, 0f, 1f))
        val camera = assertNotNull(snapshot.camera)
        assertEquals(RaceScene.CAR_ID, camera.targetId)
        val distance = assertNotNull(camera.distance)
        val height = assertNotNull(camera.height)
        assertTrue(
            height > assertNotNull(RaceScene.CHASE_CAMERA.height),
            "camera height $height should rise above the base height",
        )
        assertEquals(12.0, distance, 0.0)

        // Every sampled sightline point between car and eye stays above terrain; the eye
        // itself (fraction 1) keeps the full camera-terrain clearance.
        val car = track.startPose.position
        for (step in 1..RaceScene.CAMERA_CLEARANCE_SAMPLES) {
            val fraction = step.toFloat() / RaceScene.CAMERA_CLEARANCE_SAMPLES
            val x = car.x
            val z = car.z - distance.toFloat() * fraction
            val ground = assertNotNull(terrain.worldHeightAt(x, z))
            val sightline = car.y + height.toFloat() * fraction
            val margin = if (step == RaceScene.CAMERA_CLEARANCE_SAMPLES) {
                RaceScene.CAMERA_TERRAIN_CLEARANCE.toFloat()
            } else {
                RaceScene.CAMERA_SIGHTLINE_MARGIN.toFloat()
            }
            assertTrue(
                sightline + 1e-4f >= ground + margin,
                "sightline $sightline at fraction $fraction should clear terrain $ground + $margin",
            )
        }
    }

    @Test
    fun `terrain clearance follows the car yaw so the eye sits behind the chassis`() {
        // Row 2 (z = 0) is a 30 m ridge; the car at z = 25 faces -Z, so the eye sits
        // downhill at z = 37 on the camera's -forward side and no raise is needed.
        val heights = FloatArray(16) { index -> if (index / 4 == 2) 30f else 10f }
        val track = syntheticTrack(heights = heights, startY = 20.7f)
        val terrain = assertNotNull(track.terrain)
        assertEquals(20f, assertNotNull(terrain.worldHeightAt(25f, 25f)), 1e-4f)
        assertEquals(15.2f, assertNotNull(terrain.worldHeightAt(25f, 37f)), 1e-4f)

        // Half-turn about +Y: forward is -Z, so the camera eye moves to z = 25 + 12 = 37.
        val facingBack = Quat(0f, 1f, 0f, 0f)
        val camera = assertNotNull(sceneSnapshot(track, facingBack).camera)
        assertEquals(
            RaceScene.CHASE_CAMERA.height,
            assertNotNull(camera.height),
            "no raise expected with the ridge ahead of the car",
        )

        // Same car facing +Z puts the eye uphill on the ridge side, so the camera rises.
        val facingForward = assertNotNull(sceneSnapshot(track, Quat(0f, 0f, 0f, 1f)).camera)
        val raised = assertNotNull(facingForward.height)
        assertTrue(raised > assertNotNull(RaceScene.CHASE_CAMERA.height))
    }

    private fun sceneSnapshot(track: RaceTrack, rotation: Quat): RenderSnapshot {
        val scene = RaceScene(track = track, skinnedEnabled = false)
        val race = RaceSnapshot(
            tick = 0L,
            carTransform = PhysicsTransform3(track.startPose.position, rotation),
            carVelocity = Vec3(0f, 0f, 0f),
            speed = 0f,
            forwardSpeed = 0f,
            nextCheckpoint = track.orderedCheckpoints.firstOrNull(),
            nextCheckpointIndex = 0,
            checkpointCount = track.orderedCheckpoints.size,
            lapsCompleted = 0,
            lapProgress = 0f,
        )
        return scene.snapshot(sequence = 1L, tick = 0L, race = race)
    }

    private fun syntheticTrack(heights: FloatArray, startY: Float): RaceTrack = RaceTrack(
        name = "camera-test",
        startPose = PhysicsTransform3(
            position = Vec3(25f, startY, 25f),
            rotation = Quat(0f, 0f, 0f, 1f),
        ),
        terrain = JoltShape.HeightField(
            sampleCount = 4,
            heights = heights,
            scale = Vec3(50f, 1f, 50f),
            offset = Vec3(-100f, 0f, -100f),
            bitsPerSample = 16,
        ),
        checkpoints = listOf(
            RaceCheckpoint(
                id = "cp-0",
                position = Vec3(25f, startY, 50f),
                order = 0,
                trigger = RaceCheckpointTrigger.Sphere(6f),
            ),
        ),
    )
}
