package org.oncraft.forza.telemetry

import org.oncraft.physics.jolt.JoltDriveMode
import org.oncraft.physics.jolt.JoltVehicleChassis
import org.oncraft.physics.jolt.JoltVehicleConfig
import org.oncraft.physics.jolt.JoltWheelConfig
import org.oncraft.physics.jolt.Vec3
import kotlin.math.PI

/**
 * Maps an estimated [ForzaCarPreset] onto the existing additive [JoltVehicleConfig].
 *
 * Supported today: mass, chassis box, wheel radius/layout, engine torque/rpm, brake torque, max
 * steer, drive mode, tire-friction multiplier and forward gear ratios. Drag area and downforce
 * trend stay in the preset because the current Jolt wheeled-vehicle setup does not apply aero
 * forces; they are preserved for a future aero stage rather than silently invented in physics.
 */
object JoltPresetMapper {
    private const val BASE_TIRE_CURVE_PEAK = 1.2f

    fun toVehicleConfig(preset: ForzaCarPreset): JoltVehicleConfig {
        val chassis = preset.chassis
        val wheelRadius = preset.drivetrain.wheelRadius.value.toFloat().coerceIn(0.20f, 0.60f)
        val wheelWidth = 0.25f
        val halfLength = (chassis.lengthM / 2.0).toFloat().coerceAtLeast(1.2f)
        val halfWidth = (chassis.widthM / 2.0).toFloat().coerceAtLeast(0.7f)
        val halfHeight = (chassis.heightM / 2.0).toFloat().coerceAtLeast(0.30f)
        val wheelX = (halfWidth - wheelWidth / 2f - 0.05f).coerceAtLeast(0.55f)
        val wheelZ = (chassis.wheelbaseM / 2.0).toFloat()
            .coerceIn(0.8f, (halfLength - wheelRadius * 0.5f).coerceAtLeast(1.0f))
        val wheelY = (-halfHeight + wheelRadius).coerceIn(-halfHeight + 0.05f, -0.05f)

        val wheelPositions = listOf(
            Vec3(-wheelX, wheelY, wheelZ),
            Vec3(wheelX, wheelY, wheelZ),
            Vec3(-wheelX, wheelY, -wheelZ),
            Vec3(wheelX, wheelY, -wheelZ),
        )
        val wheels = wheelPositions.map { position ->
            JoltWheelConfig(
                position = position,
                radius = wheelRadius,
                width = wheelWidth,
            )
        }

        val differential = JoltVehicleConfig.DEFAULT_DIFFERENTIAL_RATIO
        val mappedGears = preset.drivetrain.gearRatios
            .sortedBy { it.gear }
            .map { gear -> (gear.ratio / differential).toFloat().coerceIn(0.20f, 8.0f) }
            .ifEmpty { JoltVehicleConfig.DEFAULT_GEAR_RATIOS }

        val grip = preset.tires.gripCoefficient.value.toFloat()
        val wheelFriction = (grip / BASE_TIRE_CURVE_PEAK).coerceIn(0.30f, 2.0f)
        val steerRadians = Math.toRadians(preset.tires.maxSteerAngle.value)
            .toFloat()
            .coerceIn(0f, (PI / 2.0).toFloat())

        return JoltVehicleConfig(
            chassis = JoltVehicleChassis.Box(Vec3(halfWidth, halfHeight, halfLength)),
            mass = preset.massAndDrag.mass.value.toFloat().coerceIn(300f, 4_000f),
            wheels = wheels,
            wheelFriction = wheelFriction,
            maxSteerAngle = steerRadians,
            engineMaxTorque = preset.engine.maxTorque.value.toFloat().coerceIn(50f, 2_000f),
            engineMaxRpm = preset.engine.maxRpm.value.toFloat().coerceIn(1_500f, 20_000f),
            engineMinRpm = preset.engine.idleRpm.value.toFloat().coerceIn(300f, 2_000f),
            brakeTorque = preset.brakes.brakeTorque.value.toFloat().coerceIn(100f, 20_000f),
            gearRatios = mappedGears,
            differentialRatio = differential,
            driveMode = driveMode(preset.source.drivetrainType),
        )
    }

    /** Forza: 0 = FWD, 1 = RWD, 2 = AWD. Unknown values fall back to RWD. */
    fun driveMode(drivetrainType: Int?): JoltDriveMode = when (drivetrainType) {
        0 -> JoltDriveMode.FRONT_WHEEL_DRIVE
        2 -> JoltDriveMode.ALL_WHEEL_DRIVE
        else -> JoltDriveMode.REAR_WHEEL_DRIVE
    }
}
