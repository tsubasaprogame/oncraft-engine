package org.oncraft.forza.telemetry

import org.junit.jupiter.api.Test
import kotlin.math.sin
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tolerances are deliberately loose because the estimator is a robust regression over synthetic
 * samples, not a simulation: power/torque +/-3 %, mass +/-2 %, CdA +/-3 %, wheel radius +/-0.5 %,
 * gear ratio +/-1 %, grip +/-10 %, downforce trend +/-30 %, brake torque +/-25 %.
 */
class ForzaPhysicsEstimatorTest {
    private val estimator = ForzaPhysicsEstimator()

    @Test
    fun `recovers mass drag wheel radius gears power and torque from a synthetic session`() {
        val session = TestSessions.acceleratingAndBraking()
        val preset = estimator.estimate(session)

        val expectedPower = session.frames
            .filter { it.throttle != null && it.throttle!! > 0.5 }
            .maxOf { frame ->
                val speed = frame.speedMs!!
                val time = frame.timeSeconds!!
                val acceleration = 2.0 + 0.6 * sin(time * 0.7)
                TestSessions.MASS_KG * acceleration * speed +
                    0.5 * TestSessions.AIR_DENSITY * TestSessions.DRAG_AREA_M2 * speed * speed * speed +
                    TestSessions.ROLLING_RESISTANCE * TestSessions.MASS_KG * TestSessions.GRAVITY * speed
            }
        val expectedHp = expectedPower / 745.699872
        assertEquals(expectedHp, preset.engine.maxPower.value, expectedHp * 0.03)
        assertEquals(7_000.0, preset.engine.maxRpm.value, 1.0)

        assertEquals(TestSessions.MASS_KG, preset.massAndDrag.mass.value, TestSessions.MASS_KG * 0.02)
        assertEquals(TestSessions.DRAG_AREA_M2, preset.massAndDrag.dragArea.value, TestSessions.DRAG_AREA_M2 * 0.03)
        assertEquals(
            TestSessions.ROLLING_RESISTANCE,
            preset.massAndDrag.rollingResistance.value,
            TestSessions.ROLLING_RESISTANCE * 0.05,
        )
        assertTrue(preset.massAndDrag.fitSamples > 100, "sample count=${preset.massAndDrag.fitSamples}")
        assertTrue(preset.massAndDrag.fitR2 > 0.99, "r2=${preset.massAndDrag.fitR2}")

        assertEquals(TestSessions.WHEEL_RADIUS_M, preset.drivetrain.wheelRadius.value, 0.002)
        assertEquals(TestSessions.GEAR_RATIOS.size, preset.drivetrain.gearRatios.size)
        for (ratio in preset.drivetrain.gearRatios) {
            val expected = TestSessions.GEAR_RATIOS[ratio.gear - 1]
            assertEquals(expected, ratio.ratio, expected * 0.01, "gear ${ratio.gear}")
        }
        assertEquals(1.0, preset.drivetrain.gearRatios.maxBy { it.gear }.relativeRatio, 1e-9)
        assertTrue(preset.drivetrain.gearRatios.all { it.samples > 5 })

        // Braking torque = m * 4 m/s^2 * r / 4 wheels after drag/rolling removal.
        val expectedBrake = TestSessions.MASS_KG * 4.0 * TestSessions.WHEEL_RADIUS_M / 4.0
        assertEquals(expectedBrake, preset.brakes.brakeTorque.value, expectedBrake * 0.25)
        assertTrue(preset.brakes.maxDecelG.value > 0.3)
    }

    @Test
    fun `recovers grip downforce trend and max steer from position curvature`() {
        val preset = estimator.estimate(TestSessions.circle())

        assertEquals(1.3, preset.tires.gripCoefficient.value, 0.13)
        assertEquals(0.0008, preset.tires.downforceTrend.value, 0.00024)
        assertEquals(28.0, preset.tires.maxSteerAngle.value, 2.8)
        assertTrue(preset.tires.gripCoefficient.samples > 100)
        assertTrue(preset.tires.maxSteerAngle.samples > 5)
    }

    @Test
    fun `missing optional signals use documented fallbacks`() {
        val preset = estimator.estimate(TestSessions.sparse())

        assertTrue(preset.engine.maxPower.method.startsWith("fallback"))
        assertEquals(0, preset.drivetrain.wheelRadius.samples)
        assertTrue(preset.drivetrain.gearRatios.isEmpty())
        assertTrue(preset.massAndDrag.mass.method.startsWith("fallback"))
        assertTrue(preset.tires.gripCoefficient.method.startsWith("fallback"))
        assertTrue(preset.tires.maxSteerAngle.method.startsWith("fallback"))
        assertTrue(preset.warnings.any { it.contains("fallback") })
        assertTrue(preset.warnings.isNotEmpty())

        val values = listOf(
            preset.engine.maxPower.value,
            preset.engine.maxTorque.value,
            preset.massAndDrag.mass.value,
            preset.massAndDrag.dragArea.value,
            preset.drivetrain.wheelRadius.value,
            preset.tires.gripCoefficient.value,
            preset.tires.downforceTrend.value,
            preset.tires.maxSteerAngle.value,
        )
        assertTrue(values.all { it.isFinite() })
    }

    @Test
    fun `empty session still produces a valid fallback preset`() {
        val session = ForzaSessionReader.fromFrames(emptyList())
        val preset = estimator.estimate(session)

        assertEquals(ForzaCarPreset.SCHEMA_VERSION, preset.schemaVersion)
        assertEquals(0, preset.source.frames)
        assertTrue(preset.warnings.first().contains("No analysable frames"))
        assertTrue(preset.engine.maxPower.value > 0.0)
    }

    @Test
    fun `preset json is deterministic`() {
        val preset = estimator.estimate(TestSessions.acceleratingAndBraking())
        val first = ForzaPresetJson.toJson(preset)
        val second = ForzaPresetJson.toJson(preset)
        assertEquals(first, second)
        assertEquals(preset, ForzaPresetJson.fromJson(first))
    }

    @Test
    fun `gear ratio normalisation uses the top gear as one`() {
        val preset = estimator.estimate(TestSessions.acceleratingAndBraking())
        val top = preset.drivetrain.gearRatios.maxBy { it.gear }
        val first = preset.drivetrain.gearRatios.minBy { it.gear }
        assertEquals(1.0, top.relativeRatio, 1e-9)
        assertEquals(first.ratio / top.ratio, first.relativeRatio, 1e-3)
        assertTrue(first.relativeRatio > top.relativeRatio)
        assertTrue(preset.drivetrain.gearRatios.zipWithNext().all { (a, b) -> a.ratio > b.ratio })
        assertTrue(TestSessions.GEAR_RATIOS.first() > TestSessions.GEAR_RATIOS.last())
        // Sanity: the absolute estimate is in engine rad/s per wheel rad/s, not rpm.
        assertTrue(top.ratio in 1.0..20.0, "top ratio=${top.ratio}")
    }
}
