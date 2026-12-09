package org.oncraft.forza.telemetry

import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import org.oncraft.physics.jolt.JoltPhysicsWorld
import org.oncraft.physics.jolt.JoltRuntime
import org.oncraft.physics.jolt.JoltVehicleConfig
import org.oncraft.physics.jolt.JoltVehicleInput
import org.oncraft.physics.jolt.RaceSimulation
import org.oncraft.physics.jolt.RaceTrack
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JoltPresetMapperTest {
    private val preset = ForzaPhysicsEstimator().estimate(TestSessions.acceleratingAndBraking())

    @Test
    fun `maps estimated values onto an additive Jolt config`() {
        val config = JoltPresetMapper.toVehicleConfig(preset)

        assertEquals(TestSessions.MASS_KG.toFloat(), config.mass, 30f)
        assertEquals(4, config.wheels.size)
        assertTrue(config.wheels[0].position.z > 0f, "first wheel should be a front wheel")
        assertTrue(config.wheels[2].position.z < 0f, "third wheel should be a rear wheel")
        assertTrue(config.wheels.all { it.radius > 0.2f })
        assertEquals(preset.drivetrain.gearRatios.size, config.gearRatios.size)
        assertTrue(config.gearRatios.zipWithNext().all { (a, b) -> a >= b })
        assertTrue(config.wheelFriction > 0f)
        assertTrue(config.maxSteerAngle > 0f)
        assertEquals(JoltVehicleConfig.DEFAULT_DIFFERENTIAL_RATIO, config.differentialRatio)
        assertEquals(6_000f, JoltVehicleConfig().engineMaxRpm)
        assertEquals(JoltVehicleConfig.DEFAULT_GEAR_RATIOS, JoltVehicleConfig().gearRatios)
    }

    @Test
    fun `unknown drivetrain falls back to rear wheel drive`() {
        assertEquals(
            org.oncraft.physics.jolt.JoltDriveMode.FRONT_WHEEL_DRIVE,
            JoltPresetMapper.driveMode(0),
        )
        assertEquals(
            org.oncraft.physics.jolt.JoltDriveMode.ALL_WHEEL_DRIVE,
            JoltPresetMapper.driveMode(2),
        )
        assertEquals(
            org.oncraft.physics.jolt.JoltDriveMode.REAR_WHEEL_DRIVE,
            JoltPresetMapper.driveMode(null),
        )
    }

    @Test
    fun `race simulation accepts the mapped config`() {
        val availability = JoltRuntime.availability()
        Assumptions.assumeTrue(availability.available, "Jolt Physics is unavailable: ${availability.reason}")

        val config = JoltPresetMapper.toVehicleConfig(preset)
        RaceSimulation(track = RaceTrack(), vehicleConfig = config).use { simulation ->
            simulation.input = JoltVehicleInput(throttle = 1f)
            repeat(30) { simulation.step(simulation.fixedStepSeconds) }
            val snapshot = simulation.snapshot()
            assertTrue(snapshot.tick >= 30)
            assertTrue(snapshot.speed.isFinite())
            assertTrue(snapshot.carTransform.position.y.isFinite())
        }

        // Also prove the world-level API accepts the same config.
        JoltPhysicsWorld().use { world ->
            val vehicle = world.createVehicle(config, org.oncraft.physics.jolt.PhysicsTransform3())
            assertTrue(world.isVehicleAlive(vehicle.id))
            vehicle.close()
        }
    }
}
