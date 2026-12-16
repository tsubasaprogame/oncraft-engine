package org.oncraft.race.demo

import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import org.oncraft.physics.jolt.JoltRuntime
import org.oncraft.physics.jolt.Quat
import org.oncraft.physics.jolt.Vec3
import org.oncraft.race.rules.RaceRulesConfig
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCameraMode
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderMeshKind
import org.oncraft.render.api.RenderRacePhase
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RaceDemoSimulationTest {

    @Test
    fun `snapshot carries the car and a chase camera in deterministic order`() {
        assumeJolt()
        RaceDemoSimulation().use { simulation ->
            val snapshot = simulation.initialSnapshot()

            assertEquals(RaceScene.SYSTEM_ID, snapshot.systemId)
            assertTrue(snapshot.ships.isEmpty())
            assertTrue(snapshot.bodies.isEmpty())
            assertEquals(1L, snapshot.sequence)
            assertEquals(0L, snapshot.tick)

            val camera = assertNotNull(snapshot.camera)
            assertEquals(RenderCameraMode.CHASE, camera.mode)
            assertEquals(RaceScene.CAR_ID, camera.targetId)
            assertEquals(12.0, camera.distance)
            assertEquals(5.0, camera.height)

            assertEquals(EXPECTED_ENTITY_IDS, snapshot.entities.map { it.id })
            val car = snapshot.entities.last()
            assertEquals("car", car.layer)
            assertEquals(RenderMeshKind.BOX, car.mesh)
            assertTrue(kotlin.math.abs(car.scale.x - 1.8) < 1e-6)
            assertTrue(kotlin.math.abs(car.scale.y - 0.7) < 1e-6)
            assertTrue(kotlin.math.abs(car.scale.z - 3.8) < 1e-6)
            assertTrue(car.position.x.isFinite() && car.position.y.isFinite() && car.position.z.isFinite())
            assertTrue(car.rotation.x.isFinite() && car.rotation.y.isFinite() && car.rotation.z.isFinite())

            val ground = snapshot.entities.first()
            assertTrue(kotlin.math.abs(ground.scale.x - RaceDemoTrack.HALF_EXTENT_X * 2.0) < 1e-6)
            assertTrue(kotlin.math.abs(ground.scale.z - RaceDemoTrack.HALF_EXTENT_Z * 2.0) < 1e-6)
        }
    }

    @Test
    fun `snapshots publish race hud state for the player`() {
        assumeJolt()
        RaceDemoSimulation().use { simulation ->
            val snapshot = simulation.initialSnapshot()
            val hud = assertNotNull(snapshot.raceHud)
            assertEquals(0.0, hud.speed, 1e-6)
            assertEquals(simulation.nextCheckpointId, hud.nextCheckpointId)
            assertNotNull(hud.nextCheckpointId)
            assertEquals(0, hud.lapsCompleted)
            assertEquals(1, hud.lapCount)
            assertEquals(RenderRacePhase.RACING, hud.phase)
            assertEquals(0L, hud.countdownRemainingTicks)
            assertNull(hud.lastLapTicks)
            assertNull(hud.bestLapTicks)
            assertFalse(hud.playerFinished)
            assertEquals(1, hud.position)
            assertEquals(1, hud.totalCars)
        }

        val track = RaceDemoTrack.create()
        RaceDemoSimulation(
            track = track,
            rulesConfig = RaceRulesConfig(
                lapCount = 2,
                checkpointCount = track.orderedCheckpoints.size,
                countdownTicks = 60,
            ),
            botCount = 1,
        ).use { simulation ->
            val hud = assertNotNull(simulation.initialSnapshot().raceHud)
            assertEquals(RenderRacePhase.COUNTDOWN, hud.phase)
            assertEquals(59L, hud.countdownRemainingTicks)
            assertEquals(2, hud.lapCount)
            assertEquals(2, hud.totalCars)
            assertTrue(hud.position in 1..2)
        }
    }

    @Test
    fun `snapshots are published at a stable cadence and sequence stays monotonic`() {
        assumeJolt()
        RaceDemoSimulation().use { simulation ->
            simulation.initialSnapshot()
            val snapshots = ArrayList<org.oncraft.render.api.RenderSnapshot>()
            repeat(12) {
                simulation.stepTick()?.let(snapshots::add)
            }

            assertEquals(6, snapshots.size, "one snapshot every two 60 Hz ticks")
            assertEquals(listOf(2L, 3L, 4L, 5L, 6L, 7L), snapshots.map { it.sequence })
            assertEquals(listOf(2L, 4L, 6L, 8L, 10L, 12L), snapshots.map { it.tick })
        }
    }

    @Test
    fun `finite out of range input is clamped and invalid input is rejected`() {
        assumeJolt()
        RaceDemoSimulation().use { simulation ->
            val throttleAck = simulation.handleCommand(
                RenderCommand(
                    commandId = "c1",
                    kind = RenderCommandKind.SET_VEHICLE_INPUT,
                    throttle = 4.0,
                    steer = -3.0,
                    brake = 2.0,
                    handbrake = true,
                ),
            )
            assertTrue(throttleAck.accepted)
            assertEquals(1f, simulation.currentInput.throttle)
            assertEquals(-1f, simulation.currentInput.steer)
            assertEquals(1f, simulation.currentInput.brake)
            assertEquals(1f, simulation.currentInput.handbrake)

            val invalid = simulation.handleCommand(
                RenderCommand(
                    commandId = "c2",
                    kind = RenderCommandKind.SET_VEHICLE_INPUT,
                    throttle = Double.NaN,
                ),
            )
            assertFalse(invalid.accepted)
            assertEquals("INVALID_INPUT", invalid.code)
            assertEquals(1f, simulation.currentInput.throttle, "invalid input must not be applied")

            val unsupported = simulation.handleCommand(
                RenderCommand(commandId = "c3", kind = RenderCommandKind.START_TURN),
            )
            assertFalse(unsupported.accepted)
            assertEquals("UNSUPPORTED_COMMAND", unsupported.code)

            val wrongSchema = simulation.handleCommand(
                RenderCommand(
                    schemaVersion = RENDER_SCHEMA_VERSION + 1,
                    commandId = "c4",
                    kind = RenderCommandKind.SET_VEHICLE_INPUT,
                    throttle = 1.0,
                ),
            )
            assertFalse(wrongSchema.accepted)
            assertEquals("INCOMPATIBLE_SCHEMA", wrongSchema.code)
        }
    }

    @Test
    fun `throttle accelerates the car and reset returns it to the start pose`() {
        assumeJolt()
        RaceDemoSimulation().use { simulation ->
            val start = simulation.currentRaceSnapshot()
            val startPose = simulation.track.startPose

            simulation.handleCommand(
                RenderCommand(
                    commandId = "throttle",
                    kind = RenderCommandKind.SET_VEHICLE_INPUT,
                    throttle = 1.0,
                ),
            )
            repeat(120) { simulation.stepTick() }

            val accelerated = simulation.currentRaceSnapshot()
            assertTrue(
                accelerated.carTransform.position.z > start.carTransform.position.z + 1f,
                "car should move forward: ${start.carTransform.position} -> ${accelerated.carTransform.position}",
            )
            assertTrue(accelerated.speed > 1f, "speed=${accelerated.speed}")
            val pose = simulation.carPose
            assertTrue(pose.forward.z > 0.5f, "forward=${pose.forward}")
            assertEquals(accelerated.speed, pose.speed)
            assertTrue(kotlin.math.abs(pose.rotation.yaw) < 0.5)

            simulation.handleCommand(
                RenderCommand(
                    commandId = "reset",
                    kind = RenderCommandKind.SET_VEHICLE_INPUT,
                    throttle = 0.0,
                    steer = 0.0,
                    brake = 1.0,
                    handbrake = false,
                    reset = true,
                ),
            )
            simulation.stepTick()
            val reset = simulation.currentRaceSnapshot()
            assertTrue(
                (reset.carTransform.position - startPose.position).length() < 0.5f,
                "reset position=${reset.carTransform.position}",
            )
            assertTrue(reset.speed < 1f, "reset speed=${reset.speed}")
        }
    }

    @Test
    fun `reset with held throttle re-applies input and returns the car to the start grid`() {
        assumeJolt()
        RaceDemoSimulation().use { simulation ->
            val startPose = simulation.track.startPose
            val drive = RenderCommand(
                commandId = "hold-throttle",
                kind = RenderCommandKind.SET_VEHICLE_INPUT,
                throttle = 1.0,
                steer = 0.0,
                brake = 0.0,
                handbrake = false,
            )
            assertTrue(simulation.handleCommand(drive).accepted)
            repeat(60) { simulation.stepTick() }
            assertTrue(simulation.currentRaceSnapshot().speed > 1f)

            // Holding throttle while pressing R: reset clears the world driver input, and the
            // next step must re-apply the still-held desired input instead of staying idle.
            assertTrue(
                simulation.handleCommand(
                    drive.copy(commandId = "reset-while-driving", reset = true),
                ).accepted,
            )
            simulation.stepTick()
            val reset = simulation.currentRaceSnapshot()
            assertTrue(
                (reset.carTransform.position - startPose.position).length() < 0.5f,
                "reset position=${reset.carTransform.position}",
            )
            assertEquals(simulation.currentInput, simulation.appliedInput)

            repeat(60) { simulation.stepTick() }
            val resumed = simulation.currentRaceSnapshot()
            assertTrue(resumed.speed > 1f, "held throttle must resume after reset: speed=${resumed.speed}")
            assertTrue(
                resumed.carTransform.position.z > startPose.position.z + 1f,
                "car should drive again after reset: ${resumed.carTransform.position}",
            )
        }
    }

    @Test
    fun `skinned mode adds exactly one valid bar and normal mode adds none`() {
        assumeJolt()
        RaceDemoSimulation(skinnedEnabled = false).use { simulation ->
            assertTrue(simulation.initialSnapshot().skinnedEntities.isEmpty())
        }
        RaceDemoSimulation(skinnedEnabled = true).use { simulation ->
            val snapshot = simulation.initialSnapshot()
            val entity = snapshot.skinnedEntities.single()
            assertEquals(RaceScene.SKINNED_ID, entity.id)
            assertEquals(org.oncraft.render.api.RenderSkinnedMeshKind.BAR, entity.mesh)
            assertEquals(32, entity.palette.size)
            assertEquals(0, entity.palette.size % 16)
            assertTrue(entity.palette.all { it.isFinite() })
            assertTrue(entity.position.x.isFinite() && entity.position.z.isFinite())
            // The bar sits near the track start, not at the world origin.
            assertEquals((simulation.track.startPose.position.x + 3f).toDouble(), entity.position.x, 1e-6)
            assertEquals((simulation.track.startPose.position.z + 2.5f).toDouble(), entity.position.z, 1e-6)
            // Sampling the same physics tick is deterministic.
            val again = simulation.initialSnapshot()
            assertEquals(entity.palette, again.skinnedEntities.single().palette)
        }
    }

    @Test
    fun `quaternion conversion matches the render YXZ Euler order`() {
        val cases = listOf(
            Triple(0.4, 0.2, -0.3),
            Triple(-1.1, -0.15, 0.7),
            Triple(2.5, 0.3, 0.2),
        )
        for ((yaw, pitch, roll) in cases) {
            val quaternion = quatFromEulerYXZ(yaw, pitch, roll)
            val euler = quatToEulerYXZ(quaternion)
            assertAngleEquals(yaw, euler.yaw, "yaw")
            assertAngleEquals(pitch, euler.pitch, "pitch")
            assertAngleEquals(roll, euler.roll, "roll")
        }
    }

    private fun quatFromEulerYXZ(yaw: Double, pitch: Double, roll: Double): Quat {
        fun quat(x: Double, y: Double, z: Double, w: Double) = Quat(
            x.toFloat(),
            y.toFloat(),
            z.toFloat(),
            w.toFloat(),
        )
        val qy = quat(0.0, sin(yaw / 2), 0.0, cos(yaw / 2))
        val qx = quat(sin(pitch / 2), 0.0, 0.0, cos(pitch / 2))
        val qz = quat(0.0, 0.0, sin(roll / 2), cos(roll / 2))
        return multiply(multiply(qy, qx), qz)
    }

    private fun multiply(a: Quat, b: Quat): Quat = Quat(
        a.w * b.x + a.x * b.w + a.y * b.z - a.z * b.y,
        a.w * b.y - a.x * b.z + a.y * b.w + a.z * b.x,
        a.w * b.z + a.x * b.y - a.y * b.x + a.z * b.w,
        a.w * b.w - a.x * b.x - a.y * b.y - a.z * b.z,
    )

    private fun assertAngleEquals(expected: Double, actual: Double, label: String) {
        val difference = normalizeAngle(expected - actual)
        assertTrue(kotlin.math.abs(difference) < 1e-4, "$label: expected $expected, got $actual")
    }

    private fun normalizeAngle(angle: Double): Double {
        var value = angle
        while (value > Math.PI) value -= 2.0 * Math.PI
        while (value < -Math.PI) value += 2.0 * Math.PI
        return value
    }

    private fun assumeJolt() {
        val availability = JoltRuntime.availability()
        Assumptions.assumeTrue(
            availability.available,
            "Jolt Physics is unavailable: ${availability.reason}",
        )
    }

    private companion object {
        val EXPECTED_ENTITY_IDS = listOf(
            "ground",
            "wall-east",
            "wall-west",
            "wall-north",
            "wall-south",
            "obstacle-0",
            "obstacle-1",
            "checkpoint-east",
            "checkpoint-north",
            "checkpoint-west",
            "checkpoint-south",
            "car",
        )
    }
}
