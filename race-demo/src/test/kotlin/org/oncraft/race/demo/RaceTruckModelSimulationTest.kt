package org.oncraft.race.demo

import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import org.oncraft.physics.jolt.JoltRuntime
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderSnapshot
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RaceTruckModelSimulationTest {

    @Test
    fun `default snapshots keep the legacy entity contract and omit modelInstances`() {
        assumeJolt()
        RaceDemoSimulation(skinnedEnabled = false).use { simulation ->
            val initial = simulation.initialSnapshot()
            assertTrue(initial.modelInstances.isEmpty())
            assertEquals(RaceScene.CAR_ID, initial.entities.last().id)
            val initialJson = RenderJson.encode(initial)
            assertFalse(initialJson.contains("\"modelInstances\""))

            var later: RenderSnapshot? = null
            repeat(2) { simulation.stepTick()?.let { later = it } }
            val published = assertNotNull(later)
            assertTrue(published.modelInstances.isEmpty())
            assertFalse(RenderJson.encode(published).contains("\"modelInstances\""))
        }
    }

    @Test
    fun `configured models publish body and four physics wheels and survive the JSON protocol`() {
        assumeJolt()
        val config = RaceModelConfig(
            body = "body.ocpk",
            wheel = "wheel.ocpk",
            wheelFront = "front.ocpk",
            wheelRear = "rear.ocpk",
        )
        RaceDemoSimulation(modelConfig = config, skinnedEnabled = false).use { simulation ->
            val initial = simulation.initialSnapshot()
            val instances = initial.modelInstances
            assertEquals(
                listOf(
                    "truck-body",
                    "truck-wheel-0",
                    "truck-wheel-1",
                    "truck-wheel-2",
                    "truck-wheel-3",
                ),
                instances.map { it.id },
            )
            assertEquals(
                listOf(
                    RaceModelIds.TRUCK_BODY,
                    RaceModelIds.TRUCK_WHEEL_FRONT,
                    RaceModelIds.TRUCK_WHEEL_FRONT,
                    RaceModelIds.TRUCK_WHEEL_REAR,
                    RaceModelIds.TRUCK_WHEEL_REAR,
                ),
                instances.map { it.modelId },
            )
            val car = assertNotNull(initial.entities.find { it.id == RaceScene.CAR_ID })
            assertEquals(
                0.0,
                car.scale.x + car.scale.y + car.scale.z,
                0.0,
                "placeholder box stays as a zero-scale chase-camera anchor whenever truck models are published",
            )

            val body = instances.first()
            val start = simulation.track.startPose.position
            val groundOffset = RaceTruckModelGeometry.bodyGroundOffsetY(simulation.vehicleConfig)
            assertEquals(start.x.toDouble(), body.position.x, 1e-6)
            assertEquals(start.y.toDouble() + groundOffset, body.position.y, 1e-6)
            assertEquals(start.z.toDouble(), body.position.z, 1e-6)
            assertRotationMatrixClose(
                testRotationY(PI),
                testEulerYXZToMatrix(body.rotation),
                1e-6,
                "initial body model basis",
            )
            for (instance in instances) {
                assertTrue(instance.position.x.isFinite() && instance.position.y.isFinite() && instance.position.z.isFinite())
                assertTrue(instance.rotation.x.isFinite() && instance.rotation.y.isFinite() && instance.rotation.z.isFinite())
                assertEquals(1.0, instance.scale.x)
                assertEquals(1.0, instance.scale.y)
                assertEquals(1.0, instance.scale.z)
                assertEquals("car", instance.layer)
            }

            val json = RenderJson.encode(initial)
            assertTrue(json.contains("\"modelInstances\""))
            val decoded = RenderJson.decodeServerMessage(json)
            assertIs<RenderSnapshot>(decoded)
            assertEquals(instances, decoded.modelInstances)
        }
    }

    @Test
    fun `partial configuration only publishes the configured truck parts`() {
        assumeJolt()
        RaceDemoSimulation(
            modelConfig = RaceModelConfig(wheelFront = "front.ocpk"),
            skinnedEnabled = false,
        ).use { simulation ->
            val instances = simulation.initialSnapshot().modelInstances
            assertEquals(listOf("truck-wheel-0", "truck-wheel-1"), instances.map { it.id })
            assertTrue(instances.all { it.modelId == RaceModelIds.TRUCK_WHEEL_FRONT })
        }
    }

    @Test
    fun `front wheels steer with applied physics input while rear wheels stay straight`() {
        assumeJolt()
        val config = RaceModelConfig(
            body = "body.ocpk",
            wheel = "wheel.ocpk",
            wheelFront = "front.ocpk",
            wheelRear = "rear.ocpk",
        )
        RaceDemoSimulation(modelConfig = config, skinnedEnabled = false).use { simulation ->
            simulation.initialSnapshot()
            simulation.handleCommand(
                RenderCommand(
                    commandId = "steer-right",
                    kind = RenderCommandKind.SET_VEHICLE_INPUT,
                    throttle = 0.0,
                    steer = 1.0,
                    brake = 1.0,
                    handbrake = false,
                ),
            )
            var snapshot: RenderSnapshot? = null
            repeat(2) { snapshot = simulation.stepTick() ?: snapshot }
            val steered = assertNotNull(snapshot)
            assertEquals(1f, simulation.appliedInput.steer)

            val instances = steered.modelInstances.associateBy { it.id }
            val bodyMatrix = testEulerYXZToMatrix(assertNotNull(instances["truck-body"]).rotation)
            val steerAngle = -simulation.vehicleConfig.maxSteerAngle.toDouble()
            for (index in 0 until 4) {
                val wheelMatrix = testEulerYXZToMatrix(assertNotNull(instances["truck-wheel-$index"]).rotation)
                if (index < 2) {
                    assertRotationMatrixClose(
                        testMultiply(bodyMatrix, testRotationY(steerAngle)),
                        wheelMatrix,
                        1e-3,
                        "front wheel $index",
                    )
                } else {
                    assertRotationMatrixClose(bodyMatrix, wheelMatrix, 1e-3, "rear wheel $index")
                }
            }
            val frontForward = testApply(
                testEulerYXZToMatrix(assertNotNull(instances["truck-wheel-0"]).rotation),
                Triple(0.0, 0.0, -1.0),
            )
            assertTrue(frontForward.first < -0.3, "positive physics steer must point front wheels to physical right: $frontForward")
        }
    }

    @Test
    fun `driving moves the body spins the wheels and reset clears the spin`() {
        assumeJolt()
        val config = RaceModelConfig(body = "body.ocpk", wheel = "wheel.ocpk")
        RaceDemoSimulation(modelConfig = config, skinnedEnabled = false).use { simulation ->
            val initial = simulation.initialSnapshot()
            simulation.handleCommand(
                RenderCommand(
                    commandId = "drive",
                    kind = RenderCommandKind.SET_VEHICLE_INPUT,
                    throttle = 1.0,
                    steer = 0.0,
                    brake = 0.0,
                    handbrake = false,
                ),
            )
            var latest: RenderSnapshot? = null
            repeat(120) { simulation.stepTick()?.let { latest = it } }
            val moved = assertNotNull(latest)
            assertEquals(initial.entities.map { it.id }, moved.entities.map { it.id })
            assertEquals(5, moved.modelInstances.size)

            val initialBody = initial.modelInstances.first()
            val movedBody = moved.modelInstances.first()
            assertTrue(
                movedBody.position.z > initialBody.position.z + 1.0,
                "body model should follow the truck: ${initialBody.position} -> ${movedBody.position}",
            )
            val bodyMatrix = testEulerYXZToMatrix(movedBody.rotation)
            for (index in 0 until 4) {
                val wheelMatrix = testEulerYXZToMatrix(moved.modelInstances[index + 1].rotation)
                var maxDifference = 0.0
                for (element in 0 until 9) {
                    maxDifference = max(maxDifference, abs(wheelMatrix[element] - bodyMatrix[element]))
                }
                assertTrue(maxDifference > 0.1, "wheel $index should have rolled relative to the body: diff=$maxDifference")
            }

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
            var resetSnapshot: RenderSnapshot? = null
            repeat(2) { resetSnapshot = simulation.stepTick() ?: resetSnapshot }
            val reset = assertNotNull(resetSnapshot)
            val resetBody = reset.modelInstances.first()
            val start = simulation.track.startPose.position
            assertEquals(start.x.toDouble(), resetBody.position.x, 0.05)
            assertEquals(start.z.toDouble(), resetBody.position.z, 0.05)
            val resetBodyMatrix = testEulerYXZToMatrix(resetBody.rotation)
            for (index in 0 until 4) {
                val wheelMatrix = testEulerYXZToMatrix(reset.modelInstances[index + 1].rotation)
                assertRotationMatrixClose(resetBodyMatrix, wheelMatrix, 5e-2, "reset wheel $index")
            }
            val resetForward = testApply(resetBodyMatrix, Triple(0.0, 0.0, -1.0))
            assertTrue(resetForward.third > 0.99, "reset truck should face forward: $resetForward")
        }
    }

    @Test
    fun `model instances are deterministic for identical inputs and models`() {
        assumeJolt()
        val config = RaceModelConfig(
            body = "body.ocpk",
            wheel = "wheel.ocpk",
            wheelFront = "front.ocpk",
            wheelRear = "rear.ocpk",
        )
        RaceDemoSimulation(modelConfig = config, skinnedEnabled = false).use { first ->
            RaceDemoSimulation(modelConfig = config, skinnedEnabled = false).use { second ->
                val initialA = first.initialSnapshot()
                val initialB = second.initialSnapshot()
                assertEquals(initialA.modelInstances, initialB.modelInstances)

                val command = RenderCommand(
                    commandId = "drive-turn",
                    kind = RenderCommandKind.SET_VEHICLE_INPUT,
                    throttle = 0.6,
                    steer = 0.4,
                    brake = 0.0,
                    handbrake = false,
                )
                first.handleCommand(command)
                second.handleCommand(command)
                var snapshotA: RenderSnapshot? = null
                var snapshotB: RenderSnapshot? = null
                repeat(60) {
                    first.stepTick()?.let { snapshotA = it }
                    second.stepTick()?.let { snapshotB = it }
                }
                val a = assertNotNull(snapshotA)
                val b = assertNotNull(snapshotB)
                assertEquals(a.modelInstances, b.modelInstances)
                assertTrue(a.modelInstances != initialA.modelInstances, "the truck should have moved and rolled")
            }
        }
    }

    @Test
    fun `manifest simulation uses manifest wheels per-wheel radius and reset clears spin`() {
        assumeJolt()
        val manifest = RaceTruckManifestLoader.parse(
            """
            {
              "wheelModels": [
                {"file": "front.glb", "axle": "front", "side": "left", "bounds": {"min": [-0.1, -1.0, -1.0], "max": [0.1, 1.0, 1.0]}},
                {"file": "rear.glb", "axle": "rear", "side": "left", "bounds": {"min": [-0.1, -0.5, -0.5], "max": [0.1, 0.5, 0.5]}}
              ],
              "wheels": [
                {"index": 0, "axle": "front", "center": [0.9, 1.0, -2.0], "model": "front.glb"},
                {"index": 1, "axle": "rear", "center": [-0.9, 0.5, 2.0], "model": "rear.glb", "steered": false}
              ]
            }
            """.trimIndent(),
        )
        val config = RaceModelConfig(
            body = "body.ocpk",
            wheelFront = "front.ocpk",
            wheelRear = "rear.ocpk",
            manifest = manifest,
        )
        RaceDemoSimulation(modelConfig = config, skinnedEnabled = false).use { simulation ->
            val initial = simulation.initialSnapshot()
            assertEquals(
                listOf("truck-body", "truck-wheel-0", "truck-wheel-1"),
                initial.modelInstances.map { it.id },
            )
            assertEquals(
                listOf(
                    RaceModelIds.TRUCK_BODY,
                    RaceModelIds.TRUCK_WHEEL_FRONT,
                    RaceModelIds.TRUCK_WHEEL_REAR,
                ),
                initial.modelInstances.map { it.modelId },
            )
            val initialBody = initial.modelInstances.first()
            val initialBodyMatrix = testEulerYXZToMatrix(initialBody.rotation)
            manifest.wheels.forEachIndexed { index, wheel ->
                val offset = testApply(
                    initialBodyMatrix,
                    Triple(wheel.center.x, wheel.center.y, wheel.center.z),
                )
                val actual = initial.modelInstances[index + 1].position
                assertEquals(initialBody.position.x + offset.first, actual.x, 1e-5)
                assertEquals(initialBody.position.y + offset.second, actual.y, 1e-5)
                assertEquals(initialBody.position.z + offset.third, actual.z, 1e-5)
            }

            simulation.handleCommand(
                RenderCommand(
                    commandId = "drive-manifest",
                    kind = RenderCommandKind.SET_VEHICLE_INPUT,
                    throttle = 1.0,
                    steer = 0.0,
                    brake = 0.0,
                    handbrake = false,
                ),
            )
            var latest: RenderSnapshot? = null
            repeat(15) { simulation.stepTick()?.let { latest = it } }
            val moving = assertNotNull(latest)
            val bodyMatrix = testEulerYXZToMatrix(moving.modelInstances[0].rotation)
            val frontSpin = relativeSpin(
                bodyMatrix,
                testEulerYXZToMatrix(moving.modelInstances[1].rotation),
            )
            val rearSpin = relativeSpin(
                bodyMatrix,
                testEulerYXZToMatrix(moving.modelInstances[2].rotation),
            )
            assertTrue(abs(rearSpin) > 1e-3, "manifest rear wheel should spin: $rearSpin")
            assertTrue(frontSpin * rearSpin > 0.0, "both manifest wheels roll the same direction")
            assertEquals(
                0.5,
                abs(frontSpin / rearSpin),
                0.05,
                "front wheel bounds radius 1.0 must spin half as fast as rear radius 0.5",
            )

            simulation.handleCommand(
                RenderCommand(
                    commandId = "reset-manifest",
                    kind = RenderCommandKind.SET_VEHICLE_INPUT,
                    throttle = 0.0,
                    steer = 0.0,
                    brake = 1.0,
                    handbrake = false,
                    reset = true,
                ),
            )
            var resetSnapshot: RenderSnapshot? = null
            repeat(2) { resetSnapshot = simulation.stepTick() ?: resetSnapshot }
            val reset = assertNotNull(resetSnapshot)
            val resetBodyMatrix = testEulerYXZToMatrix(reset.modelInstances[0].rotation)
            for (index in 1..2) {
                assertRotationMatrixClose(
                    resetBodyMatrix,
                    testEulerYXZToMatrix(reset.modelInstances[index].rotation),
                    5e-2,
                    "reset manifest wheel $index",
                )
            }
        }
    }

    @Test
    fun `manifest right side wheel slots publish in simulation snapshots`() {
        assumeJolt()
        val manifest = RaceTruckManifestLoader.parse(
            """
            {
              "wheelModels": [
                {"file": "fl.glb", "axle": "front", "side": "left", "bounds": {"min": [-0.1, -0.5, -0.5], "max": [0.1, 0.5, 0.5]}},
                {"file": "fr.glb", "axle": "front", "side": "right", "bounds": {"min": [-0.1, -0.5, -0.5], "max": [0.1, 0.5, 0.5]}},
                {"file": "rl.glb", "axle": "rear", "side": "left", "bounds": {"min": [-0.1, -0.5, -0.5], "max": [0.1, 0.5, 0.5]}},
                {"file": "rr.glb", "axle": "rear", "side": "right", "bounds": {"min": [-0.1, -0.5, -0.5], "max": [0.1, 0.5, 0.5]}}
              ],
              "wheels": [
                {"index": 0, "axle": "front", "center": [0.9, 0.5, -2.0], "model": "fl.glb"},
                {"index": 1, "axle": "front", "center": [-0.9, 0.5, -2.0], "model": "fr.glb"},
                {"index": 2, "axle": "rear", "center": [0.9, 0.5, 2.0], "model": "rl.glb"},
                {"index": 3, "axle": "rear", "center": [-0.9, 0.5, 2.0], "model": "rr.glb"}
              ]
            }
            """.trimIndent(),
        )
        val config = RaceModelConfig(
            body = "body.ocpk",
            wheelFront = "front-left.ocpk",
            wheelFrontRight = "front-right.ocpk",
            wheelRear = "rear-left.ocpk",
            wheelRearRight = "rear-right.ocpk",
            manifest = manifest,
        )
        RaceDemoSimulation(modelConfig = config, skinnedEnabled = false).use { simulation ->
            val snapshot = simulation.initialSnapshot()
            assertEquals(
                listOf("truck-body", "truck-wheel-0", "truck-wheel-1", "truck-wheel-2", "truck-wheel-3"),
                snapshot.modelInstances.map { it.id },
            )
            assertEquals(
                listOf(
                    RaceModelIds.TRUCK_BODY,
                    RaceModelIds.TRUCK_WHEEL_FRONT,
                    RaceModelIds.TRUCK_WHEEL_FRONT_RIGHT,
                    RaceModelIds.TRUCK_WHEEL_REAR,
                    RaceModelIds.TRUCK_WHEEL_REAR_RIGHT,
                ),
                snapshot.modelInstances.map { it.modelId },
            )
            val decoded = RenderJson.decodeServerMessage(RenderJson.encode(snapshot))
            assertIs<RenderSnapshot>(decoded)
            assertEquals(snapshot.modelInstances, decoded.modelInstances)
        }
    }

    private fun relativeSpin(bodyMatrix: DoubleArray, wheelMatrix: DoubleArray): Double {
        val bodyTranspose = doubleArrayOf(
            bodyMatrix[0], bodyMatrix[3], bodyMatrix[6],
            bodyMatrix[1], bodyMatrix[4], bodyMatrix[7],
            bodyMatrix[2], bodyMatrix[5], bodyMatrix[8],
        )
        val relative = testMultiply(bodyTranspose, wheelMatrix)
        return kotlin.math.atan2(-relative[7], relative[4])
    }

    private fun assumeJolt() {
        val availability = JoltRuntime.availability()
        Assumptions.assumeTrue(
            availability.available,
            "Jolt Physics is unavailable: ${availability.reason}",
        )
    }
}
