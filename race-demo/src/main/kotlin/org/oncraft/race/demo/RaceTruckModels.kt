package org.oncraft.race.demo

import org.oncraft.physics.jolt.JoltVehicleConfig
import org.oncraft.physics.jolt.JoltWheelConfig
import org.oncraft.physics.jolt.Vec3
import org.oncraft.render.api.RenderModelInstance
import org.oncraft.render.api.RenderVector3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Builds the optional imported truck model instances for the physics-driven player car.
 *
 * ## Frames and conventions
 *
 * The Jolt chassis frame has `+Z` forward, `+Y` up and `-X` to the physical right (for a
 * right-handed frame `forward x up = right`). The imported model contract is `-Z` forward,
 * `+Y` up and `+X` right, so the model-to-chassis basis change is `M = Ry(PI)`:
 * model `-Z` maps to chassis `+Z`, model `+X` maps to chassis `-X`.
 *
 * Render rotations are column-vector YXZ Euler triples `(yaw, pitch, roll)` composing as
 * `R = Ry(yaw) * Rx(pitch) * Rz(roll)`, matching [quatToEulerYXZ] and the native client's
 * `Quat::from_euler(EulerRot::YXZ, yaw, pitch, roll)`. If the physics chassis pose is
 * `R_phys = Ry(yaw) * Rx(pitch) * Rz(roll)`, the body model rotation is
 * `R_phys * Ry(PI) = Ry(yaw + PI) * Rx(-pitch) * Rz(-roll)` (away from gimbal lock).
 *
 * - Body instance: origin on the ground under the truck origin, metres, scale 1.
 * - Wheel instances: one per configured physics wheel, model origin at the wheel centre,
 *   same model axes, axle along model `X` (`M * X_model = -X_chassis`).
 * - Wheel position is the chassis pose transformed local wheel-centre offset. The Jolt
 *   suspension direction is chassis `-Y` (`JoltPhysicsWorld.createWheelSettings`), so the
 *   offset drops from the wheel hardpoint by a config-derived resting suspension length.
 *   Jolt does not expose a public wheel-suspension query yet, so this is a static
 *   approximation: default settings settle within roughly 1 cm of the real wheel centre.
 * - Front wheels are the physics wheels with `position.z > 0` (the same rule Jolt uses for
 *   its steering angle). Positive physics steer input turns the chassis to its physical right;
 *   a positive rotation about chassis `+Y` turns `+Z` towards chassis `+X` (physical left), so
 *   the visual front-wheel steering angle is `-appliedSteer * maxSteerAngle`.
 * - Wheel rolling is accumulated deterministically by [RaceDemoSimulation] as
 *   `spin += forwardSpeed / radius * dt` (positive when rolling forward). In the model frame
 *   forward rolling is a negative rotation about model `+X`, so the applied rotation is
 *   `Rx(-spin)`; the top of the wheel then moves in the vehicle's forward direction.
 * - Wheel orientation is `R_body * Ry(steer) * Rx(-spin)` (front steering only).
 *
 * ## Manifest mode
 *
 * When [RaceModelConfig.manifest] is present, wheel instances no longer follow the physics
 * wheel layout. The body origin/rotation stay exactly as above, and each manifest wheel's
 * `center` (model frame, origin on the body model ground origin) is transformed by the body
 * model rotation and body world origin:
 * `wheelWorld = bodyWorld + R_body * center`. Model id resolution uses the referenced
 * `wheelModels[]` entry's axle+side (`truck_wheel_front`/`truck_wheel_front_right` for front
 * left/right, `truck_wheel_rear`/`truck_wheel_rear_right` for rear left/right) with the
 * generic fallback precedence in [RaceModelConfig.manifestWheelModelId]. Steering follows the
 * manifest wheel's `steered` flag, and spin uses the manifest wheel radius (from the resolved
 * `wheelModels[]` entry's bounds, falling back to `abs(center.y)` then the physics config
 * radius). The exporter's per-wheel local quaternion is applied on the right of the wheel
 * rotation: `q_world = q_body * q_steer * q_spin * q_wheel_local` (equivalently
 * `R_body * Ry(steer) * Rx(-spin) * R_q_wheel_local`). Instance ids keep the manifest wheel
 * `index` (`truck-wheel-<index>`) and spin is read by manifest list position. Entries whose
 * resolved wheel model id has no configured asset path are skipped. A manifest without any
 * body/wheel model path emits nothing.
 *
 * Only parts configured in [RaceModelConfig] emit instances; an empty config returns an empty
 * list and leaves the legacy snapshot unchanged.
 */
