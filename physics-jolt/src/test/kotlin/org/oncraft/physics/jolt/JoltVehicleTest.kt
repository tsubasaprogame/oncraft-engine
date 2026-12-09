package org.oncraft.physics.jolt

import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JoltVehicleTest {

    @Test
    fun `car settles on the ground without falling through`() {
        assumeJoltAvailable()

        RaceSimulation(
            track = openTrack(),
            vehicleConfig = JoltVehicleConfig(),
        ).use { simulation ->
            repeat(180) { simulation.step(FIXED_STEP) }

            val snapshot = simulation.snapshot()
            val position = snapshot.carTransform.position
            assertTrue(position.y > 0.5f, "car sank through the ground: $position")
            assertTrue(position.y < 1.6f, "car did not settle: $position")
            assertTrue(snapshot.speed < 0.5f, "car should be at rest, speed=${snapshot.speed}")
            assertTrue(simulation.isGrounded, "downward ground ray should hit")
        }
    }

    @Test
    fun `throttle accelerates forward and brake decelerates`() {
        assumeJoltAvailable()

        RaceSimulation(track = openTrack()).use { simulation ->
            repeat(120) { simulation.step(FIXED_STEP) }
            val start = simulation.snapshot().carTransform.position

            simulation.input = JoltVehicleInput(throttle = 1f)
            repeat(150) { simulation.step(FIXED_STEP) }

            val accelerated = simulation.snapshot()
            assertTrue(
                accelerated.forwardSpeed > 2f,
                "car should accelerate, forwardSpeed=${accelerated.forwardSpeed}",
            )
            assertTrue(
                (accelerated.carTransform.position - start).length() > 5f,
                "car should travel forward, moved=${accelerated.carTransform.position - start}",
            )

            val speedBeforeBrake = accelerated.speed
            simulation.input = JoltVehicleInput(brake = 1f)
            repeat(90) { simulation.step(FIXED_STEP) }

            val braked = simulation.snapshot()
            assertTrue(
                braked.speed < speedBeforeBrake * 0.6f,
                "brake should slow the car: $speedBeforeBrake -> ${braked.speed}",
            )
        }
    }

    @Test
    fun `steering changes the heading`() {
        assumeJoltAvailable()

        RaceSimulation(track = openTrack()).use { simulation ->
            repeat(120) { simulation.step(FIXED_STEP) }
            simulation.input = JoltVehicleInput(throttle = 1f)
            repeat(90) { simulation.step(FIXED_STEP) }

            val before = simulation.snapshot()
            val forwardBefore = before.carTransform.rotation.rotate(Vec3(0f, 0f, 1f))

            simulation.input = JoltVehicleInput(throttle = 0.5f, steer = 1f)
            repeat(120) { simulation.step(FIXED_STEP) }

            val after = simulation.snapshot()
            val forwardAfter = after.carTransform.rotation.rotate(Vec3(0f, 0f, 1f))
            assertTrue(
                forwardBefore.dot(forwardAfter) < 0.99f,
                "steering should change heading: $forwardBefore -> $forwardAfter",
            )
        }
    }

    @Test
    fun `boundary wall stops the car`() {
        assumeJoltAvailable()

        val facingPositiveX = Quat(0f, 0.70710677f, 0f, 0.70710677f)
        val track = RaceTrack(
            startPose = PhysicsTransform3(Vec3(0f, 1.15f, 0f), facingPositiveX),
            arenaHalfExtentX = 12f,
            arenaHalfExtentZ = 12f,
            checkpoints = emptyList(),
        )

        RaceSimulation(track = track).use { simulation ->
            simulation.input = JoltVehicleInput(throttle = 1f)
            repeat(300) { simulation.step(FIXED_STEP) }

            val position = simulation.snapshot().carTransform.position
            assertTrue(position.x > 1f, "car should drive towards the wall, was $position")
            assertTrue(
                position.x < 12.5f,
                "car passed through the boundary wall, was $position",
            )
            assertTrue(position.y.isFinite() && position.y > 0f)
        }
    }

    @Test
    fun `identical input sequences produce identical transforms for 300 steps`() {
        assumeJoltAvailable()

        val first = runDeterministicSequence()
        val second = runDeterministicSequence()

        assertEquals(300, first.size)
        assertEquals(first, second)
    }

    @Test
    fun `reset restores pose and clears velocity`() {
        assumeJoltAvailable()

        RaceSimulation(track = openTrack()).use { simulation ->
            simulation.input = JoltVehicleInput(throttle = 1f, steer = 0.5f)
            repeat(120) { simulation.step(FIXED_STEP) }
            assertTrue(simulation.snapshot().speed > 1f)

            val resetPose = PhysicsTransform3(Vec3(2f, 1.15f, -3f))
            simulation.vehicle.reset(resetPose)

            val reset = simulation.snapshot()
            assertEquals(resetPose.position.x, reset.carTransform.position.x, 1e-4f)
            assertEquals(resetPose.position.y, reset.carTransform.position.y, 1e-4f)
            assertEquals(resetPose.position.z, reset.carTransform.position.z, 1e-4f)
            assertTrue(reset.speed < 1e-4f, "reset should clear velocity")
            assertEquals(JoltVehicleInput.IDLE, simulation.vehicle.input)

            simulation.step(FIXED_STEP)
            val afterStep = simulation.snapshot().carTransform.position
            assertTrue(abs(afterStep.x - resetPose.position.x) < 0.1f)
            assertTrue(abs(afterStep.z - resetPose.position.z) < 0.1f)
            assertTrue(afterStep.y > 0.5f)
        }
    }

    @Test
    fun `stale vehicle handles are rejected and close is idempotent`() {
        assumeJoltAvailable()

        JoltPhysicsWorld(testWorldConfig()).use { world ->
            val vehicle = world.createVehicle(
                config = JoltVehicleConfig(),
                transform = PhysicsTransform3(Vec3(0f, 1.15f, 0f)),
            )
            val id = vehicle.id
            assertTrue(world.isVehicleAlive(id))
            assertEquals(1, world.vehicleCount)
            assertEquals(1, world.bodyCount)
            assertFailsWith<IllegalStateException> { world.destroyBody(vehicle.chassis) }

            vehicle.close()
            vehicle.close()

            assertFalse(world.isVehicleAlive(id))
            assertEquals(0, world.vehicleCount)
            assertEquals(0, world.bodyCount)
            assertFailsWith<IllegalStateException> { world.vehicleTransform(id) }
            assertFailsWith<IllegalStateException> {
                world.setVehicleInput(id, JoltVehicleInput(throttle = 1f))
            }
            assertFailsWith<IllegalStateException> { vehicle.transform }
        }
    }

    @Test
    fun `world close releases live vehicles`() {
        assumeJoltAvailable()

        val world = JoltPhysicsWorld(testWorldConfig())
        val vehicle = world.createVehicle(
            config = JoltVehicleConfig(),
            transform = PhysicsTransform3(Vec3(0f, 1.15f, 0f)),
        )
        val id = vehicle.id
        world.close()
        world.close()

        assertEquals(0, world.vehicleCount)
        assertEquals(0, world.bodyCount)
        assertFailsWith<IllegalStateException> { world.isVehicleAlive(id) }
        vehicle.close()
        assertTrue(vehicle.isClosed)
    }

    private fun runDeterministicSequence(): List<PhysicsTransform3> {
        val transforms = ArrayList<PhysicsTransform3>(300)
        RaceSimulation(track = openTrack()).use { simulation ->
            repeat(300) { step ->
                simulation.input = when {
                    step < 60 -> JoltVehicleInput(throttle = 1f)
                    step < 120 -> JoltVehicleInput(throttle = 1f, steer = 0.5f)
                    step < 180 -> JoltVehicleInput(throttle = 0.4f, steer = -0.7f, brake = 0.2f)
                    else -> JoltVehicleInput(throttle = 1f, steer = 0.2f)
                }
                simulation.step(FIXED_STEP)
                transforms += simulation.snapshot().carTransform
            }
        }
        return transforms
    }

    private fun openTrack(): RaceTrack = RaceTrack(
        startPose = PhysicsTransform3(Vec3(0f, 1.15f, 0f)),
        arenaHalfExtentX = 500f,
        arenaHalfExtentZ = 500f,
        checkpoints = emptyList(),
    )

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
