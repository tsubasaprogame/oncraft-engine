package org.oncraft.physics.jolt

import kotlin.math.PI

/** Which wheels receive engine torque. */
enum class JoltDriveMode {
    REAR_WHEEL_DRIVE,
    FRONT_WHEEL_DRIVE,
    ALL_WHEEL_DRIVE,
}

/** Chassis collision shape used by a [JoltVehicle]. */
sealed interface JoltVehicleChassis {
    data class Box(val halfExtents: Vec3) : JoltVehicleChassis {
        init {
            require(halfExtents.x > 0f && halfExtents.y > 0f && halfExtents.z > 0f) {
                "Chassis box half-extents must be positive"
            }
        }
    }

    /**
     * A Y-axis capsule. The vehicle forward axis is local +Z, so a capsule chassis is taller
     * than it is long; prefer [Box] for a car-shaped body.
     */
    data class Capsule(val radius: Float, val halfHeight: Float) : JoltVehicleChassis {
        init {
            require(radius.isFinite() && radius > 0f) {
                "Chassis capsule radius must be finite and positive"
            }
            require(halfHeight.isFinite() && halfHeight >= 0f) {
                "Chassis capsule half-height must be finite and non-negative"
            }
        }
    }

    fun toJoltShape(): JoltShape = when (this) {
        is Box -> JoltShape.Box(halfExtents)
        is Capsule -> JoltShape.Capsule(radius, halfHeight)
    }
}

/**
 * One wheel of a [JoltVehicle].
 *
 * Positions are in chassis-local metres. The vehicle forward direction is local +Z and up is
 * local +Y, matching Jolt's `WheelSettings` defaults: wheels with `position.z > 0` are treated
 * as front wheels (they steer) and wheels with `position.z < 0` as rear wheels (they receive
 * the hand brake).
 */
data class JoltWheelConfig(
    val position: Vec3,
    val radius: Float = 0.35f,
    val width: Float = 0.25f,
    val suspensionMinLength: Float = 0.12f,
    val suspensionMaxLength: Float = 0.45f,
    val suspensionFrequencyHz: Float = 2.5f,
    /** Spring damping ratio in the 0..1 range; 1 is critically damped. */
    val suspensionDamping: Float = 0.5f,
) {
    init {
        require(radius.isFinite() && radius > 0f) {
            "Wheel radius must be finite and positive"
        }
        require(width.isFinite() && width > 0f) {
            "Wheel width must be finite and positive"
        }
        require(suspensionMinLength.isFinite() && suspensionMinLength >= 0f) {
            "Suspension min length must be finite and non-negative"
        }
        require(suspensionMaxLength.isFinite() && suspensionMaxLength > suspensionMinLength) {
            "Suspension max length must be finite and greater than min length"
        }
        require(suspensionFrequencyHz.isFinite() && suspensionFrequencyHz > 0f) {
            "Suspension frequency must be finite and positive"
        }
        require(suspensionDamping.isFinite() && suspensionDamping in 0f..1f) {
            "Suspension damping must be finite and in 0..1"
        }
    }
}

/**
 * Description of a Jolt wheeled vehicle.
 *
 * The configuration is deliberately small and value-only. Native wheel, constraint and
 * controller objects are created and owned by [JoltPhysicsWorld].
 */
data class JoltVehicleConfig(
    val chassis: JoltVehicleChassis = JoltVehicleChassis.Box(Vec3(0.9f, 0.35f, 1.9f)),
    /** Chassis mass in kilograms. */
    val mass: Float = 1200f,
    val wheels: List<JoltWheelConfig> = defaultWheels(),
    val chassisFriction: Float = 0.5f,
    /** Multiplier applied to Jolt's default longitudinal/lateral tire friction curves. */
    val wheelFriction: Float = 1.2f,
    val maxSteerAngle: Float = (35f * PI / 180f).toFloat(),
    val engineMaxTorque: Float = 700f,
    val engineMaxRpm: Float = 6000f,
    val engineMinRpm: Float = 1000f,
    val brakeTorque: Float = 3000f,
    val handBrakeTorque: Float = 6000f,
    /**
     * Forward gearbox ratios in Jolt's transmission convention. The total engine-to-wheel ratio
     * is `gearRatios[i] * differentialRatio`. Defaults match the values previously hard-coded in
     * [JoltPhysicsWorld].
     */
    val gearRatios: List<Float> = DEFAULT_GEAR_RATIOS,
    val differentialRatio: Float = DEFAULT_DIFFERENTIAL_RATIO,
    val driveMode: JoltDriveMode = JoltDriveMode.REAR_WHEEL_DRIVE,
    val maxPitchRollAngle: Float = (60f * PI / 180f).toFloat(),
    val collisionFilter: CollisionFilter3 = CollisionFilter3(),
) {
    init {
        require(mass.isFinite() && mass > 0f) { "Vehicle mass must be finite and positive" }
        require(wheels.isNotEmpty()) { "A vehicle needs at least one wheel" }
        require(chassisFriction.isFinite() && chassisFriction >= 0f) {
            "Chassis friction must be finite and non-negative"
        }
        require(wheelFriction.isFinite() && wheelFriction > 0f) {
            "Wheel friction must be finite and positive"
        }
        require(maxSteerAngle.isFinite() && maxSteerAngle in 0f..(PI.toFloat() / 2f)) {
            "Max steer angle must be finite and in 0..Pi/2"
        }
        require(engineMaxTorque.isFinite() && engineMaxTorque > 0f) {
            "Engine max torque must be finite and positive"
        }
        require(engineMinRpm.isFinite() && engineMinRpm >= 0f) {
            "Engine min RPM must be finite and non-negative"
        }
        require(engineMaxRpm.isFinite() && engineMaxRpm > engineMinRpm) {
            "Engine max RPM must be finite and greater than min RPM"
        }
        require(brakeTorque.isFinite() && brakeTorque >= 0f) {
            "Brake torque must be finite and non-negative"
        }
        require(handBrakeTorque.isFinite() && handBrakeTorque >= 0f) {
            "Hand brake torque must be finite and non-negative"
        }
        require(gearRatios.isNotEmpty()) { "At least one forward gear ratio is required" }
        require(gearRatios.all { it.isFinite() && it > 0f }) {
            "Gear ratios must be finite and positive"
        }
        require(differentialRatio.isFinite() && differentialRatio > 0f) {
            "Differential ratio must be finite and positive"
        }
        require(maxPitchRollAngle.isFinite() && maxPitchRollAngle in 0f..PI.toFloat()) {
            "Max pitch/roll angle must be finite and in 0..Pi"
        }
    }

    fun copyWithFilter(filter: CollisionFilter3): JoltVehicleConfig = copy(collisionFilter = filter)

    companion object {
        const val DEFAULT_DIFFERENTIAL_RATIO: Float = 3.42f
        val DEFAULT_GEAR_RATIOS: List<Float> = listOf(2.66f, 1.78f, 1.3f, 1f, 0.74f)

        /** Front-left, front-right, rear-left, rear-right wheels for the default box chassis. */
        fun defaultWheels(): List<JoltWheelConfig> = listOf(
            JoltWheelConfig(position = Vec3(-0.85f, -0.25f, 1.45f)),
            JoltWheelConfig(position = Vec3(0.85f, -0.25f, 1.45f)),
            JoltWheelConfig(position = Vec3(-0.85f, -0.25f, -1.45f)),
            JoltWheelConfig(position = Vec3(0.85f, -0.25f, -1.45f)),
        )
    }
}
