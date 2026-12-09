package org.oncraft.forza.telemetry

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.round
import kotlin.math.sin

/**
 * Offline physics estimator for an already recorded Forza Horizon session.
 *
 * All estimates are intentionally approximate. The class never reads a clock, never uses
 * randomness and only consumes the frozen JSONL keys. Missing signals fall back to documented
 * constants; the preset records sample counts, confidence and the method that produced each
 * value.
 *
 * Units: metres, seconds, kilograms, newtons, watts, rpm and radians unless a field says
 * otherwise. Gravity is 9.81 m/s^2 and air density is 1.225 kg/m^3.
 */
class ForzaPhysicsEstimator(
    private val gravity: Double = 9.81,
    private val airDensity: Double = 1.225,
) {
    fun estimate(session: ForzaSession): ForzaCarPreset {
        val used = session.analysableTimedFrames.ifEmpty { session.timedFrames }
        if (used.isEmpty()) {
            return emptyPreset(session)
        }

        val samples = used.map { timed ->
            toSample(timed.frame, timed.timeSeconds)
        }
        val engine = estimateEngine(samples)
        val wheelRadius = estimateWheelRadius(samples)
        val gears = estimateGearRatios(samples)
        val mass = estimateMassAndDrag(
            samples = samples,
            gearRatios = gears,
            wheelRadius = wheelRadius.value,
            session = session,
        )
        val brakes = estimateBrakes(samples, mass, wheelRadius.value)
        val tires = estimateTires(samples, gravity)
        val chassis = ForzaChassisDefaults.estimate(session.carClass, session.performanceIndex)
        val steer = estimateMaxSteer(samples, chassis.wheelbaseM)

        val warnings = buildList {
            if (used.size < 60) {
                add("Short session: fewer than 60 analysable frames; estimates have low confidence.")
            }
            if (wheelRadius.value <= 0.0 || wheelRadius.samples == 0) {
                add("Wheel radius used the 0.35 m fallback; wheel-speed samples were missing or slipping.")
            }
            if (gears.isEmpty()) {
                add("No non-slip gear samples; the mapper keeps Jolt's default gear ratios.")
            }
            if (mass.mass.method.startsWith("fallback")) {
                add("Mass/drag used a class/PI fallback; provide a longer throttle-heavy recording.")
            }
            if (tires.gripCoefficient.method.startsWith("fallback")) {
                add("Tire grip used a fallback; curvature from position was too sparse.")
            }
            if (steer.method.startsWith("fallback")) {
                add("Max steer used the 35 deg fallback; steering/yaw samples were too sparse.")
            }
            add("Approximate model: no tyre model and no downforce map. Forza power may be measured at the wheels.")
            add("Mass and drag area are correlated when speed barely changes; treat the split as indicative.")
        }

        return ForzaCarPreset(
            schemaVersion = ForzaCarPreset.SCHEMA_VERSION,
            generator = ForzaCarPreset.GENERATOR,
            source = ForzaPresetSource(
                game = session.game,
                frames = session.frames.size,
                analysedFrames = used.size,
                laps = session.laps.size,
                durationSeconds = roundTo(session.durationSeconds, 2),
                carOrdinal = session.carOrdinal,
                carClass = session.carClass,
                performanceIndex = session.performanceIndex,
                drivetrainType = session.drivetrain,
            ),
            engine = engine,
            drivetrain = ForzaDrivetrainEstimate(
                wheelRadius = wheelRadius,
                gearRatios = gears,
                gearRatiosNote = "Absolute ratio = engine rad/s / mean wheel rad/s; " +
                    "relativeRatio = ratio / top-gear ratio (top gear = 1.0).",
            ),
            massAndDrag = mass,
            brakes = brakes,
            tires = ForzaTireEstimate(
                gripCoefficient = tires.gripCoefficient,
                downforceTrend = tires.downforceTrend,
                maxSteerAngle = steer,
            ),
            chassis = chassis,
            warnings = warnings,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Engine
    // ---------------------------------------------------------------------------------------------

    private fun estimateEngine(samples: List<Sample>): ForzaEngineEstimate {
        val rpmValues = samples.mapNotNull { sample -> sample.rpm?.takeIf { it > 0.0 } }
        val reportedMax = samples.mapNotNull { it.rpmMax }.maxOrNull()
        val observedMax = rpmValues.maxOrNull()
        val maxRpmCandidate = maxOf(reportedMax ?: 0.0, observedMax ?: 0.0)
        val maxRpm = if (maxRpmCandidate >= 1_500.0) maxRpmCandidate else 6_500.0
        val maxRpmFallback = maxRpmCandidate < 1_500.0

        val idleCandidate = rpmValues
            .filter { it in 300.0..(maxRpm * 0.5) }
            .minOrNull()
        val idleRpm = idleCandidate ?: (maxRpm * 0.15).coerceIn(600.0, 1_400.0)

        val reportedPower = samples.mapNotNull { sample -> sample.powerW?.takeIf { it > 0.0 } }
        val derivedPower = if (reportedPower.isEmpty()) {
            samples.mapNotNull { sample ->
                val rpm = sample.rpm ?: return@mapNotNull null
                val torque = sample.torqueNm ?: return@mapNotNull null
                (torque * engineRadPerSecond(rpm)).takeIf { it > 0.0 }
            }
        } else {
            emptyList()
        }
        val powerSamples = reportedPower.ifEmpty { derivedPower }
        val powerFallback = powerSamples.isEmpty()
        val maxPowerW = if (powerFallback) {
            DEFAULT_POWER_W
        } else {
            (percentile(powerSamples, 0.99) ?: DEFAULT_POWER_W).coerceIn(10_000.0, 1_500_000.0)
        }

        val reportedTorque = samples.mapNotNull { sample -> sample.torqueNm?.takeIf { it > 0.0 } }
        val torqueFallback = reportedTorque.isEmpty()
        val maxTorqueNm = if (torqueFallback) {
            (maxPowerW / (engineRadPerSecond(maxRpm) * 0.7)).coerceIn(100.0, 1_500.0)
        } else {
            (percentile(reportedTorque, 0.99) ?: 400.0).coerceIn(50.0, 2_000.0)
        }

        val powerMethod = when {
            powerFallback -> "fallback: no power or torque signal"
            reportedPower.isNotEmpty() -> "99th percentile of reported power_w"
            else -> "99th percentile of torque_nm * engine rad/s (derived power)"
        }
        val torqueMethod = when {
            torqueFallback -> "fallback: derived from power and rpm"
            else -> "99th percentile of reported torque_nm"
        }
        val rpmMethod = if (maxRpmFallback) {
            "fallback: 6500 rpm, no usable rpm signal"
        } else {
            "max of reported rpm_max and observed rpm"
        }
        val idleMethod = if (idleCandidate == null) {
            "fallback: 15% of max rpm; no idle-speed sample"
        } else {
            "minimum observed rpm above 300"
        }

        return ForzaEngineEstimate(
            maxPower = estimate(
                value = maxPowerW / HORSEPOWER_W,
                unit = "hp",
                samples = powerSamples.size,
                confidence = if (powerFallback) 0.10 else sampleConfidence(powerSamples.size, 30),
                method = powerMethod,
                digits = 2,
            ),
            maxTorque = estimate(
                value = maxTorqueNm,
                unit = "Nm",
                samples = reportedTorque.size,
                confidence = if (torqueFallback) 0.10 else sampleConfidence(reportedTorque.size, 30),
                method = torqueMethod,
                digits = 1,
            ),
            maxRpm = estimate(
                value = maxRpm,
                unit = "rpm",
                samples = rpmValues.size,
                confidence = if (maxRpmFallback) 0.10 else sampleConfidence(rpmValues.size, 60),
                method = rpmMethod,
                digits = 0,
            ),
            idleRpm = estimate(
                value = idleRpm,
                unit = "rpm",
                samples = if (idleCandidate == null) 0 else rpmValues.size,
                confidence = if (idleCandidate == null) 0.10 else 0.35,
                method = idleMethod,
                digits = 0,
            ),
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Wheel radius and gear ratios
    // ---------------------------------------------------------------------------------------------

    private fun estimateWheelRadius(samples: List<Sample>): ForzaEstimate {
        val candidates = samples.mapNotNull { sample ->
            val omega = sample.wheelOmega ?: return@mapNotNull null
            val slip = sample.slip
            if (sample.speed < 5.0 || omega < 0.5) return@mapNotNull null
            if (slip != null && slip > MAX_GRIP_SLIP) return@mapNotNull null
            (sample.speed / omega).takeIf { it in 0.15..0.60 }
        }
        val hadSlip = samples.any { it.slip != null }
        val value = median(candidates) ?: DEFAULT_WHEEL_RADIUS
        val confidence = if (candidates.isEmpty()) {
            0.10
        } else {
            sampleConfidence(candidates.size, 40) * if (hadSlip) 1.0 else 0.7
        }
        return estimate(
            value = value,
            unit = "m",
            samples = candidates.size,
            confidence = confidence,
            method = if (candidates.isEmpty()) {
                "fallback: 0.35 m; no valid speed/wheel-speed samples"
            } else {
                "median(speed_ms / mean(|wheel rot rad/s|)) on non-slip samples"
            },
            digits = 4,
        )
    }

    private fun estimateGearRatios(samples: List<Sample>): List<ForzaGearRatio> {
        val byGear = sortedMapOf<Int, MutableList<Double>>()
        for (sample in samples) {
            val rpm = sample.rpm ?: continue
            val omega = sample.wheelOmega ?: continue
            val gear = sample.gear ?: continue
            if (gear < 1 || rpm < 800.0 || omega < 0.5 || sample.speed < 3.0) continue
            val slip = sample.slip
            if (slip != null && slip > MAX_GRIP_SLIP) continue
            val ratio = engineRadPerSecond(rpm) / omega
            if (ratio in 0.4..40.0) {
                byGear.getOrPut(gear) { ArrayList() } += ratio
            }
        }
        if (byGear.isEmpty()) {
            return emptyList()
        }

        val absolute = byGear.mapNotNull { (gear, values) ->
            val median = median(values) ?: return@mapNotNull null
            val dispersion = relativeMad(values, median)
            GearCandidate(
                gear = gear,
                ratio = median,
                samples = values.size,
                confidence = sampleConfidence(values.size, 15) *
                    (1.0 - dispersion * 3.0).coerceIn(0.2, 1.0),
            )
        }.filter { it.ratio > 0.0 }

        val topRatio = absolute.maxByOrNull { it.gear }?.ratio ?: return emptyList()
        return absolute.map { candidate ->
            ForzaGearRatio(
                gear = candidate.gear,
                ratio = roundTo(candidate.ratio, 3),
                relativeRatio = roundTo(candidate.ratio / topRatio, 4),
                samples = candidate.samples,
                confidence = roundTo(candidate.confidence, 3),
            )
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Mass, drag area and rolling resistance
    // ---------------------------------------------------------------------------------------------

    private fun estimateMassAndDrag(
        samples: List<Sample>,
        gearRatios: List<ForzaGearRatio>,
        wheelRadius: Double,
        session: ForzaSession,
    ): ForzaMassEstimate {
        val powerRows = buildPowerRows(samples)
        val forceRows = if (powerRows.size < MIN_FIT_ROWS) {
            buildWheelForceRows(samples, gearRatios, wheelRadius)
        } else {
            emptyList()
        }
        val usePower = powerRows.size >= MIN_FIT_ROWS
        val rows = if (usePower) powerRows else forceRows
        val fit = if (rows.size >= MIN_FIT_ROWS) robustFit(rows) else null

        var massKg = ForzaChassisDefaults.defaultMassKg(session.carClass, session.performanceIndex)
        var dragArea = DEFAULT_DRAG_AREA
        var rollingResistance = DEFAULT_ROLLING_RESISTANCE
        var fitSamples = 0
        var fitR2 = 0.0
        var massMethod: String
        var dragMethod: String
        var massConfidence = 0.10
        var dragConfidence = 0.10

        if (fit != null) {
            val coefficients = fit.coefficients
            val fittedMass = coefficients[0]
            val dragCoefficient = coefficients[1]
            val constant = coefficients[2]
            val fittedDragArea = dragCoefficient / (0.5 * airDensity)
            val valid = fittedMass in 400.0..3_500.0 &&
                fittedDragArea in 0.10..3.0 &&
                constant.isFinite()

            if (valid) {
                massKg = fittedMass
                dragArea = fittedDragArea
                if (constant > 0.0) {
                    rollingResistance = (constant / (massKg * gravity)).coerceIn(0.004, 0.06)
                }
                fitSamples = fit.rows.size
                fitR2 = fit.r2
                massMethod = if (usePower) {
                    "least squares: power_w / v = m*a + 0.5*rho*CdA*v^2 + Crr*m*g"
                } else {
                    "least squares from torque and gear ratio: wheel force = m*a + drag + rolling"
                }
                dragMethod = massMethod
                val quality = (0.4 + 0.6 * fit.r2.coerceIn(0.0, 1.0))
                massConfidence = sampleConfidence(fit.rows.size, 60) * quality *
                    if (usePower) 1.0 else 0.8
                dragConfidence = massConfidence
            } else {
                fitSamples = fit.rows.size
                fitR2 = fit.r2
                massMethod = "fallback: least-squares coefficients outside physical bounds"
                dragMethod = massMethod
            }
        } else {
            massMethod = "fallback: class/PI default mass; fewer than $MIN_FIT_ROWS usable rows"
            dragMethod = "fallback: generic CdA 0.70 m^2; insufficient power/force signal"
        }

        val coastRolling = estimateCoastRolling(samples, massKg, dragArea)
        if (coastRolling != null && coastRolling.samples >= 3) {
            rollingResistance = coastRolling.value
            fitSamples = max(fitSamples, coastRolling.samples)
        }
        val rollingMethod = if (coastRolling != null && coastRolling.samples >= 3) {
            "median coast deceleration after removing drag: (decel - 0.5*rho*CdA*v^2/m)/g"
        } else {
            "least-squares constant term / (m*g)"
        }

        return ForzaMassEstimate(
            mass = estimate(
                value = massKg,
                unit = "kg",
                samples = fitSamples,
                confidence = massConfidence,
                method = massMethod,
                digits = 1,
            ),
            dragArea = estimate(
                value = dragArea,
                unit = "m^2",
                samples = fitSamples,
                confidence = dragConfidence,
                method = dragMethod,
                digits = 3,
            ),
            rollingResistance = estimate(
                value = rollingResistance,
                unit = "1",
                samples = coastRolling?.samples ?: fitSamples,
                confidence = if (coastRolling != null) {
                    sampleConfidence(coastRolling.samples, 20) * 0.7
                } else {
                    massConfidence * 0.7
                },
                method = rollingMethod,
                digits = 4,
            ),
            fitSamples = fitSamples,
            fitR2 = roundTo(fitR2.coerceIn(0.0, 1.0), 3),
        )
    }

    private fun buildPowerRows(samples: List<Sample>): List<FitRow> {
        val rows = ArrayList<FitRow>()
        for (index in 1 until samples.size - 1) {
            val previous = samples[index - 1]
            val current = samples[index]
            val next = samples[index + 1]
            val dt = next.timeSeconds - previous.timeSeconds
            if (dt !in 0.005..0.5) continue
            val speed = current.speed
            if (speed < 5.0 || current.throttle < 0.5) continue
            val acceleration = (next.speed - previous.speed) / dt
            if (!acceleration.isFinite() || abs(acceleration) > MAX_ACCELERATION) continue
            val power = current.powerW ?: continue
            if (power <= 0.0) continue
            val y = power / speed
            if (!y.isFinite() || y !in 1.0..1_000_000.0) continue
            rows += FitRow(doubleArrayOf(acceleration, speed * speed, 1.0), y)
        }
        return rows
    }

    private fun buildWheelForceRows(
        samples: List<Sample>,
        gearRatios: List<ForzaGearRatio>,
        wheelRadius: Double,
    ): List<FitRow> {
        if (gearRatios.isEmpty() || wheelRadius <= 0.0) return emptyList()
        val ratioByGear = gearRatios.associateBy { it.gear }
        val rows = ArrayList<FitRow>()
        for (index in 1 until samples.size - 1) {
            val previous = samples[index - 1]
            val current = samples[index]
            val next = samples[index + 1]
            val dt = next.timeSeconds - previous.timeSeconds
            if (dt !in 0.005..0.5) continue
            val speed = current.speed
            if (speed < 5.0 || current.throttle < 0.5) continue
            val acceleration = (next.speed - previous.speed) / dt
            if (!acceleration.isFinite() || abs(acceleration) > MAX_ACCELERATION) continue
            val torque = current.torqueNm ?: continue
            val ratio = ratioByGear[current.gear]?.ratio ?: continue
            if (torque <= 0.0 || ratio <= 0.0) continue
            val force = torque * ratio / wheelRadius * DRIVETRAIN_EFFICIENCY
            if (!force.isFinite() || force !in 1.0..100_000.0) continue
            rows += FitRow(doubleArrayOf(acceleration, speed * speed, 1.0), force)
        }
        return rows
    }

    private fun estimateCoastRolling(
        samples: List<Sample>,
        massKg: Double,
        dragArea: Double,
    ): ForzaEstimate? {
        val values = ArrayList<Double>()
        for (index in 1 until samples.size) {
            val previous = samples[index - 1]
            val current = samples[index]
            val dt = current.timeSeconds - previous.timeSeconds
            if (dt !in 0.005..0.5) continue
            if (current.throttle >= 0.05 || current.brake >= 0.05 || current.speed < 8.0) continue
            val deceleration = (previous.speed - current.speed) / dt
            if (!deceleration.isFinite() || deceleration < 0.1 || deceleration > MAX_ACCELERATION) continue
            val resistance = 0.5 * airDensity * dragArea * current.speed * current.speed
            val crr = (deceleration - resistance / massKg) / gravity
            if (crr.isFinite()) {
                values += crr.coerceIn(0.004, 0.06)
            }
        }
        if (values.isEmpty()) return null
        return estimate(
            value = median(values) ?: return null,
            unit = "1",
            samples = values.size,
            confidence = sampleConfidence(values.size, 20) * 0.7,
            method = "median coast deceleration after removing drag",
            digits = 4,
        )
    }

    private fun estimateBrakes(
        samples: List<Sample>,
        mass: ForzaMassEstimate,
        wheelRadius: Double,
    ): ForzaBrakeEstimate {
        val massKg = mass.mass.value
        val dragArea = mass.dragArea.value
        val crr = mass.rollingResistance.value
        val torques = ArrayList<Double>()
        var maxDecelG = 0.0
        for (index in 1 until samples.size) {
            val previous = samples[index - 1]
            val current = samples[index]
            val dt = current.timeSeconds - previous.timeSeconds
            if (dt !in 0.005..0.5) continue
            if (current.brake < 0.5 || current.speed < 5.0) continue
            val deceleration = (previous.speed - current.speed) / dt
            if (!deceleration.isFinite() || deceleration <= 0.0 || deceleration > MAX_ACCELERATION) continue
            maxDecelG = max(maxDecelG, deceleration / gravity)
            val resistance = 0.5 * airDensity * dragArea * current.speed * current.speed +
                crr * massKg * gravity
            val brakeForce = massKg * deceleration - resistance
            if (brakeForce <= 0.0) continue
            val perWheel = brakeForce * wheelRadius / (4.0 * current.brake)
            if (perWheel.isFinite()) {
                torques += perWheel.coerceIn(100.0, 20_000.0)
            }
        }

        val fallbackTorque = massKg * 0.5 * gravity * wheelRadius / 4.0
        val fallbackDecel = 0.5
        return ForzaBrakeEstimate(
            brakeTorque = estimate(
                value = median(torques) ?: fallbackTorque,
                unit = "Nm",
                samples = torques.size,
                confidence = if (torques.isEmpty()) 0.10 else sampleConfidence(torques.size, 20) * 0.8,
                method = if (torques.isEmpty()) {
                    "fallback: 0.5 g total deceleration split over four wheels"
                } else {
                    "median per-wheel brake torque from braking decel (drag and rolling removed)"
                },
                digits = 1,
            ),
            maxDecelG = estimate(
                value = if (maxDecelG > 0.0) maxDecelG else fallbackDecel,
                unit = "g",
                samples = torques.size,
                confidence = if (torques.isEmpty()) 0.10 else sampleConfidence(torques.size, 20) * 0.8,
                method = if (torques.isEmpty()) "fallback: 0.5 g" else "max observed braking decel / g",
                digits = 3,
            ),
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Tire grip, downforce trend and steering
    // ---------------------------------------------------------------------------------------------

    private fun estimateTires(samples: List<Sample>, gravity: Double): TireFit {
        val lateral = ArrayList<LateralSample>()
        for (index in 2 until samples.size) {
            val first = samples[index - 2]
            val second = samples[index - 1]
            val third = samples[index]
            val ax = first.x ?: continue
            val az = first.z ?: continue
            val bx = second.x ?: continue
            val bz = second.z ?: continue
            val cx = third.x ?: continue
            val cz = third.z ?: continue

            val dx1 = bx - ax
            val dz1 = bz - az
            val dx2 = cx - bx
            val dz2 = cz - bz
            val distance1 = hypot(dx1, dz1)
            val distance2 = hypot(dx2, dz2)
            if (distance1 !in 0.5..100.0 || distance2 !in 0.5..100.0) continue

            val heading1 = atan2(dz1, dx1)
            val heading2 = atan2(dz2, dx2)
            val turn = atan2(sin(heading2 - heading1), cos(heading2 - heading1))
            val curvature = abs(turn) / distance2
            val speed = third.speed
            if (speed < 5.0 || speed > 120.0 || curvature > 0.5) continue

            val lateralAcceleration = speed * speed * curvature
            if (lateralAcceleration.isFinite() && lateralAcceleration in 0.0..30.0) {
                lateral += LateralSample(speed * speed, lateralAcceleration)
            }
        }

        val rows = lateral.map { FitRow(doubleArrayOf(1.0, it.speedSquared), it.lateralAcceleration) }
        val fit = if (rows.size >= MIN_GRIP_ROWS) robustFit(rows) else null
        if (fit != null) {
            val intercept = fit.coefficients[0]
            val slope = fit.coefficients[1]
            val grip = if (intercept > 0.05) {
                (intercept / gravity).coerceIn(0.4, 2.0)
            } else {
                fallbackGrip(lateral, gravity)
            }
            val gripMethod = if (intercept > 0.05) {
                "least squares: lateral acceleration = a0 + a1*v^2 (grip = a0/g)"
            } else {
                "fallback: 90th percentile lateral acceleration / g (non-positive intercept)"
            }
            val gripConfidence = if (intercept > 0.05) {
                sampleConfidence(rows.size, 40) * (0.4 + 0.6 * fit.r2.coerceIn(0.0, 1.0))
            } else {
                0.15
            }
            return TireFit(
                gripCoefficient = estimate(
                    value = grip,
                    unit = "1",
                    samples = rows.size,
                    confidence = gripConfidence,
                    method = gripMethod,
                    digits = 3,
                ),
                downforceTrend = estimate(
                    value = slope.coerceIn(0.0, 0.02),
                    unit = "1/m",
                    samples = rows.size,
                    confidence = gripConfidence,
                    method = "slope of lateral acceleration against v^2; approximate downforce trend",
                    digits = 5,
                ),
            )
        }

        val grip = fallbackGrip(lateral, gravity)
        return TireFit(
            gripCoefficient = estimate(
                value = grip,
                unit = "1",
                samples = lateral.size,
                confidence = if (lateral.isEmpty()) 0.10 else 0.15,
                method = if (lateral.isEmpty()) {
                    "fallback: 1.0; no position curvature samples"
                } else {
                    "fallback: 90th percentile lateral acceleration / g"
                },
                digits = 3,
            ),
            downforceTrend = estimate(
                value = 0.0,
                unit = "1/m",
                samples = lateral.size,
                confidence = 0.10,
                method = "fallback: 0; too few curvature samples for a speed trend",
                digits = 5,
            ),
        )
    }

    private fun fallbackGrip(lateral: List<LateralSample>, gravity: Double): Double {
        if (lateral.isEmpty()) return 1.0
        val values = lateral.map { it.lateralAcceleration / gravity }
        return (percentile(values, 0.90) ?: 1.0).coerceIn(0.4, 2.0)
    }

    private fun estimateMaxSteer(samples: List<Sample>, wheelbase: Double): ForzaEstimate {
        val candidates = ArrayList<Double>()
        for (index in 2 until samples.size) {
            val first = samples[index - 2]
            val second = samples[index - 1]
            val current = samples[index]
            val steer = abs(current.steer)
            if (steer < 0.4 || current.speed < 5.0) continue
            val ax = first.x ?: continue
            val az = first.z ?: continue
            val bx = second.x ?: continue
            val bz = second.z ?: continue
            val cx = current.x ?: continue
            val cz = current.z ?: continue
            val dx1 = bx - ax
            val dz1 = bz - az
            val dx2 = cx - bx
            val dz2 = cz - bz
            if (hypot(dx1, dz1) < 0.5 || hypot(dx2, dz2) < 0.5) continue
            val heading1 = atan2(dz1, dx1)
            val heading2 = atan2(dz2, dx2)
            val turn = atan2(sin(heading2 - heading1), cos(heading2 - heading1))
            val dt = current.timeSeconds - second.timeSeconds
            if (dt !in 0.005..0.25) continue
            val yawRate = turn / dt
            val delta = atan(yawRate * wheelbase / current.speed)
            val maxSteerDegrees = abs(delta) * 180.0 / PI / steer
            if (maxSteerDegrees.isFinite() && maxSteerDegrees in 8.0..60.0) {
                candidates += maxSteerDegrees
            }
        }
        val value = median(candidates)?.coerceIn(15.0, 50.0) ?: 35.0
        return estimate(
            value = value,
            unit = "deg",
            samples = candidates.size,
            confidence = if (candidates.isEmpty()) 0.10 else sampleConfidence(candidates.size, 30) * 0.7,
            method = if (candidates.isEmpty()) {
                "fallback: 35 deg; no steering/yaw samples"
            } else {
                "median(atan(yaw_rate * wheelbase / v) / |steer|) from position yaw"
            },
            digits = 2,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Sample normalisation and fallback preset
    // ---------------------------------------------------------------------------------------------

    private fun toSample(frame: ForzaFrame, timeSeconds: Double): Sample {
        val omegas = frame.wheelSpeed
            ?.filter { it.isFinite() && it >= 0.0 }
            ?: emptyList()
        val meanOmega = if (omegas.isEmpty()) null else omegas.sumOf { abs(it) } / omegas.size
        val finiteSlip = frame.slip?.filter { it.isFinite() } ?: emptyList()
        val slip = if (finiteSlip.isEmpty()) null else finiteSlip.sumOf { abs(it) } / finiteSlip.size
        return Sample(
            timeSeconds = timeSeconds,
            speed = frame.speedMs?.takeIf { it.isFinite() } ?: 0.0,
            wheelOmega = meanOmega,
            slip = slip,
            throttle = frame.throttle ?: 0.0,
            brake = frame.brake ?: 0.0,
            steer = frame.steer ?: 0.0,
            rpm = frame.rpm?.takeIf { it.isFinite() },
            rpmMax = frame.rpmMax?.takeIf { it.isFinite() },
            gear = frame.gear,
            powerW = frame.powerW?.takeIf { it.isFinite() && it > 0.0 },
            torqueNm = frame.torqueNm?.takeIf { it.isFinite() && it > 0.0 },
            x = frame.position?.x?.toDouble()?.takeIf { it.isFinite() },
            z = frame.position?.z?.toDouble()?.takeIf { it.isFinite() },
        )
    }

    private fun emptyPreset(session: ForzaSession): ForzaCarPreset {
        val chassis = ForzaChassisDefaults.estimate(session.carClass, session.performanceIndex)
        val mass = ForzaChassisDefaults.defaultMassKg(session.carClass, session.performanceIndex)
        return ForzaCarPreset(
            schemaVersion = ForzaCarPreset.SCHEMA_VERSION,
            generator = ForzaCarPreset.GENERATOR,
            source = ForzaPresetSource(
                game = session.game,
                frames = session.frames.size,
                analysedFrames = 0,
                laps = session.laps.size,
                durationSeconds = roundTo(session.durationSeconds, 2),
                carOrdinal = session.carOrdinal,
                carClass = session.carClass,
                performanceIndex = session.performanceIndex,
                drivetrainType = session.drivetrain,
            ),
            engine = ForzaEngineEstimate(
                maxPower = estimate(DEFAULT_POWER_W / HORSEPOWER_W, "hp", 0, 0.05, "fallback: no frames", 2),
                maxTorque = estimate(350.0, "Nm", 0, 0.05, "fallback: no frames", 1),
                maxRpm = estimate(6_500.0, "rpm", 0, 0.05, "fallback: no frames", 0),
                idleRpm = estimate(900.0, "rpm", 0, 0.05, "fallback: no frames", 0),
            ),
            drivetrain = ForzaDrivetrainEstimate(
                wheelRadius = estimate(DEFAULT_WHEEL_RADIUS, "m", 0, 0.05, "fallback: no frames", 4),
                gearRatios = emptyList(),
                gearRatiosNote = "No gear samples; Jolt default ratios are kept.",
            ),
            massAndDrag = ForzaMassEstimate(
                mass = estimate(mass, "kg", 0, 0.05, "fallback: class/PI default", 1),
                dragArea = estimate(DEFAULT_DRAG_AREA, "m^2", 0, 0.05, "fallback: generic CdA", 3),
                rollingResistance = estimate(DEFAULT_ROLLING_RESISTANCE, "1", 0, 0.05, "fallback: generic Crr", 4),
                fitSamples = 0,
                fitR2 = 0.0,
            ),
            brakes = ForzaBrakeEstimate(
                brakeTorque = estimate(mass * 0.5 * gravity * DEFAULT_WHEEL_RADIUS / 4.0, "Nm", 0, 0.05, "fallback: 0.5 g", 1),
                maxDecelG = estimate(0.5, "g", 0, 0.05, "fallback: no frames", 3),
            ),
            tires = ForzaTireEstimate(
                gripCoefficient = estimate(1.0, "1", 0, 0.05, "fallback: no frames", 3),
                downforceTrend = estimate(0.0, "1/m", 0, 0.05, "fallback: no frames", 5),
                maxSteerAngle = estimate(35.0, "deg", 0, 0.05, "fallback: 35 deg", 2),
            ),
            chassis = chassis,
            warnings = listOf(
                "No analysable frames; every value is a generic fallback.",
                "Record a session with speed, rpm, wheel_speed, power_w and position before using this preset.",
            ),
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Numeric helpers
    // ---------------------------------------------------------------------------------------------

    private fun estimate(
        value: Double,
        unit: String,
        samples: Int,
        confidence: Double,
        method: String,
        digits: Int,
    ): ForzaEstimate = ForzaEstimate(
        value = roundTo(value, digits),
        unit = unit,
        samples = samples,
        confidence = roundTo(confidence.coerceIn(0.0, 1.0), 3),
        method = method,
    )

    private fun engineRadPerSecond(rpm: Double): Double = rpm * 2.0 * PI / 60.0

    private fun sampleConfidence(samples: Int, target: Int): Double =
        (samples.toDouble() / target.coerceAtLeast(1)).coerceIn(0.0, 1.0)

    private fun relativeMad(values: List<Double>, center: Double): Double {
        val medianValue = median(values.map { abs(it - center) }) ?: return 1.0
        return if (abs(center) < 1e-9) 1.0 else (medianValue / abs(center)).coerceIn(0.0, 1.0)
    }

    private fun robustFit(rows: List<FitRow>): FitResult? {
        if (rows.size < MIN_FIT_ROWS) return null
        var active = rows
        repeat(3) {
            val coefficients = leastSquares(active) ?: return null
            val residuals = active.map { it.y - dot(coefficients, it.x) }
            val center = median(residuals) ?: return null
            val mad = median(residuals.map { abs(it - center) }) ?: return null
            val sigma = mad * 1.4826
            val threshold = if (sigma > 1e-9) 3.0 * sigma else Double.MAX_VALUE
            val next = active.filterIndexed { index, _ ->
                abs(residuals[index] - center) <= threshold
            }
            if (next.size == active.size || next.size < maxOf(MIN_FIT_ROWS, active.size / 2)) {
                return FitResult(coefficients, active, rSquared(active, coefficients))
            }
            active = next
        }
        val coefficients = leastSquares(active) ?: return null
        return FitResult(coefficients, active, rSquared(active, coefficients))
    }

    private fun leastSquares(rows: List<FitRow>): DoubleArray? {
        if (rows.isEmpty()) return null
        val width = rows.first().x.size
        if (rows.any { it.x.size != width }) return null
        val normal = Array(width) { DoubleArray(width) }
        val right = DoubleArray(width)
        for (row in rows) {
            for (i in 0 until width) {
                right[i] += row.x[i] * row.y
                for (j in 0 until width) {
                    normal[i][j] += row.x[i] * row.x[j]
                }
            }
        }
        return solveLinear(normal, right)
    }

    private fun solveLinear(matrix: Array<DoubleArray>, right: DoubleArray): DoubleArray? {
        val size = right.size
        val augmented = Array(size) { row ->
            DoubleArray(size + 1) { column ->
                if (column < size) matrix[row][column] else right[row]
            }
        }
        for (column in 0 until size) {
            var pivot = column
            for (row in column + 1 until size) {
                if (abs(augmented[row][column]) > abs(augmented[pivot][column])) {
                    pivot = row
                }
            }
            if (abs(augmented[pivot][column]) < 1e-12) return null
            if (pivot != column) {
                val swap = augmented[column]
                augmented[column] = augmented[pivot]
                augmented[pivot] = swap
            }
            val diagonal = augmented[column][column]
            for (entry in column..size) {
                augmented[column][entry] /= diagonal
            }
            for (row in 0 until size) {
                if (row == column) continue
                val factor = augmented[row][column]
                if (factor == 0.0) continue
                for (entry in column..size) {
                    augmented[row][entry] -= factor * augmented[column][entry]
                }
            }
        }
        return DoubleArray(size) { augmented[it][size] }
    }

    private fun rSquared(rows: List<FitRow>, coefficients: DoubleArray): Double {
        val mean = rows.map { it.y }.average()
        var residual = 0.0
        var total = 0.0
        for (row in rows) {
            val predicted = dot(coefficients, row.x)
            residual += (row.y - predicted) * (row.y - predicted)
            total += (row.y - mean) * (row.y - mean)
        }
        return if (total < 1e-12) 0.0 else (1.0 - residual / total).coerceIn(0.0, 1.0)
    }

    private fun dot(left: DoubleArray, right: DoubleArray): Double {
        var sum = 0.0
        for (index in left.indices) {
            sum += left[index] * right[index]
        }
        return sum
    }

    private fun median(values: List<Double>): Double? = percentile(values, 0.5)

    private fun percentile(values: List<Double>, percentile: Double): Double? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val position = percentile.coerceIn(0.0, 1.0) * (sorted.size - 1)
        val lower = floor(position).toInt()
        val upper = ceil(position).toInt()
        if (lower == upper) return sorted[lower]
        val fraction = position - lower
        return sorted[lower] * (1.0 - fraction) + sorted[upper] * fraction
    }

    private fun roundTo(value: Double, digits: Int): Double {
        if (!value.isFinite()) return 0.0
        val scale = when (digits) {
            0 -> 1.0
            1 -> 10.0
            2 -> 100.0
            3 -> 1_000.0
            4 -> 10_000.0
            else -> 100_000.0
        }
        val rounded = round(value * scale) / scale
        return if (abs(rounded) < 1e-12) 0.0 else rounded
    }

    private data class Sample(
        val timeSeconds: Double,
        val speed: Double,
        val wheelOmega: Double?,
        val slip: Double?,
        val throttle: Double,
        val brake: Double,
        val steer: Double,
        val rpm: Double?,
        val rpmMax: Double?,
        val gear: Int?,
        val powerW: Double?,
        val torqueNm: Double?,
        val x: Double?,
        val z: Double?,
    )

    private data class FitRow(val x: DoubleArray, val y: Double)

    private data class FitResult(
        val coefficients: DoubleArray,
        val rows: List<FitRow>,
        val r2: Double,
    )

    private data class GearCandidate(
        val gear: Int,
        val ratio: Double,
        val samples: Int,
        val confidence: Double,
    )

    private data class LateralSample(val speedSquared: Double, val lateralAcceleration: Double)

    private data class TireFit(
        val gripCoefficient: ForzaEstimate,
        val downforceTrend: ForzaEstimate,
    )

    private companion object {
        const val HORSEPOWER_W = 745.699872
        const val DEFAULT_POWER_W = 150_000.0
        const val DEFAULT_WHEEL_RADIUS = 0.35
        const val DEFAULT_DRAG_AREA = 0.70
        const val DEFAULT_ROLLING_RESISTANCE = 0.012
        const val DRIVETRAIN_EFFICIENCY = 0.90
        const val MAX_GRIP_SLIP = 0.12
        const val MAX_ACCELERATION = 30.0
        const val MIN_FIT_ROWS = 6
        const val MIN_GRIP_ROWS = 8
    }
}