internal object RaceTruckModelGeometry {
    const val BODY_INSTANCE_ID: String = "truck-body"
    const val WHEEL_INSTANCE_ID_PREFIX: String = "truck-wheel-"

    /** Optional tag on the instances; the renderer ignores it, matching the `car` entity. */
    const val LAYER: String = "car"

    /** Default gravity acceleration from `JoltPhysicsConfig`. */
    const val GRAVITY: Double = 9.81

    /** Last-resort visual wheel radius if bounds, center height and config radius are unusable. */
    const val DEFAULT_WHEEL_RADIUS: Double = 0.35

    /**
     * Approximate suspension length at rest for one wheel: maximum length minus the static
     * sag `g / (2 * pi * frequency)^2`, clamped to the configured suspension range.
     */
    fun restingSuspensionLength(
        wheel: JoltWheelConfig,
        gravity: Double = GRAVITY,
    ): Double {
        val angularFrequency = 2.0 * PI * wheel.suspensionFrequencyHz.toDouble()
        val staticSag = gravity / (angularFrequency * angularFrequency)
        return (wheel.suspensionMaxLength.toDouble() - staticSag)
            .coerceIn(
                wheel.suspensionMinLength.toDouble(),
                wheel.suspensionMaxLength.toDouble(),
            )
    }

    /**
     * Chassis-local Y of the model ground origin: the lowest wheel contact plane under the
     * chassis at rest, so the body model origin and the wheel bottoms share one plane.
     */
    fun bodyGroundOffsetY(
        vehicleConfig: JoltVehicleConfig,
        gravity: Double = GRAVITY,
    ): Double = vehicleConfig.wheels.minOf { wheel ->
        wheel.position.y.toDouble() -
            restingSuspensionLength(wheel, gravity) -
            wheel.radius.toDouble()
    }

    /**
     * Visual rolling radius for one manifest wheel: model bounds by wheel `model` filename
     * (`max(|min.y|, |max.y|)`), then `abs(center.y)`, then the physics vehicle wheel radius.
     */
    fun manifestWheelRadius(
        vehicleConfig: JoltVehicleConfig,
        manifest: RaceTruckManifest,
        wheel: RaceManifestWheel,
    ): Double {
        val boundsRadius = manifest.boundsFor(wheel.modelFile)?.wheelRadius
        if (boundsRadius != null && boundsRadius.isFinite() && boundsRadius > 0.0) {
            return boundsRadius
        }
        val centerRadius = abs(wheel.center.y)
        if (centerRadius.isFinite() && centerRadius > 0.0) {
            return centerRadius
        }
        val configRadius = vehicleConfig.wheels.firstOrNull()?.radius?.toDouble()
        return if (configRadius != null && configRadius.isFinite() && configRadius > 0.0) {
            configRadius
        } else {
            DEFAULT_WHEEL_RADIUS
        }
    }

    /** Spin state size: max(manifest wheels, physics wheels) in manifest mode, else physics wheels. */
    fun wheelSpinCount(
        vehicleConfig: JoltVehicleConfig,
        modelConfig: RaceModelConfig,
    ): Int {
        val manifest = modelConfig.manifest
        return if (manifest != null) {
            maxOf(manifest.wheels.size, vehicleConfig.wheels.size)
        } else {
            vehicleConfig.wheels.size
        }
    }

