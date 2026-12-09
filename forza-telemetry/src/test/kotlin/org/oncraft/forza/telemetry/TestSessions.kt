package org.oncraft.forza.telemetry

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** Synthetic sessions with known physical constants for estimator tolerance tests. */
object TestSessions {
    const val MASS_KG = 1_500.0
    const val DRAG_AREA_M2 = 0.65
    const val ROLLING_RESISTANCE = 0.012
    const val WHEEL_RADIUS_M = 0.34
    const val MAX_RPM = 7_000.0
    const val AIR_DENSITY = 1.225
    const val GRAVITY = 9.81
    val GEAR_RATIOS = listOf(12.0, 8.0, 6.0, 4.5, 3.5, 2.8)

    fun acceleratingAndBraking(): ForzaSession = ForzaSessionReader.fromFrames(
        frames = acceleratingAndBrakingFrames(),
        sourceName = "synthetic-accel-brake.jsonl",
        warmupMillis = 0L,
    )

    fun circle(): ForzaSession = ForzaSessionReader.fromFrames(
        frames = circleFrames(),
        sourceName = "synthetic-circle.jsonl",
        warmupMillis = 0L,
    )

    fun sparse(): ForzaSession = ForzaSessionReader.fromFrames(
        frames = sparseFrames(),
        sourceName = "synthetic-sparse.jsonl",
        warmupMillis = 0L,
    )

    fun acceleratingAndBrakingFrames(): List<ForzaFrame> {
        val frames = ArrayList<ForzaFrame>()
        val dt = 0.05
        val steps = (20.0 / dt).toInt()
        var speed = 5.0
        var distance = 0.0
        for (index in 0..steps) {
            val time = index * dt
            val accelerating = time < 15.0
            val acceleration = if (accelerating) {
                2.0 + 0.6 * sin(time * 0.7)
            } else {
                -4.0
            }
            val throttle = if (accelerating) 1.0 else 0.0
            val brake = if (accelerating) 0.0 else 1.0
            val omega = speed / WHEEL_RADIUS_M
            val gear = chooseGear(speed)
            val engineRadians = omega * GEAR_RATIOS[gear - 1]
            val rpm = engineRadians * 60.0 / (2.0 * PI)
            val power = if (accelerating) {
                MASS_KG * acceleration * speed +
                    0.5 * AIR_DENSITY * DRAG_AREA_M2 * speed * speed * speed +
                    ROLLING_RESISTANCE * MASS_KG * GRAVITY * speed
            } else {
                0.0
            }
            val torque = if (power > 0.0 && engineRadians > 1.0) power / engineRadians else 0.0

            frames += ForzaFrame(
                timestampMs = 1_000L + (time * 1_000.0).toLong(),
                timeSeconds = time,
                game = "FH5",
                rpm = rpm,
                rpmMax = MAX_RPM,
                speedMs = speed,
                gear = gear,
                throttle = throttle,
                brake = brake,
                steer = 0.0,
                powerW = power,
                torqueNm = torque,
                wheelSpeed = List(4) { omega },
                position = ForzaVector3(distance.toFloat(), 0f, 0f),
                distance = distance,
                lap = if (time < 10.0) 1 else 2,
                carClass = 3,
                performanceIndex = 700,
                drivetrain = 1,
                ordinal = 4_242,
                slip = List(4) { 0.02 },
                tireTemp = List(4) { 80.0 },
            )
            distance += speed * dt
            speed = max(0.0, speed + acceleration * dt)
        }
        return frames
    }

    fun circleFrames(): List<ForzaFrame> {
        val frames = ArrayList<ForzaFrame>()
        val dt = 0.05
        val steps = (20.0 / dt).toInt()
        val mu = 1.3
        val downforce = 0.0008
        val maxSteerDegrees = 28.0
        val wheelbase = ForzaChassisDefaults.estimate(3, 700).wheelbaseM
        var heading = 0.0
        var x = 0.0
        var z = 0.0
        for (index in 0..steps) {
            val time = index * dt
            val speed = 12.0 + 0.9 * time
            val lateralAcceleration = mu * GRAVITY + downforce * speed * speed
            val curvature = lateralAcceleration / (speed * speed)
            val steer = atan(curvature * wheelbase) / (maxSteerDegrees * PI / 180.0)
            frames += ForzaFrame(
                timestampMs = 10_000L + (time * 1_000.0).toLong(),
                timeSeconds = time,
                game = "FH5",
                rpm = 3_500.0,
                rpmMax = 7_000.0,
                speedMs = speed,
                gear = 3,
                throttle = 0.3,
                brake = 0.0,
                steer = steer,
                powerW = 40_000.0,
                torqueNm = 200.0,
                wheelSpeed = List(4) { speed / WHEEL_RADIUS_M },
                position = ForzaVector3(x.toFloat(), 0f, z.toFloat()),
                distance = time * speed,
                lap = 1,
                carClass = 3,
                performanceIndex = 700,
                drivetrain = 1,
                ordinal = 4_242,
                slip = List(4) { 0.02 },
                tireTemp = List(4) { 80.0 },
            )
            x += cos(heading) * speed * dt
            z += sin(heading) * speed * dt
            heading += curvature * speed * dt
        }
        return frames
    }

    fun sparseFrames(): List<ForzaFrame> = (0 until 20).map { index ->
        ForzaFrame(
            timestampMs = 50_000L + index * 20L,
            timeSeconds = index * 0.02,
            game = "FH6",
            rpm = 2_000.0 + index * 50.0,
            speedMs = 5.0 + index * 0.5,
            gear = 2,
            throttle = 0.8,
            brake = 0.0,
            steer = 0.1,
            lap = 1,
        )
    }

    private fun chooseGear(speed: Double): Int {
        val omega = speed / WHEEL_RADIUS_M
        for (index in GEAR_RATIOS.indices.reversed()) {
            val rpm = omega * GEAR_RATIOS[index] * 60.0 / (2.0 * PI)
            if (rpm >= 2_200.0) return index + 1
        }
        return 1
    }
}
