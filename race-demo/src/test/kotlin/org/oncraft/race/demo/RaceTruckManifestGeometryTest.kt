package org.oncraft.race.demo

import org.junit.jupiter.api.Test
import org.oncraft.physics.jolt.JoltVehicleConfig
import org.oncraft.physics.jolt.Vec3
import kotlin.math.PI
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RaceTruckManifestGeometryTest {
    private val vehicleConfig = JoltVehicleConfig()
    private val restPose = RaceCarPose(
        position = Vec3(1f, 2f, 3f),
        rotation = EulerYXZ(0.0, 0.0, 0.0),
        forward = Vec3(0f, 0f, 1f),
        speed = 0f,
    )

    @Test
    fun `manifest wheels are body origin plus body rotation times manifest centers`() {
        val manifest = RaceTruckManifestLoader.parse(
            """
            {
              "wheelModels": [
                {"file": "front.glb", "axle": "front", "side": "left", "bounds": {"min": [-0.1, -0.55, -0.55], "max": [0.1, 0.55, 0.55]}},
                {"file": "rear.glb", "axle": "rear", "side": "left", "bounds": {"min": [-0.1, -0.45, -0.45], "max": [0.1, 0.45, 0.45]}}
              ],
              "wheels": [
                {"index": 10, "axle": "front", "center": [1.05, 0.5, -4.0], "model": "front.glb"},
                {"index": 4, "axle": "rear", "center": [-0.95, 0.48, 2.5], "model": "rear.glb", "steered": false},
                {"index": 9, "axle": "front", "center": [-1.05, 0.52, -3.5], "model": "front.glb"}
              ]
            }
            """.trimIndent(),
        )
        val pose = RaceCarPose(
            position = Vec3(3f, 1f, -2f),
            rotation = EulerYXZ(0.6, 0.15, -0.1),
            forward = Vec3(0f, 0f, 1f),
            speed = 4f,
        )
        val pathsOnly = RaceModelConfig(
            body = "body.ocpk",
            wheel = "wheel.ocpk",
            wheelFront = "front.ocpk",
            wheelRear = "rear.ocpk",
        )
        val manifestConfig = pathsOnly.copy(manifest = manifest)

        val fallback = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = vehicleConfig,
            modelConfig = pathsOnly,
            pose = pose,
            appliedSteer = 0f,
            wheelSpinRadians = List(vehicleConfig.wheels.size) { 0.0 },
        )
        val instances = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = vehicleConfig,
            modelConfig = manifestConfig,
            pose = pose,
            appliedSteer = 0f,
            wheelSpinRadians = List(manifest.wheels.size) { 0.0 },
        )

        assertEquals(
            listOf("truck-body", "truck-wheel-10", "truck-wheel-4", "truck-wheel-9"),
            instances.map { it.id },
        )
        assertEquals(
            listOf(
                RaceModelIds.TRUCK_BODY,
                RaceModelIds.TRUCK_WHEEL_FRONT,
                RaceModelIds.TRUCK_WHEEL_REAR,
                RaceModelIds.TRUCK_WHEEL_FRONT,
            ),
            instances.map { it.modelId },
        )

        val body = instances.first()
        val fallbackBody = fallback.first()
        assertEquals(fallbackBody.position.x, body.position.x, 1e-9)
        assertEquals(fallbackBody.position.y, body.position.y, 1e-9)
        assertEquals(fallbackBody.position.z, body.position.z, 1e-9)
        assertRotationMatrixClose(
            testEulerYXZToMatrix(fallbackBody.rotation),
            testEulerYXZToMatrix(body.rotation),
            1e-9,
            "manifest body pose must match physics body pose",
        )

        val chassis = testYXZ(pose.rotation.yaw, pose.rotation.pitch, pose.rotation.roll)
        val expectedBodyMatrix = testMultiply(chassis, testRotationY(PI))
        val bodyMatrix = testEulerYXZToMatrix(body.rotation)
        assertRotationMatrixClose(expectedBodyMatrix, bodyMatrix, 1e-9, "manifest body rotation")
        val expectedBodyPosition = testApply(
            chassis,
            Triple(0.0, RaceTruckModelGeometry.bodyGroundOffsetY(vehicleConfig), 0.0),
        )
        assertEquals(pose.position.x + expectedBodyPosition.first, body.position.x, 1e-9)
        assertEquals(pose.position.y + expectedBodyPosition.second, body.position.y, 1e-9)
        assertEquals(pose.position.z + expectedBodyPosition.third, body.position.z, 1e-9)

        manifest.wheels.forEachIndexed { index, wheel ->
            val offset = testApply(bodyMatrix, Triple(wheel.center.x, wheel.center.y, wheel.center.z))
            val actual = instances[index + 1]
            assertEquals(body.position.x + offset.first, actual.position.x, 1e-9, "wheel $index x")
            assertEquals(body.position.y + offset.second, actual.position.y, 1e-9, "wheel $index y")
            assertEquals(body.position.z + offset.third, actual.position.z, 1e-9, "wheel $index z")
            assertRotationMatrixClose(
                bodyMatrix,
                testEulerYXZToMatrix(actual.rotation),
                1e-9,
                "unrotated manifest wheel $index",
            )
        }
    }

    @Test
    fun `manifest model resolution falls back to generic and skips unconfigured axles`() {
        val manifest = twoWheelManifest()

        val generic = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = vehicleConfig,
            modelConfig = RaceModelConfig(wheel = "wheel.ocpk", manifest = manifest),
            pose = restPose,
            appliedSteer = 0f,
            wheelSpinRadians = List(2) { 0.0 },
        )
        assertEquals(listOf("truck-wheel-0", "truck-wheel-1"), generic.map { it.id })
        assertEquals(
            listOf(RaceModelIds.TRUCK_WHEEL, RaceModelIds.TRUCK_WHEEL),
            generic.map { it.modelId },
        )

        val frontOnly = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = vehicleConfig,
            modelConfig = RaceModelConfig(wheelFront = "front.ocpk", manifest = manifest),
            pose = restPose,
            appliedSteer = 0f,
            wheelSpinRadians = List(2) { 0.0 },
        )
        assertEquals(listOf("truck-wheel-0"), frontOnly.map { it.id })
        assertEquals(listOf(RaceModelIds.TRUCK_WHEEL_FRONT), frontOnly.map { it.modelId })

        val rearOnly = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = vehicleConfig,
            modelConfig = RaceModelConfig(wheelRear = "rear.ocpk", manifest = manifest),
            pose = restPose,
            appliedSteer = 0f,
            wheelSpinRadians = List(2) { 0.0 },
        )
        assertEquals(listOf("truck-wheel-1"), rearOnly.map { it.id })
        assertEquals(listOf(RaceModelIds.TRUCK_WHEEL_REAR), rearOnly.map { it.modelId })

        val bothAxles = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = vehicleConfig,
            modelConfig = RaceModelConfig(
                wheelFront = "front.ocpk",
                wheelRear = "rear.ocpk",
                manifest = manifest,
            ),
            pose = restPose,
            appliedSteer = 0f,
            wheelSpinRadians = List(2) { 0.0 },
        )
        assertEquals(
            listOf(RaceModelIds.TRUCK_WHEEL_FRONT, RaceModelIds.TRUCK_WHEEL_REAR),
            bothAxles.map { it.modelId },
        )
    }

    @Test
    fun `manifest wheel model ids resolve from referenced wheelModels axle and side with fallbacks`() {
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
        fun instancesFor(config: RaceModelConfig) = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = vehicleConfig,
            modelConfig = config,
            pose = restPose,
            appliedSteer = 0f,
            wheelSpinRadians = List(4) { 0.0 },
        )

        val full = instancesFor(
            RaceModelConfig(
                wheel = "generic.ocpk",
                wheelFront = "front.ocpk",
                wheelRear = "rear.ocpk",
                wheelFrontRight = "front-right.ocpk",
                wheelRearRight = "rear-right.ocpk",
                manifest = manifest,
            ),
        )
        assertEquals(listOf("truck-wheel-0", "truck-wheel-1", "truck-wheel-2", "truck-wheel-3"), full.map { it.id })
        assertEquals(
            listOf(
                RaceModelIds.TRUCK_WHEEL_FRONT,
                RaceModelIds.TRUCK_WHEEL_FRONT_RIGHT,
                RaceModelIds.TRUCK_WHEEL_REAR,
                RaceModelIds.TRUCK_WHEEL_REAR_RIGHT,
            ),
            full.map { it.modelId },
        )

        val legacyAxles = instancesFor(
            RaceModelConfig(
                wheel = "generic.ocpk",
                wheelFront = "front.ocpk",
                wheelRear = "rear.ocpk",
                manifest = manifest,
            ),
        )
        assertEquals(
            listOf(
                RaceModelIds.TRUCK_WHEEL_FRONT,
                RaceModelIds.TRUCK_WHEEL_FRONT,
                RaceModelIds.TRUCK_WHEEL_REAR,
                RaceModelIds.TRUCK_WHEEL_REAR,
            ),
            legacyAxles.map { it.modelId },
        )

        val generic = instancesFor(RaceModelConfig(wheel = "generic.ocpk", manifest = manifest))
        assertEquals(4, generic.size)
        assertTrue(generic.all { it.modelId == RaceModelIds.TRUCK_WHEEL })

        val rightWithGeneric = instancesFor(
            RaceModelConfig(
                wheel = "generic.ocpk",
                wheelFrontRight = "front-right.ocpk",
                wheelRearRight = "rear-right.ocpk",
                manifest = manifest,
            ),
        )
        assertEquals(
            listOf(
                RaceModelIds.TRUCK_WHEEL,
                RaceModelIds.TRUCK_WHEEL_FRONT_RIGHT,
                RaceModelIds.TRUCK_WHEEL,
                RaceModelIds.TRUCK_WHEEL_REAR_RIGHT,
            ),
            rightWithGeneric.map { it.modelId },
        )

        val rightOnly = instancesFor(
            RaceModelConfig(
                wheelFrontRight = "front-right.ocpk",
                wheelRearRight = "rear-right.ocpk",
                manifest = manifest,
            ),
        )
        assertEquals(listOf("truck-wheel-1", "truck-wheel-3"), rightOnly.map { it.id })
        assertEquals(
            listOf(RaceModelIds.TRUCK_WHEEL_FRONT_RIGHT, RaceModelIds.TRUCK_WHEEL_REAR_RIGHT),
            rightOnly.map { it.modelId },
        )
    }

    @Test
    fun `manifest per-wheel local quaternion is applied rightmost without moving the wheel center`() {
        val manifest = RaceTruckManifestLoader.parse(
            """
            {
              "wheelModels": [
                {"file": "front.glb", "axle": "front", "side": "left", "bounds": {"min": [-0.1, -0.55, -0.55], "max": [0.1, 0.55, 0.55]}}
              ],
              "wheels": [
                {
                  "index": 0,
                  "center": [0.9, 0.5, -2.0],
                  "steered": true,
                  "model": "front.glb",
                  "rotation": [0, 0.7071067811865476, 0, 0.7071067811865476]
                }
              ]
            }
            """.trimIndent(),
        )
        val config = JoltVehicleConfig(maxSteerAngle = 0.4f)
        val pose = RaceCarPose(
            position = Vec3(1f, 2f, 3f),
            rotation = EulerYXZ(0.3, 0.12, -0.08),
            forward = Vec3(0f, 0f, 1f),
            speed = 0f,
        )
        val appliedSteer = 0.5f
        val spin = 0.7
        val instance = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = config,
            modelConfig = RaceModelConfig(wheelFront = "front.ocpk", manifest = manifest),
            pose = pose,
            appliedSteer = appliedSteer,
            wheelSpinRadians = listOf(spin),
        ).single()

        val physicsRotation = testYXZ(pose.rotation.yaw, pose.rotation.pitch, pose.rotation.roll)
        val modelBase = testMultiply(physicsRotation, testRotationY(PI))
        val steerAngle = -appliedSteer * config.maxSteerAngle.toDouble()
        val expectedRotation = testMultiply(
            testMultiply(
                testMultiply(modelBase, testRotationY(steerAngle)),
                testRotationX(-spin),
            ),
            testRotationY(PI / 2.0),
        )
        assertRotationMatrixClose(
            expectedRotation,
            testEulerYXZToMatrix(instance.rotation),
            1e-9,
            "local quaternion applied rightmost",
        )

        val groundOffset = RaceTruckModelGeometry.bodyGroundOffsetY(config)
        val bodyPosition = testApply(physicsRotation, Triple(0.0, groundOffset, 0.0))
        val centerOffset = testApply(modelBase, Triple(0.9, 0.5, -2.0))
        assertEquals(pose.position.x + bodyPosition.first + centerOffset.first, instance.position.x, 1e-9)
        assertEquals(pose.position.y + bodyPosition.second + centerOffset.second, instance.position.y, 1e-9)
        assertEquals(pose.position.z + bodyPosition.third + centerOffset.third, instance.position.z, 1e-9)
    }

    @Test
    fun `only steered manifest wheels steer and spin uses manifest list positions`() {
        val manifest = RaceTruckManifestLoader.parse(
            """
            {
              "wheels": [
                {"index": 11, "axle": "front", "center": [0.9, 0.5, -2.0]},
                {"index": 3, "axle": "rear", "center": [-0.9, 0.5, 2.0]},
                {"index": 5, "axle": "front", "center": [0.9, 0.5, 3.0], "steered": false}
              ]
            }
            """.trimIndent(),
        )
        val config = JoltVehicleConfig(maxSteerAngle = 0.4f)
        val pose = RaceCarPose(
            position = Vec3(0f, 1f, 0f),
            rotation = EulerYXZ(0.3, 0.12, -0.08),
            forward = Vec3(0f, 0f, 1f),
            speed = 0f,
        )
        val spins = listOf(0.4, -0.9, 1.3)
        val instances = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = config,
            modelConfig = RaceModelConfig(wheel = "wheel.ocpk", manifest = manifest),
            pose = pose,
            appliedSteer = 0.5f,
            wheelSpinRadians = spins,
        )
        val physicsRotation = testYXZ(pose.rotation.yaw, pose.rotation.pitch, pose.rotation.roll)
        val modelBase = testMultiply(physicsRotation, testRotationY(PI))
        val steerAngle = -0.5 * config.maxSteerAngle
        val steered = listOf(true, false, false)
        manifest.wheels.forEachIndexed { index, _ ->
            val expected = testMultiply(
                testMultiply(
                    modelBase,
                    if (steered[index]) testRotationY(steerAngle) else testRotationY(0.0),
                ),
                testRotationX(-spins[index]),
            )
            assertRotationMatrixClose(
                expected,
                testEulerYXZToMatrix(instances[index].rotation),
                1e-9,
                "manifest wheel list position $index",
            )
        }
        // Explicit steered=false on axle "front" must not steer.
        val nonSteeredMatrix = testEulerYXZToMatrix(instances[2].rotation)
        val withoutSteer = testMultiply(modelBase, testRotationX(-spins[2]))
        assertRotationMatrixClose(nonSteeredMatrix, withoutSteer, 1e-9, "explicit non-steered front")
    }

    @Test
    fun `manifest wheel radius prefers bounds then center height then config radius`() {
        val manifest = RaceTruckManifestLoader.parse(
            """
            {
              "wheelModels": [
                {"file": "bounded.glb", "axle": "front", "side": "left", "bounds": {"min": [-0.1, -0.55, -0.55], "max": [0.1, 0.45, 0.55]}},
                {"file": "zero.glb", "axle": "rear", "side": "right", "bounds": {"min": [-0.1, 0.0, -0.1], "max": [0.1, 0.0, 0.1]}}
              ],
              "wheels": [
                {"center": [0, 0.7, 0], "model": "bounded.glb"},
                {"center": [0, -0.52, 0]},
                {"center": [0, 0.0, 0], "model": "zero.glb"}
              ]
            }
            """.trimIndent(),
        )
        val customVehicle = JoltVehicleConfig(
            wheels = JoltVehicleConfig().wheels.map { it.copy(radius = 0.42f) },
        )

        assertEquals(
            0.55,
            RaceTruckModelGeometry.manifestWheelRadius(customVehicle, manifest, manifest.wheels[0]),
            1e-12,
        )
        assertEquals(
            0.52,
            RaceTruckModelGeometry.manifestWheelRadius(customVehicle, manifest, manifest.wheels[1]),
            1e-12,
        )
        assertEquals(
            0.42f.toDouble(),
            RaceTruckModelGeometry.manifestWheelRadius(customVehicle, manifest, manifest.wheels[2]),
            1e-12,
        )
        assertEquals(
            listOf(0.55, 0.52, 0.42f.toDouble()),
            RaceTruckModelGeometry.wheelSpinRadii(
                customVehicle,
                RaceModelConfig(wheel = "wheel.ocpk", manifest = manifest),
            ).toList(),
        )
    }

    @Test
    fun `manifest spin state is sized to the larger of manifest and physics wheels`() {
        val oneWheel = RaceTruckManifestLoader.parse(
            """{"wheels": [{"center": [0, 0.5, 0]}]}""",
        )
        assertEquals(
            4,
            RaceTruckModelGeometry.wheelSpinCount(
                vehicleConfig,
                RaceModelConfig(wheel = "wheel.ocpk", manifest = oneWheel),
            ),
        )

        val sixWheelsJson = (0 until 6).joinToString(prefix = "[", postfix = "]") { index ->
            """{"center": [0, 0.5, ${index - 3}]}"""
        }
        val sixWheelManifest = RaceTruckManifestLoader.parse("""{"wheels": $sixWheelsJson}""")
        assertEquals(
            6,
            RaceTruckModelGeometry.wheelSpinCount(
                vehicleConfig,
                RaceModelConfig(wheel = "wheel.ocpk", manifest = sixWheelManifest),
            ),
        )
        assertEquals(
            4,
            RaceTruckModelGeometry.wheelSpinCount(
                vehicleConfig,
                RaceModelConfig(wheel = "wheel.ocpk"),
            ),
        )
    }

    @Test
    fun `manifest without model paths emits nothing while null manifest keeps physics layout`() {
        val manifest = twoWheelManifest()
        val manifestOnlyInstances = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = vehicleConfig,
            modelConfig = RaceModelConfig(manifest = manifest),
            pose = restPose,
            appliedSteer = 1f,
            wheelSpinRadians = listOf(0.5, 1.0),
        )
        assertTrue(manifestOnlyInstances.isEmpty())

        val fallback = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = vehicleConfig,
            modelConfig = RaceModelConfig(body = "body.ocpk", wheel = "wheel.ocpk"),
            pose = restPose,
            appliedSteer = 0f,
            wheelSpinRadians = List(4) { 0.0 },
        )
        assertEquals(
            listOf("truck-body", "truck-wheel-0", "truck-wheel-1", "truck-wheel-2", "truck-wheel-3"),
            fallback.map { it.id },
        )

        val withManifest = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = vehicleConfig,
            modelConfig = RaceModelConfig(
                body = "body.ocpk",
                wheel = "wheel.ocpk",
                manifest = manifest,
            ),
            pose = restPose,
            appliedSteer = 0f,
            wheelSpinRadians = List(2) { 0.0 },
        )
        assertEquals(
            listOf("truck-body", "truck-wheel-0", "truck-wheel-1"),
            withManifest.map { it.id },
        )
    }

    private fun twoWheelManifest(): RaceTruckManifest = RaceTruckManifestLoader.parse(
        """
        {
          "wheels": [
            {"index": 0, "axle": "front", "center": [0.9, 0.5, -2.0], "steered": true},
            {"index": 1, "axle": "rear", "center": [-0.9, 0.5, 2.0], "steered": false}
          ]
        }
        """.trimIndent(),
    )
}
