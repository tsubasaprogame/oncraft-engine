package org.oncraft.race.rules

import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WaypointDriverTest {

    @Test
    fun `steering sign follows the target bearing`() {
        val driver = WaypointDriver()

        // World +X is to the right of the +Z heading, so the steer must be positive.
        val right = driver.drive(observation(target = DriverPoint(10f, 0f)))
        assertTrue(right.steer > 0f, "steer=${right.steer}")

        driver.reset()
        val left = driver.drive(observation(target = DriverPoint(-10f, 0f)))
        assertTrue(left.steer < 0f, "steer=${left.steer}")

        driver.reset()
        val ahead = driver.drive(observation(target = DriverPoint(0f, 10f)))
        assertTrue(abs(ahead.steer) < 1e-4f, "steer=${ahead.steer}")
    }

    @Test
    fun `steering is wrap safe around the plus minus pi boundary`() {
        val driver = WaypointDriver()
        // Heading 3.0 rad and bearing -3.0 rad are only ~0.283 rad apart across the wrap.
        val observation = DriverObservation(
            position = DriverPoint(0f, 0f),
            headingRadians = 3.0f,
            speed = 4f,
            target = DriverPoint(-1.411f, -9.9f),
        )
        val output = driver.drive(observation)
        assertTrue(output.steer > 0f, "steer=${output.steer}")
        assertTrue(output.steer < 0.8f, "wrap-safe steer should be small, got ${output.steer}")
    }

    @Test
    fun `target ahead commands forward throttle and no brake`() {
        val output = WaypointDriver().drive(
            observation(target = DriverPoint(0f, 30f), speed = 0f),
        )
        assertTrue(output.throttle > 0f, "throttle=${output.throttle}")
        assertEquals(0f, output.brake)
        assertTrue(output.throttle.isFinite() && output.throttle in 0f..1f)
    }

    @Test
    fun `high speed into a sharp corner brakes instead of accelerating`() {
        val output = WaypointDriver().drive(
            observation(target = DriverPoint(10f, 2f), speed = 30f),
        )
        assertEquals(0f, output.throttle)
        assertTrue(output.brake > 0f, "brake=${output.brake}")
        assertTrue(output.brake in 0f..1f)
    }

    @Test
    fun `target behind at low speed selects reverse`() {
        val output = WaypointDriver().drive(
            observation(target = DriverPoint(0f, -20f), speed = 0f),
        )
        assertTrue(output.throttle < 0f, "throttle=${output.throttle}")
        assertEquals(0f, output.brake)
        assertTrue(output.steer.isFinite() && output.steer in -1f..1f)
    }

    @Test
    fun `a stuck car eventually reverses and then resumes forward driving`() {
        val config = WaypointDriverConfig(stuckTicks = 5, reverseTicks = 6)
        val driver = WaypointDriver(config)
        val stuck = observation(target = DriverPoint(0f, 30f), speed = 0f)

        val outputs = ArrayList<DriverInput>()
        repeat(5) { outputs += driver.drive(stuck) }
        assertTrue(outputs.any { it.throttle < 0f }, "expected reverse: $outputs")
        assertTrue(driver.isReversing)

        repeat(6) { outputs += driver.drive(stuck) }
        assertTrue(outputs.takeLast(6).all { it.throttle < 0f })

        // After the reverse burst, a moving observation is enough to drive forward again.
        val forward = driver.drive(observation(target = DriverPoint(0f, 30f), speed = 8f))
        assertTrue(forward.throttle >= 0f, "throttle=${forward.throttle}")
    }

    @Test
    fun `repeated calls with the same moving observation are identical`() {
        val driver = WaypointDriver()
        val observation = observation(target = DriverPoint(12f, 15f), speed = 9f)
        assertEquals(driver.drive(observation), driver.drive(observation))
    }

    @Test
    fun `two drivers fed the same sequence produce identical outputs`() {
        val left = WaypointDriver()
        val right = WaypointDriver()
        val observations = listOf(
            observation(target = DriverPoint(8f, 20f), speed = 0f),
            observation(target = DriverPoint(8f, 20f), speed = 0f),
            observation(target = DriverPoint(8f, 20f), speed = 0f),
            observation(target = DriverPoint(0f, -10f), speed = 0.5f),
            observation(target = DriverPoint(-6f, 14f), speed = 12f, next = DriverPoint(-20f, 30f)),
            observation(target = DriverPoint(-6f, 14f), speed = 12f, next = DriverPoint(-20f, 30f)),
        )
        val leftOutputs = observations.map(left::drive)
        val rightOutputs = observations.map(right::drive)
        assertEquals(leftOutputs, rightOutputs)
    }

    @Test
    fun `reset restores a fresh deterministic controller`() {
        val driver = WaypointDriver(WaypointDriverConfig(stuckTicks = 3, reverseTicks = 4))
        val stuck = observation(target = DriverPoint(0f, 30f), speed = 0f)
        repeat(4) { driver.drive(stuck) }
        driver.reset()

        val fresh = WaypointDriver(WaypointDriverConfig(stuckTicks = 3, reverseTicks = 4))
        assertEquals(fresh.drive(stuck), driver.drive(stuck))
    }

    @Test
    fun `next target lookahead changes the aim without breaking limits`() {
        val driver = WaypointDriver()
        val target = DriverPoint(0f, 10f)
        val next = DriverPoint(20f, 10f)
        val plain = driver.drive(observation(target = target, speed = 5f))
        driver.reset()
        val lookAhead = driver.drive(observation(target = target, speed = 5f, next = next))
        assertTrue(lookAhead.steer > plain.steer, "look-ahead should aim right")
        assertTrue(lookAhead.steer in -1f..1f)
    }

    @Test
    fun `outputs stay finite and clamped for extreme observations`() {
        val output = WaypointDriver().drive(
            DriverObservation(
                position = DriverPoint(0f, 0f),
                headingRadians = 100f,
                speed = 1_000_000f,
                target = DriverPoint(1_000_000f, -1_000_000f),
                nextTarget = DriverPoint(-1_000_000f, 1_000_000f),
            ),
        )
        assertTrue(output.throttle.isFinite() && output.throttle in -1f..1f)
        assertTrue(output.steer.isFinite() && output.steer in -1f..1f)
        assertTrue(output.brake.isFinite() && output.brake in 0f..1f)
    }

    @Test
    fun `invalid config and observations are rejected`() {
        assertFailsWith<IllegalArgumentException> { WaypointDriverConfig(stuckTicks = 0) }
        assertFailsWith<IllegalArgumentException> { WaypointDriverConfig(reverseTicks = 0) }
        assertFailsWith<IllegalArgumentException> { WaypointDriverConfig(maxSpeed = 0f) }
        assertFailsWith<IllegalArgumentException> { WaypointDriverConfig(minSpeed = 30f, maxSpeed = 20f) }
        assertFailsWith<IllegalArgumentException> { WaypointDriverConfig(lookAheadBlend = 2f) }
        assertFailsWith<IllegalArgumentException> {
            DriverObservation(DriverPoint(0f, 0f), Float.NaN, 0f, DriverPoint(0f, 1f))
        }
        assertFailsWith<IllegalArgumentException> {
            DriverObservation(DriverPoint(0f, 0f), 0f, -1f, DriverPoint(0f, 1f))
        }
    }

    private fun observation(
        target: DriverPoint,
        speed: Float = 5f,
        next: DriverPoint? = null,
    ): DriverObservation = DriverObservation(
        position = DriverPoint(0f, 0f),
        headingRadians = 0f,
        speed = speed,
        target = target,
        nextTarget = next,
    )
}