    /** Per-spin-slot visual rolling radius used to accumulate deterministic wheel spin. */
    fun wheelSpinRadii(
        vehicleConfig: JoltVehicleConfig,
        modelConfig: RaceModelConfig,
    ): DoubleArray {
        val manifest = modelConfig.manifest
        return if (manifest != null) {
            DoubleArray(manifest.wheels.size) { index ->
                manifestWheelRadius(vehicleConfig, manifest, manifest.wheels[index])
            }
        } else {
            DoubleArray(vehicleConfig.wheels.size) { index ->
                vehicleConfig.wheels[index].radius.toDouble()
            }
        }
    }

    fun modelInstances(
        vehicleConfig: JoltVehicleConfig,
        modelConfig: RaceModelConfig,
        pose: RaceCarPose,
        appliedSteer: Float,
        wheelSpinRadians: List<Double>,
    ): List<RenderModelInstance> {
        if (modelConfig.isEmpty) {
            return emptyList()
        }
        val manifest = modelConfig.manifest
        if (manifest != null) {
            require(wheelSpinRadians.isEmpty() || wheelSpinRadians.size >= manifest.wheels.size) {
                "wheelSpinRadians must be empty or contain at least ${manifest.wheels.size} entries"
            }
            return manifestModelInstances(
                vehicleConfig = vehicleConfig,
                modelConfig = modelConfig,
                manifest = manifest,
                pose = pose,
                appliedSteer = appliedSteer,
                wheelSpinRadians = wheelSpinRadians,
            )
        }
        require(wheelSpinRadians.isEmpty() || wheelSpinRadians.size == vehicleConfig.wheels.size) {
            "wheelSpinRadians must be empty or match the configured wheel count"
        }

        val chassisRotation = rotationYXZ(pose.rotation)
        val modelBaseRotation = multiply(chassisRotation, rotationY(PI))
        val instances = ArrayList<RenderModelInstance>(1 + vehicleConfig.wheels.size)

        val bodyPath = modelConfig.body
        if (bodyPath != null) {
            val bodyPosition = bodyWorldPosition(vehicleConfig, pose, chassisRotation)
            instances += instance(
                id = BODY_INSTANCE_ID,
                modelId = RaceModelIds.TRUCK_BODY,
                position = bodyPosition,
                rotation = matrixToEulerYXZ(modelBaseRotation),
            )
        }

        val steer = clampedSteer(appliedSteer)
        for ((index, wheel) in vehicleConfig.wheels.withIndex()) {
            val front = wheel.position.z > 0f
            val modelId = modelConfig.wheelModelId(front) ?: continue
            val restingSuspension = restingSuspensionLength(wheel)
            val wheelPosition = transformPoint(
                origin = pose.position,
                rotation = chassisRotation,
                localX = wheel.position.x.toDouble(),
                localY = wheel.position.y.toDouble() - restingSuspension,
                localZ = wheel.position.z.toDouble(),
            )
            val steerAngle = if (front) -steer * vehicleConfig.maxSteerAngle.toDouble() else 0.0
            val spin = wheelSpinRadians.getOrElse(index) { 0.0 }
                .takeIf { it.isFinite() }
                ?: 0.0
            val wheelRotation = multiply(
                multiply(modelBaseRotation, rotationY(steerAngle)),
                rotationX(-spin),
            )
            instances += instance(
                id = "$WHEEL_INSTANCE_ID_PREFIX$index",
                modelId = modelId,
                position = wheelPosition,
                rotation = matrixToEulerYXZ(wheelRotation),
            )
        }
        return instances
    }

