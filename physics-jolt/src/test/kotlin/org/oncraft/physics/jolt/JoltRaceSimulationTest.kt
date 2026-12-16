package org.oncraft.physics.jolt

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JoltRaceSimulationTest {

    @Test
    fun `collision layers separate ground walls and car`() {
        assertTrue(RaceCollisionLayers.CAR_FILTER.collidesWith(RaceCollisionLayers.GROUND_FILTER))
        assertTrue(RaceCollisionLayers.CAR_FILTER.collidesWith(RaceCollisionLayers.OBSTACLE_FILTER))
        assertFalse(
            RaceCollisionLayers.CAR_FILTER.collidesWith(RaceCollisionLayers.CAR_FILTER),
            "car must not collide with itself or another car",
        )
    }

    @Test
    fun `track build creates ground walls and obstacles`() {
        assumeJoltAvailable()

        val track = RaceTrack(
            obstacles = listOf(
                RaceObstacle(center = Vec3(0f, 1f, 5f), halfExtents = Vec3(2f, 1f, 1f)),
            ),
        )

        JoltPhysicsWorld(testWorldConfig()).use { world ->
            val instance = track.build(world)
            assertEquals(4, instance.walls.size)
            // Four boundary walls plus one obstacle plus the ground plane.
            assertEquals(6, instance.bodies.size)
            assertEquals(6, world.bodyCount)
        }
    }

    @Test
    fun `checkpoints advance in order and complete laps`() {
        assumeJoltAvailable()

        val checkpoints = listOf(
            RaceCheckpoint("a", Vec3(0f, 1f, 0f), order = 0),
            RaceCheckpoint(
                "b",
                Vec3(0f, 1f, 10f),
                order = 1,
                trigger = RaceCheckpointTrigger.Box(Vec3(3f, 2f, 3f)),
            ),
            RaceCheckpoint("c", Vec3(0f, 1f, 20f), order = 2),
        )
        val track = RaceTrack(
            startPose = PhysicsTransform3(Vec3(0f, 1.15f, 0f)),
            arenaHalfExtentX = 100f,
            arenaHalfExtentZ = 100f,
            checkpoints = checkpoints,
        )

        RaceSimulation(track = track).use { simulation ->
            assertEquals("a", simulation.nextCheckpoint?.id)
            assertEquals(0f, simulation.lapProgress)
            assertEquals(0, simulation.lapsCompleted)

            // The car starts inside checkpoint a.
            simulation.step(FIXED_STEP)
            assertEquals("b", simulation.nextCheckpoint?.id)
            assertEquals(1f / 3f, simulation.lapProgress, 1e-5f)

            // Teleporting straight to c must not skip b.
            simulation.vehicle.reset(PhysicsTransform3(Vec3(0f, 1.15f, 20f)))
            simulation.step(FIXED_STEP)
            assertEquals("b", simulation.nextCheckpoint?.id)
            assertEquals(0, simulation.lapsCompleted)

            simulation.vehicle.reset(PhysicsTransform3(Vec3(0f, 1.15f, 10f)))
            simulation.step(FIXED_STEP)
            assertEquals("c", simulation.nextCheckpoint?.id)
            assertEquals(2f / 3f, simulation.lapProgress, 1e-5f)

            simulation.vehicle.reset(PhysicsTransform3(Vec3(0f, 1.15f, 20f)))
            simulation.step(FIXED_STEP)
            assertEquals("a", simulation.nextCheckpoint?.id)
            assertEquals(1, simulation.lapsCompleted)
            assertEquals(0f, simulation.lapProgress)
        }
    }

    @Test
    fun `lap progress in snapshot matches next checkpoint`() {
        assumeJoltAvailable()

        val checkpoints = listOf(
            RaceCheckpoint("a", Vec3(5f, 1f, 0f), order = 0),
            RaceCheckpoint("b", Vec3(5f, 1f, 10f), order = 1),
        )
        val track = RaceTrack(
            startPose = PhysicsTransform3(Vec3(0f, 1.15f, 0f)),
            arenaHalfExtentX = 100f,
            arenaHalfExtentZ = 100f,
            checkpoints = checkpoints,
        )

        RaceSimulation(track = track).use { simulation ->
            val initial = simulation.snapshot()
            assertEquals(0, initial.nextCheckpointIndex)
            assertEquals("a", initial.nextCheckpoint?.id)
            assertEquals(0f, initial.lapProgress)
            assertEquals(2, initial.checkpointCount)
            assertEquals(0, initial.tick)

            simulation.vehicle.reset(PhysicsTransform3(Vec3(5f, 1.15f, 0f)))
            simulation.step(FIXED_STEP)

            val advanced = simulation.snapshot()
            assertEquals(1, advanced.nextCheckpointIndex)
            assertEquals("b", advanced.nextCheckpoint?.id)
            assertEquals(0.5f, advanced.lapProgress)
            assertEquals(1L, advanced.tick)
        }
    }

    @Test
    fun `reset restores the start pose clears progress timing and input`() {
        assumeJoltAvailable()

        val checkpoints = listOf(
            RaceCheckpoint(
                "a",
                Vec3(0f, 1f, 0f),
                order = 0,
                trigger = RaceCheckpointTrigger.Sphere(3f),
            ),
            RaceCheckpoint(
                "b",
                Vec3(0f, 1f, 10f),
                order = 1,
                trigger = RaceCheckpointTrigger.Box(Vec3(3f, 2f, 3f)),
            ),
        )
        val startPose = PhysicsTransform3(Vec3(0f, 1.15f, 0f))
        val track = RaceTrack(
            startPose = startPose,
            arenaHalfExtentX = 100f,
            arenaHalfExtentZ = 100f,
            checkpoints = checkpoints,
        )

        RaceSimulation(track = track).use { simulation ->
            simulation.input = JoltVehicleInput(throttle = 1f)
            simulation.step(FIXED_STEP)
            assertEquals(1L, simulation.tick)
            assertEquals("b", simulation.nextCheckpoint?.id)
            assertEquals(0, simulation.step(FIXED_STEP / 2f), "partial frame stays buffered")

            simulation.reset(startPose)

            assertEquals(JoltVehicleInput.IDLE, simulation.input)
            assertEquals(0L, simulation.tick)
            assertEquals("a", simulation.nextCheckpoint?.id)
            assertEquals(0f, simulation.lapProgress)
            assertEquals(0, simulation.lapsCompleted)
            val reset = simulation.snapshot()
            assertEquals(0L, reset.tick)
            assertEquals(0, reset.nextCheckpointIndex)
            assertEquals(0, reset.lapsCompleted)
            assertTrue(
                (reset.carTransform.position - startPose.position).length() < 0.01f,
                "reset position=${reset.carTransform.position}",
            )
            assertTrue(reset.speed < 0.01f, "reset speed=${reset.speed}")

            // The buffered half frame was discarded, so one more half frame still does not step.
            assertEquals(0, simulation.step(FIXED_STEP / 2f))
            assertEquals(0L, simulation.tick)
            assertEquals(1, simulation.step(FIXED_STEP / 2f))
            assertEquals(1L, simulation.tick)
            assertEquals("b", simulation.nextCheckpoint?.id)
        }
    }

    @Test
    fun `track without checkpoints reports no next checkpoint`() {
        assumeJoltAvailable()

        RaceSimulation(track = RaceTrack(checkpoints = emptyList())).use { simulation ->
            val snapshot = simulation.snapshot()
            assertNull(snapshot.nextCheckpoint)
            assertEquals(0, snapshot.checkpointCount)
            assertEquals(0f, snapshot.lapProgress)

            simulation.step(FIXED_STEP)
            assertEquals(0, simulation.lapsCompleted)
        }
    }

    @Test
    fun `step ignores partial frames until a full fixed step accumulates`() {
        assumeJoltAvailable()

        RaceSimulation(track = RaceTrack(checkpoints = emptyList())).use { simulation ->
            assertEquals(0, simulation.step(FIXED_STEP / 2f))
            assertEquals(0L, simulation.tick)
            assertEquals(1, simulation.step(FIXED_STEP / 2f))
            assertEquals(1L, simulation.tick)
            assertEquals(2, simulation.step(FIXED_STEP * 2f))
            assertEquals(3L, simulation.tick)
        }
    }

    @Test
    fun `close is idempotent and rejects later use`() {
        assumeJoltAvailable()

        val simulation = RaceSimulation(track = RaceTrack(checkpoints = emptyList()))
        simulation.close()
        simulation.close()

        kotlin.test.assertFailsWith<IllegalStateException> { simulation.step(FIXED_STEP) }
        kotlin.test.assertFailsWith<IllegalStateException> { simulation.snapshot() }
        kotlin.test.assertFailsWith<IllegalStateException> {
            simulation.input = JoltVehicleInput(throttle = 1f)
        }
    }

    private fun testWorldConfig(): JoltPhysicsConfig = JoltPhysicsConfig(
        maxBodies = 64,
        maxBodyPairs = 256,
        maxContactConstraints = 256,
        maxCollisionFilterSlots = 8,
    )

    private companion object {
        const val FIXED_STEP = 1f / 60f
    }
}
