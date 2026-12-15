package org.oncraft.race.demo

import org.junit.jupiter.api.Test
import org.oncraft.physics.jolt.JoltVehicleConfig
import org.oncraft.physics.jolt.JoltWheelConfig
import org.oncraft.physics.jolt.Vec3
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RaceTruckModelsTest {
    private val vehicleConfig = JoltVehicleConfig()
    private val defaultGroundOffset = RaceTruckModelGeometry.bodyGroundOffsetY(vehicleConfig)
    private val restPose = RaceCarPose(
        position = Vec3(1f, 2f, 3f),
        rotation = EulerYXZ(0.0, 0.0, 0.0),
        forward = Vec3(0f, 0f, 1f),
        speed = 0f,
    )

    @Test
    fun `empty model configuration emits no instances for any pose or spin state`() {
        val instances = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = vehicleConfig,
            modelConfig = RaceModelConfig.EMPTY,
            pose = RaceCarPose(
                position = Vec3(4f, 1f, -7f),
                rotation = EulerYXZ(0.8, 0.2, -0.1),
                forward = Vec3(0f, 0f, 1f),
                speed = 5f,
            ),
            appliedSteer = 1f,
            wheelSpinRadians = listOf(1.0, 2.0, 3.0, 4.0),
        )

        assertTrue(instances.isEmpty())
    }

    @Test
    fun `resting suspension estimate stays inside the configured range and sets the ground plane`() {
        val wheel = JoltWheelConfig(position = Vec3(0f, -0.25f, 1.45f))
        val sag = 9.81 / (2.0 * PI * wheel.suspensionFrequencyHz).toDouble().let { it * it }
        assertEquals(
            wheel.suspensionMaxLength - sag,
            RaceTruckModelGeometry.restingSuspensionLength(wheel),
            1e-12,
        )

        assertEquals(
            wheel.suspensionMaxLength.toDouble(),
            RaceTruckModelGeometry.restingSuspensionLength(wheel, gravity = 0.0),
            1e-12,
        )
        val soft = wheel.copy(suspensionFrequencyHz = 0.1f)
        assertEquals(soft.suspensionMinLength.toDouble(), RaceTruckModelGeometry.restingSuspensionLength(soft), 1e-12)
        assertEquals(
            wheel.suspensionMinLength.toDouble(),
            RaceTruckModelGeometry.restingSuspensionLength(wheel, gravity = 1_000.0),
            1e-12,
        )

        val custom = JoltVehicleConfig(
            wheels = listOf(
                JoltWheelConfig(position = Vec3(-0.9f, -0.30f, 1.5f), radius = 0.4f),
                JoltWheelConfig(position = Vec3(0.9f, -0.20f, -1.5f), radius = 0.45f),
            ),
        )
        val expectedGround = custom.wheels.minOf { candidate ->
            candidate.position.y.toDouble() -
                RaceTruckModelGeometry.restingSuspensionLength(candidate) -
                candidate.radius.toDouble()
        }
        assertEquals(expectedGround, RaceTruckModelGeometry.bodyGroundOffsetY(custom), 1e-12)
    }

    @Test
    fun `full configuration maps body and every physics wheel with stable ids`() {
        val config = RaceModelConfig(
            body = "body.ocpk",
            wheel = "wheel.ocpk",
            wheelFront = "front.ocpk",
            wheelRear = "rear.ocpk",
        )
        val instances = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = vehicleConfig,
            modelConfig = config,
            pose = restPose,
            appliedSteer = 0f,
            wheelSpinRadians = List(4) { 0.0 },
        )

        assertEquals(
            listOf("truck-body", "truck-wheel-0", "truck-wheel-1", "truck-wheel-2", "truck-wheel-3"),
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
        for (instance in instances) {
            assertEquals(1.0, instance.scale.x)
            assertEquals(1.0, instance.scale.y)
            assertEquals(1.0, instance.scale.z)
            assertEquals("car", instance.layer)
        }

        val body = instances.first()
        assertEquals(restPose.position.x.toDouble(), body.position.x, 1e-9)
        assertEquals(restPose.position.y + defaultGroundOffset, body.position.y, 1e-9)
        assertEquals(restPose.position.z.toDouble(), body.position.z, 1e-9)
        // Model -Z forward becomes world +Z at chassis yaw zero; model +X becomes world -X.
        val bodyMatrix = testEulerYXZToMatrix(body.rotation)
        assertRotationMatrixClose(testRotationY(PI), bodyMatrix, label = "body model basis")
        val modelForward = testApply(bodyMatrix, Triple(0.0, 0.0, -1.0))
        assertEquals(0.0, modelForward.first, 1e-9)
        assertEquals(0.0, modelForward.second, 1e-9)
        assertEquals(1.0, modelForward.third, 1e-9)
        val modelRight = testApply(bodyMatrix, Triple(1.0, 0.0, 0.0))
        assertEquals(-1.0, modelRight.first, 1e-9)

        vehicleConfig.wheels.forEachIndexed { index, wheel ->
            val instance = instances[index + 1]
            val resting = RaceTruckModelGeometry.restingSuspensionLength(wheel)
            assertEquals(restPose.position.x.toDouble() + wheel.position.x.toDouble(), instance.position.x, 1e-6)
            assertEquals(
                restPose.position.y.toDouble() + wheel.position.y.toDouble() - resting,
                instance.position.y,
                1e-6,
            )
            assertEquals(restPose.position.z.toDouble() + wheel.position.z.toDouble(), instance.position.z, 1e-6)
            assertRotationMatrixClose(testRotationY(PI), testEulerYXZToMatrix(instance.rotation), label = "wheel $index")
            // Wheel bottom touches the same local plane as the body ground origin.
            assertEquals(body.position.y, instance.position.y - wheel.radius, 1e-6)
        }
    }

    @Test
    fun `partial and axle-specific configurations only emit resolved parts`() {
        val bodyOnly = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = vehicleConfig,
            modelConfig = RaceModelConfig(body = "body.ocpk"),
            pose = restPose,
            appliedSteer = 1f,
            wheelSpinRadians = emptyList(),
        )
        assertEquals(listOf("truck-body"), bodyOnly.map { it.id })
        assertEquals(listOf(RaceModelIds.TRUCK_BODY), bodyOnly.map { it.modelId })

        val frontOnly = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = vehicleConfig,
            modelConfig = RaceModelConfig(wheelFront = "front.ocpk"),
            pose = restPose,
            appliedSteer = 0f,
            wheelSpinRadians = List(4) { 0.0 },
        )
        assertEquals(listOf("truck-wheel-0", "truck-wheel-1"), frontOnly.map { it.id })
        assertTrue(frontOnly.all { it.modelId == RaceModelIds.TRUCK_WHEEL_FRONT })

        val genericWithRear = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = vehicleConfig,
            modelConfig = RaceModelConfig(wheel = "wheel.ocpk", wheelRear = "rear.ocpk"),
            pose = restPose,
            appliedSteer = 0f,
            wheelSpinRadians = List(4) { 0.0 },
        )
        assertEquals(
            listOf("truck-wheel-0", "truck-wheel-1", "truck-wheel-2", "truck-wheel-3"),
            genericWithRear.map { it.id },
        )
        assertEquals(
            listOf(
                RaceModelIds.TRUCK_WHEEL,
                RaceModelIds.TRUCK_WHEEL,
                RaceModelIds.TRUCK_WHEEL_REAR,
                RaceModelIds.TRUCK_WHEEL_REAR,
            ),
            genericWithRear.map { it.modelId },
        )

        val genericOnly = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = vehicleConfig,
            modelConfig = RaceModelConfig(wheel = "wheel.ocpk"),
            pose = restPose,
            appliedSteer = 0f,
            wheelSpinRadians = List(4) { 0.0 },
        )
        assertEquals(4, genericOnly.size)
        assertTrue(genericOnly.all { it.modelId == RaceModelIds.TRUCK_WHEEL })
    }

    @Test
    fun `wheel count follows the vehicle configuration`() {
        val sixWheelConfig = JoltVehicleConfig(
            wheels = listOf(
                JoltWheelConfig(position = Vec3(-1.05f, -0.25f, 2.1f)),
                JoltWheelConfig(position = Vec3(1.05f, -0.25f, 2.1f)),
                JoltWheelConfig(position = Vec3(-1.05f, -0.25f, 0f)),
                JoltWheelConfig(position = Vec3(1.05f, -0.25f, 0f)),
                JoltWheelConfig(position = Vec3(-1.05f, -0.25f, -1.9f)),
                JoltWheelConfig(position = Vec3(1.05f, -0.25f, -1.9f)),
            ),
        )
        val instances = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = sixWheelConfig,
            modelConfig = RaceModelConfig(wheel = "wheel.ocpk"),
            pose = restPose,
            appliedSteer = 0f,
            wheelSpinRadians = List(6) { 0.0 },
        )
        assertEquals(
            listOf(
                "truck-wheel-0",
                "truck-wheel-1",
                "truck-wheel-2",
                "truck-wheel-3",
                "truck-wheel-4",
                "truck-wheel-5",
            ),
            instances.map { it.id },
        )
        // Only wheels with position.z > 0 steer, matching Jolt's axle rule; middle wheels at z = 0
        // are neither front nor rear.
        val frontOnly = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = sixWheelConfig,
            modelConfig = RaceModelConfig(wheelFront = "front.ocpk"),
            pose = restPose,
            appliedSteer = 0f,
            wheelSpinRadians = List(6) { 0.0 },
        )
        assertEquals(listOf("truck-wheel-0", "truck-wheel-1"), frontOnly.map { it.id })
    }

    @Test
    fun `yaw rotates the body and wheel offsets by the physics chassis pose`() {
        val yaw = PI / 2.0
        val pose = RaceCarPose(
            position = Vec3(10f, 0.5f, -5f),
            rotation = EulerYXZ(yaw, 0.0, 0.0),
            forward = Vec3(1f, 0f, 0f),
            speed = 0f,
        )
        val instances = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = vehicleConfig,
            modelConfig = RaceModelConfig(body = "body.ocpk", wheel = "wheel.ocpk"),
            pose = pose,
            appliedSteer = 0f,
            wheelSpinRadians = List(4) { 0.0 },
        )
        val body = instances.first()
        val expectedBodyMatrix = testMultiply(testYXZ(yaw, 0.0, 0.0), testRotationY(PI))
        assertRotationMatrixClose(expectedBodyMatrix, testEulerYXZToMatrix(body.rotation), label = "yawed body")
        val modelForward = testApply(testEulerYXZToMatrix(body.rotation), Triple(0.0, 0.0, -1.0))
        assertEquals(1.0, modelForward.first, 1e-9, "body model -Z must follow world +X")
        assertEquals(0.0, modelForward.second, 1e-9)
        assertEquals(0.0, modelForward.third, 1e-9)

        val frontLeft = vehicleConfig.wheels.first()
        val frontLeftInstance = instances[1]
        assertEquals(10.0 + frontLeft.position.z.toDouble(), frontLeftInstance.position.x, 1e-6)
        assertEquals(
            0.5 + frontLeft.position.y.toDouble() - RaceTruckModelGeometry.restingSuspensionLength(frontLeft),
            frontLeftInstance.position.y,
            1e-6,
        )
        assertEquals(-5.0 - frontLeft.position.x.toDouble(), frontLeftInstance.position.z, 1e-6)
    }

    @Test
    fun `body rotation compensates model forward axis for nonzero pitch and roll`() {
        val yaw = 0.7
        val pitch = 0.2
        val roll = -0.15
        val pose = RaceCarPose(
            position = Vec3(0f, 1f, 0f),
            rotation = EulerYXZ(yaw, pitch, roll),
            forward = Vec3(0f, 0f, 1f),
            speed = 0f,
        )
        val body = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = vehicleConfig,
            modelConfig = RaceModelConfig(body = "body.ocpk"),
            pose = pose,
            appliedSteer = 0f,
            wheelSpinRadians = emptyList(),
        ).single()

        val expectedMatrix = testMultiply(testYXZ(yaw, pitch, roll), testRotationY(PI))
        assertRotationMatrixClose(expectedMatrix, testEulerYXZToMatrix(body.rotation), 1e-9, "pitched body")
        assertAngleEquals(yaw + PI, body.rotation.y, 1e-6, "body yaw")
        assertEquals(-pitch, body.rotation.x, 1e-9)
        assertEquals(-roll, body.rotation.z, 1e-9)
        // The decomposition must also hold for the explicit expected Euler values.
        assertRotationMatrixClose(
            expectedMatrix,
            testEulerYXZToMatrix(org.oncraft.render.api.RenderVector3(body.rotation.x, body.rotation.y, body.rotation.z)),
        )
    }

    @Test
    fun `gimbal lock Euler decomposition at plus and minus ninety degrees reconstructs the matrix`() {
        for ((yaw, pitch, roll) in listOf(
            Triple(0.7, PI / 2.0, 0.3),
            Triple(-0.4, -PI / 2.0, -0.2),
        )) {
            val expected = testYXZ(yaw, pitch, roll)
            val euler = RaceTruckModelGeometry.matrixToEulerYXZ(expected)
            assertEquals(pitch, euler.pitch, 1e-9)
            assertEquals(0.0, euler.roll, 1e-12)
            assertRotationMatrixClose(
                expected,
                testEulerYXZToMatrix(org.oncraft.render.api.RenderVector3(euler.pitch, euler.yaw, euler.roll)),
                1e-9,
                "gimbal matrix pitch=$pitch",
            )
        }
    }

    @Test
    fun `front wheels steer around local Y in the physical steering direction and rears do not steer`() {
        val maxSteer = 0.4f
        val config = JoltVehicleConfig(maxSteerAngle = maxSteer)
        val pose = RaceCarPose(
            position = Vec3(0f, 1f, 0f),
            rotation = EulerYXZ(0.3, 0.12, -0.08),
            forward = Vec3(0f, 0f, 1f),
            speed = 0f,
        )
        val spins = listOf(0.0, 1.2, -0.7, 2.0)
        val instances = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = config,
            modelConfig = RaceModelConfig(wheel = "wheel.ocpk"),
            pose = pose,
            appliedSteer = 0.5f,
            wheelSpinRadians = spins,
        )
        val physicsRotation = testYXZ(pose.rotation.yaw, pose.rotation.pitch, pose.rotation.roll)
        val modelBase = testMultiply(physicsRotation, testRotationY(PI))
        val steerAngle = -0.5 * maxSteer
        config.wheels.forEachIndexed { index, wheel ->
            val expected = if (wheel.position.z > 0f) {
                testMultiply(
                    testMultiply(modelBase, testRotationY(steerAngle)),
                    testRotationX(-spins[index]),
                )
            } else {
                testMultiply(modelBase, testRotationX(-spins[index]))
            }
            assertRotationMatrixClose(
                expected,
                testEulerYXZToMatrix(instances[index].rotation),
                1e-9,
                "wheel $index",
            )
        }
    }

    @Test
    fun `positive steer turns the front wheels to physical right and forward spin rolls the top forward`() {
        val config = JoltVehicleConfig(maxSteerAngle = 0.5f)
        val pose = RaceCarPose(
            position = Vec3(0f, 0f, 0f),
            rotation = EulerYXZ(0.0, 0.0, 0.0),
            forward = Vec3(0f, 0f, 1f),
            speed = 0f,
        )
        val steered = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = config,
            modelConfig = RaceModelConfig(wheel = "wheel.ocpk"),
            pose = pose,
            appliedSteer = 1f,
            wheelSpinRadians = List(4) { 0.0 },
        )
        val frontMatrix = testEulerYXZToMatrix(steered[0].rotation)
        val frontForward = testApply(frontMatrix, Triple(0.0, 0.0, -1.0))
        // Physics forward is chassis +Z, so physical right is forward x up = -X.
        assertTrue(frontForward.first < -sin(0.49), "positive steer must aim model forward toward -X: $frontForward")
        assertEquals(0.0, frontForward.second, 1e-9)
        assertTrue(frontForward.third > 0.8, "steered wheel should still point forward: $frontForward")

        val rearMatrix = testEulerYXZToMatrix(steered[2].rotation)
        val rearForward = testApply(rearMatrix, Triple(0.0, 0.0, -1.0))
        assertEquals(0.0, rearForward.first, 1e-9, "rear wheels must not steer")
        assertEquals(1.0, rearForward.third, 1e-9)

        val rolled = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = config,
            modelConfig = RaceModelConfig(wheel = "wheel.ocpk"),
            pose = pose,
            appliedSteer = 0f,
            wheelSpinRadians = listOf(PI / 2.0, 0.0, 0.0, 0.0),
        )
        val top = testApply(testEulerYXZToMatrix(rolled[0].rotation), Triple(0.0, 1.0, 0.0))
        assertTrue(top.third > 0.99, "positive forward spin must roll the top toward world +Z: $top")
        assertEquals(0.0, top.second, 1e-9)
    }

    @Test
    fun `non-finite steering and spin values are ignored safely`() {
        val instance = assertNotNull(
            RaceTruckModelGeometry.modelInstances(
                vehicleConfig = vehicleConfig,
                modelConfig = RaceModelConfig(wheel = "wheel.ocpk"),
                pose = restPose,
                appliedSteer = Float.NaN,
                wheelSpinRadians = listOf(Double.NaN, Double.POSITIVE_INFINITY, 0.0, -0.5),
            ).firstOrNull(),
        )
        val matrix = testEulerYXZToMatrix(instance.rotation)
        assertTrue(matrix.all { it.isFinite() })
        assertRotationMatrixClose(testRotationY(PI), matrix, 1e-9)
    }
}