    private fun manifestModelInstances(
        vehicleConfig: JoltVehicleConfig,
        modelConfig: RaceModelConfig,
        manifest: RaceTruckManifest,
        pose: RaceCarPose,
        appliedSteer: Float,
        wheelSpinRadians: List<Double>,
    ): List<RenderModelInstance> {
        val chassisRotation = rotationYXZ(pose.rotation)
        val modelBaseRotation = multiply(chassisRotation, rotationY(PI))
        val instances = ArrayList<RenderModelInstance>(1 + manifest.wheels.size)
        val bodyPosition = bodyWorldPosition(vehicleConfig, pose, chassisRotation)

        if (modelConfig.body != null) {
            instances += instance(
                id = BODY_INSTANCE_ID,
                modelId = RaceModelIds.TRUCK_BODY,
                position = bodyPosition,
                rotation = matrixToEulerYXZ(modelBaseRotation),
            )
        }

        val steer = clampedSteer(appliedSteer)
        for ((spinIndex, wheel) in manifest.wheels.withIndex()) {
            val front = wheel.steered
            val modelId = if (wheel.modelFile != null) {
                val wheelModel = requireNotNull(manifest.modelFor(wheel.modelFile)) {
                    "Manifest wheel ${wheel.index} references unknown model '${wheel.modelFile}'"
                }
                modelConfig.manifestWheelModelId(wheelModel) ?: continue
            } else {
                modelConfig.wheelModelId(front) ?: continue
            }
            val wheelPosition = transformPoint(
                origin = bodyPosition,
                rotation = modelBaseRotation,
                localX = wheel.center.x,
                localY = wheel.center.y,
                localZ = wheel.center.z,
            )
            val steerAngle = if (front) -steer * vehicleConfig.maxSteerAngle.toDouble() else 0.0
            val spin = wheelSpinRadians.getOrElse(spinIndex) { 0.0 }
                .takeIf { it.isFinite() }
                ?: 0.0
            val wheelRotation = multiply(
                multiply(
                    multiply(modelBaseRotation, rotationY(steerAngle)),
                    rotationX(-spin),
                ),
                rotationQuaternion(wheel.rotation),
            )
            instances += instance(
                id = "$WHEEL_INSTANCE_ID_PREFIX${wheel.index}",
                modelId = modelId,
                position = wheelPosition,
                rotation = matrixToEulerYXZ(wheelRotation),
            )
        }
        return instances
    }

    private fun bodyWorldPosition(
        vehicleConfig: JoltVehicleConfig,
        pose: RaceCarPose,
        chassisRotation: DoubleArray,
    ): RenderVector3 = transformPoint(
        origin = pose.position,
        rotation = chassisRotation,
        localX = 0.0,
        localY = bodyGroundOffsetY(vehicleConfig),
        localZ = 0.0,
    )

    private fun clampedSteer(appliedSteer: Float): Double =
        if (appliedSteer.isFinite()) {
            appliedSteer.coerceIn(-1f, 1f).toDouble()
        } else {
            0.0
        }

    private fun instance(
        id: String,
        modelId: String,
        position: RenderVector3,
        rotation: EulerYXZ,
    ): RenderModelInstance = RenderModelInstance(
        id = id,
        modelId = modelId,
        position = position,
        rotation = RenderVector3(
            x = rotation.pitch,
            y = rotation.yaw,
            z = rotation.roll,
        ),
        scale = RenderVector3(1.0, 1.0, 1.0),
        layer = LAYER,
    )

    private fun transformPoint(
        origin: Vec3,
        rotation: DoubleArray,
        localX: Double,
        localY: Double,
        localZ: Double,
    ): RenderVector3 = transformPoint(
        origin = RenderVector3(
            x = origin.x.toDouble(),
            y = origin.y.toDouble(),
            z = origin.z.toDouble(),
        ),
        rotation = rotation,
        localX = localX,
        localY = localY,
        localZ = localZ,
    )

    private fun transformPoint(
        origin: RenderVector3,
        rotation: DoubleArray,
        localX: Double,
        localY: Double,
        localZ: Double,
    ): RenderVector3 = RenderVector3(
        x = origin.x +
            rotation[0] * localX + rotation[1] * localY + rotation[2] * localZ,
        y = origin.y +
            rotation[3] * localX + rotation[4] * localY + rotation[5] * localZ,
        z = origin.z +
            rotation[6] * localX + rotation[7] * localY + rotation[8] * localZ,
    )

    /** Row-major 3x3 matrix for `R = Ry(yaw) * Rx(pitch) * Rz(roll)`. */
    internal fun rotationYXZ(euler: EulerYXZ): DoubleArray = multiply(
        rotationY(euler.yaw),
        multiply(rotationX(euler.pitch), rotationZ(euler.roll)),
    )

    internal fun rotationX(angle: Double): DoubleArray {
        val c = cos(angle)
        val s = sin(angle)
        return doubleArrayOf(
            1.0, 0.0, 0.0,
            0.0, c, -s,
            0.0, s, c,
        )
    }

    internal fun rotationY(angle: Double): DoubleArray {
        val c = cos(angle)
        val s = sin(angle)
        return doubleArrayOf(
            c, 0.0, s,
            0.0, 1.0, 0.0,
            -s, 0.0, c,
        )
    }

    internal fun rotationZ(angle: Double): DoubleArray {
        val c = cos(angle)
        val s = sin(angle)
        return doubleArrayOf(
            c, -s, 0.0,
            s, c, 0.0,
            0.0, 0.0, 1.0,
        )
    }

    /** Row-major 3x3 rotation matrix for the unit quaternion `[x, y, z, w]` (column vectors). */
    internal fun rotationQuaternion(quaternion: RaceManifestQuaternion): DoubleArray {
        val norm = sqrt(
            quaternion.x * quaternion.x +
                quaternion.y * quaternion.y +
                quaternion.z * quaternion.z +
                quaternion.w * quaternion.w,
        )
        if (!norm.isFinite() || norm <= 0.0) {
            return doubleArrayOf(
                1.0, 0.0, 0.0,
                0.0, 1.0, 0.0,
                0.0, 0.0, 1.0,
            )
        }
        val x = quaternion.x / norm
        val y = quaternion.y / norm
        val z = quaternion.z / norm
        val w = quaternion.w / norm
        return doubleArrayOf(
            1.0 - 2.0 * (y * y + z * z), 2.0 * (x * y - z * w), 2.0 * (x * z + y * w),
            2.0 * (x * y + z * w), 1.0 - 2.0 * (x * x + z * z), 2.0 * (y * z - x * w),
            2.0 * (x * z - y * w), 2.0 * (y * z + x * w), 1.0 - 2.0 * (x * x + y * y),
        )
    }

    internal fun multiply(left: DoubleArray, right: DoubleArray): DoubleArray {
        require(left.size == 9 && right.size == 9) { "3x3 matrices must contain 9 values" }
        val result = DoubleArray(9)
        for (row in 0 until 3) {
            for (column in 0 until 3) {
                var value = 0.0
                for (k in 0 until 3) {
                    value += left[row * 3 + k] * right[k * 3 + column]
                }
                result[row * 3 + column] = value
            }
        }
        return result
    }

    /** Decomposes a row-major rotation matrix into YXZ Euler angles like [quatToEulerYXZ]. */
    internal fun matrixToEulerYXZ(matrix: DoubleArray): EulerYXZ {
        require(matrix.size == 9) { "3x3 matrix must contain 9 values" }
        val m00 = matrix[0]
        val m02 = matrix[2]
        val m10 = matrix[3]
        val m11 = matrix[4]
        val m12 = matrix[5]
        val m20 = matrix[6]
        val m22 = matrix[8]
        val sinPitch = (-m12).coerceIn(-1.0, 1.0)
        val pitch = asin(sinPitch)
        if (abs(sinPitch) < 0.999_999_9) {
            return EulerYXZ(
                yaw = atan2(m02, m22),
                pitch = pitch,
                roll = atan2(m10, m11),
            )
        }
        return EulerYXZ(
            yaw = atan2(-m20, m00),
            pitch = pitch,
            roll = 0.0,
        )
    }
}
