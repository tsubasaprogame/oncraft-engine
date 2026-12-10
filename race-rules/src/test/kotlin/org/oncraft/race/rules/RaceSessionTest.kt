package org.oncraft.race.rules

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RaceSessionTest {

    @Test
    fun `countdown decrements per tick and becomes racing exactly at the configured tick`() {
        val session = RaceSession(RaceRulesConfig(lapCount = 1, checkpointCount = 2, countdownTicks = 3))

        assertEquals(RacePhase.COUNTDOWN, session.phase)
        assertEquals(3L, session.countdownRemainingTicks)

        assertEquals(2L, session.step(0L, listOf(progress("car", 0, 0))).countdownRemainingTicks)
        assertEquals(RacePhase.COUNTDOWN, session.phase)
        assertEquals(1L, session.step(1L, listOf(progress("car", 0, 0))).countdownRemainingTicks)
        val lastCountdown = session.step(2L, listOf(progress("car", 0, 0)))
        assertEquals(RacePhase.COUNTDOWN, lastCountdown.phase)
        assertEquals(0L, lastCountdown.countdownRemainingTicks)

        val racing = session.step(3L, listOf(progress("car", 0, 0)))
        assertEquals(RacePhase.RACING, racing.phase)
        assertEquals(0L, racing.countdownRemainingTicks)
        val transition = racing.events.filterIsInstance<RaceEvent.PhaseChanged>().single()
        assertEquals(RacePhase.COUNTDOWN, transition.from)
        assertEquals(RacePhase.RACING, transition.to)
        assertEquals(3L, transition.tick)
    }

    @Test
    fun `countdown zero starts racing on the first tick`() {
        val session = RaceSession(RaceRulesConfig(lapCount = 1, checkpointCount = 1))
        assertEquals(RacePhase.RACING, session.phase)

        val result = session.step(0L, listOf(progress("car", 0, 0)))
        assertEquals(RacePhase.RACING, result.phase)
        assertTrue(result.events.isEmpty())
    }

    @Test
    fun `lap completion records last lap and keeps the best lap`() {
        val session = RaceSession(RaceRulesConfig(lapCount = 3, checkpointCount = 2))
        session.step(0L, listOf(progress("car", 0, 0)))

        session.step(10L, listOf(progress("car", 1, 0)))
        val first = assertNotNull(session.car("car"))
        assertEquals(10L, first.lastLapTicks)
        assertEquals(10L, first.bestLapTicks)
        assertFalse(first.finished)

        session.step(20L, listOf(progress("car", 1, 1)))
        session.step(30L, listOf(progress("car", 2, 0)))
        val second = assertNotNull(session.car("car"))
        assertEquals(20L, second.lastLapTicks)
        assertEquals(10L, second.bestLapTicks)

        session.step(45L, listOf(progress("car", 3, 0)))
        val third = assertNotNull(session.car("car"))
        assertEquals(15L, third.lastLapTicks)
        assertEquals(10L, third.bestLapTicks)
        assertTrue(third.finished)
        assertEquals(45L, third.finishTick)
        assertEquals(1, third.finishPosition)
        assertEquals(RacePhase.FINISHED, session.phase)

        val finish = session.step(46L, listOf(progress("car", 3, 0)))
            .events
            .filterIsInstance<RaceEvent.CarFinished>()
        assertTrue(finish.isEmpty(), "finish must be recorded exactly once")

        // Driving another lap after the classification is final must not crash or rewrite times.
        val extra = session.step(60L, listOf(progress("car", 4, 0)))
        assertTrue(extra.events.isEmpty())
        assertEquals(4, assertNotNull(session.car("car")).lapsCompleted)
        assertEquals(15L, assertNotNull(session.car("car")).lastLapTicks)
        assertEquals(RacePhase.FINISHED, session.phase)
    }

    @Test
    fun `finish event reports the finishing tick and total race ticks`() {
        val session = RaceSession(RaceRulesConfig(lapCount = 1, checkpointCount = 1, countdownTicks = 5))
        session.step(0L, listOf(progress("car", 0, 0)))
        session.step(5L, listOf(progress("car", 0, 0)))
        val result = session.step(35L, listOf(progress("car", 1, 0)))

        val event = result.events.filterIsInstance<RaceEvent.CarFinished>().single()
        assertEquals("car", event.carId)
        assertEquals(1, event.position)
        assertEquals(35L, event.tick)
        assertEquals(30L, event.totalTicks)
        assertEquals(30L, assertNotNull(session.car("car")).bestLapTicks)
    }

    @Test
    fun `a car first observed on its final lap is marked finished`() {
        val session = RaceSession(RaceRulesConfig(lapCount = 1, checkpointCount = 2))
        val result = session.step(5L, listOf(progress("late", 1, 0)))

        val car = assertNotNull(session.car("late"))
        assertTrue(car.finished)
        assertEquals(5L, car.finishTick)
        assertEquals(1, car.finishPosition)
        assertEquals(RacePhase.FINISHED, result.phase)
        assertEquals("late", result.events.filterIsInstance<RaceEvent.CarFinished>().single().carId)
    }

    @Test
    fun `standings put finished cars first by finish tick`() {
        val session = RaceSession(RaceRulesConfig(lapCount = 1, checkpointCount = 2))
        session.step(0L, listOf(progress("a", 0, 0), progress("b", 0, 0), progress("c", 0, 0)))

        session.step(5L, listOf(progress("b", 1, 0), progress("a", 0, 1), progress("c", 0, 1)))
        val first = session.standings()
        assertEquals(listOf("a", "b", "c"), first.map { it.carId }.sorted())
        assertEquals("b", first.first().carId)
        assertTrue(first.first().finished)

        session.step(8L, listOf(progress("a", 1, 0), progress("b", 1, 0), progress("c", 0, 1)))
        val standings = session.standings()
        assertEquals(listOf("b", "a", "c"), standings.map { it.carId })
        assertEquals(listOf(1, 2, 3), standings.map { it.rank })
        assertTrue(standings[0].finished)
        assertTrue(standings[1].finished)
        assertFalse(standings[2].finished)
    }

    @Test
    fun `unfinished standings use laps checkpoint and progress before the id tiebreak`() {
        val session = RaceSession(RaceRulesConfig(lapCount = 2, checkpointCount = 3))
        session.step(0L, listOf(progress("c", 0, 0), progress("b", 0, 0), progress("a", 0, 0)))

        val standings = session.step(
            1L,
            listOf(
                progress("a", 0, 1, progress = 0.2f),
                progress("b", 0, 1, progress = 0.7f),
                progress("c", 1, 0, progress = 0f),
            ),
        ).standings

        // c has one completed lap; b and a share a checkpoint and are separated by progress.
        assertEquals(listOf("c", "b", "a"), standings.map { it.carId })
    }

    @Test
    fun `equal unfinished progress falls back to ascending id`() {
        val session = RaceSession(RaceRulesConfig(lapCount = 2, checkpointCount = 3))
        val standings = session.step(
            0L,
            listOf(progress("c", 0, 0), progress("a", 0, 0), progress("b", 0, 0)),
        ).standings
        assertEquals(listOf("a", "b", "c"), standings.map { it.carId })
    }

    @Test
    fun `missing cars keep their state and new cars start their lap clock on first sight`() {
        val session = RaceSession(RaceRulesConfig(lapCount = 2, checkpointCount = 2))
        session.step(0L, listOf(progress("a", 0, 0)))
        session.step(10L, listOf(progress("a", 1, 0)))
        assertEquals(10L, assertNotNull(session.car("a")).lastLapTicks)

        // a disappears for a few ticks; nothing advances and no error is raised.
        session.step(11L, emptyList())
        assertEquals(10L, assertNotNull(session.car("a")).lastLapTicks)
        assertEquals(1, assertNotNull(session.car("a")).lapsCompleted)

        // b appears mid-race at tick 12 and therefore starts its lap clock at 12.
        session.step(12L, listOf(progress("b", 0, 0)))
        assertNull(session.car("b")?.lastLapTicks)
        session.step(22L, listOf(progress("b", 1, 0)))
        assertEquals(10L, assertNotNull(session.car("b")).lastLapTicks)

        session.step(30L, listOf(progress("a", 2, 0)))
        assertEquals(20L, assertNotNull(session.car("a")).lastLapTicks)
    }

    @Test
    fun `a decreasing lap counter re-baselines without emitting a lap`() {
        val session = RaceSession(RaceRulesConfig(lapCount = 3, checkpointCount = 2))
        session.step(0L, listOf(progress("car", 0, 0)))
        session.step(10L, listOf(progress("car", 1, 0)))

        val rolledBack = session.step(20L, listOf(progress("car", 0, 0)))
        assertTrue(rolledBack.events.isEmpty())
        val state = assertNotNull(session.car("car"))
        assertEquals(0, state.lapsCompleted)
        assertEquals(10L, state.lastLapTicks)
        assertEquals(20L, state.lapStartTick)

        session.step(30L, listOf(progress("car", 1, 0)))
        assertEquals(10L, assertNotNull(session.car("car")).lastLapTicks)
    }

    @Test
    fun `restart clears cars and rewinds the countdown`() {
        val session = RaceSession(RaceRulesConfig(lapCount = 1, checkpointCount = 1, countdownTicks = 2))
        session.step(0L, listOf(progress("car", 0, 0)))
        session.step(2L, listOf(progress("car", 1, 0)))
        assertEquals(RacePhase.FINISHED, session.phase)

        session.restart()
        assertEquals(RacePhase.COUNTDOWN, session.phase)
        assertEquals(-1L, session.tick)
        assertTrue(session.cars().isEmpty())
        assertTrue(session.standings().isEmpty())
    }

    @Test
    fun `same feed produces identical state and events`() {
        fun run(): List<RaceTickResult> {
            val session = RaceSession(RaceRulesConfig(lapCount = 2, checkpointCount = 3))
            val feed = listOf(
                0L to listOf(progress("a", 0, 0), progress("b", 0, 0)),
                10L to listOf(progress("a", 1, 0), progress("b", 0, 1, 0.5f)),
                20L to listOf(progress("a", 1, 1), progress("b", 1, 0)),
                30L to listOf(progress("a", 2, 0), progress("b", 1, 1)),
            )
            return feed.map { (tick, cars) -> session.step(tick, cars) }
        }

        assertEquals(run(), run())
    }

    @Test
    fun `invalid ticks ids and progress are rejected with stable errors`() {
        val session = RaceSession(RaceRulesConfig(lapCount = 1, checkpointCount = 2))
        session.step(0L, listOf(progress("car", 0, 0)))

        assertMessageContains("non-negative") {
            session.step(-1L, emptyList())
        }
        assertMessageContains("increase monotonically") {
            session.step(0L, emptyList())
        }
        assertMessageContains("Duplicate race car id") {
            session.step(1L, listOf(progress("dup", 0, 0), progress("dup", 0, 0)))
        }
        assertMessageContains("nextCheckpointIndex must be in 0 until 2") {
            session.step(1L, listOf(progress("car", 0, 2)))
        }
        assertFailsWith<IllegalArgumentException> {
            progress("car", -1, 0)
        }
        assertFailsWith<IllegalArgumentException> {
            progress(" ", 0, 0)
        }
        assertFailsWith<IllegalArgumentException> {
            progress("car", 0, 0, progress = Float.NaN)
        }
    }

    @Test
    fun `lap jumps and lap completion during countdown are rejected`() {
        val jumping = RaceSession(RaceRulesConfig(lapCount = 3, checkpointCount = 1))
        jumping.step(0L, listOf(progress("car", 0, 0)))
        assertMessageContains("at most one") {
            jumping.step(1L, listOf(progress("car", 2, 0)))
        }

        val countingDown = RaceSession(RaceRulesConfig(lapCount = 3, checkpointCount = 1, countdownTicks = 10))
        countingDown.step(0L, listOf(progress("car", 0, 0)))
        assertMessageContains("not allowed") {
            countingDown.step(1L, listOf(progress("car", 1, 0)))
        }
    }

    @Test
    fun `config rejects non-positive laps checkpoints and negative countdown`() {
        assertFailsWith<IllegalArgumentException> {
            RaceRulesConfig(lapCount = 0, checkpointCount = 1)
        }
        assertFailsWith<IllegalArgumentException> {
            RaceRulesConfig(lapCount = 1, checkpointCount = 0)
        }
        assertFailsWith<IllegalArgumentException> {
            RaceRulesConfig(lapCount = 1, checkpointCount = 1, countdownTicks = -1L)
        }
    }

    private fun progress(
        id: String,
        laps: Int,
        nextCheckpoint: Int,
        progress: Float = 0f,
    ): RaceCarProgress = RaceCarProgress(
        id = id,
        lapsCompleted = laps,
        nextCheckpointIndex = nextCheckpoint,
        progress = progress,
    )

    private fun assertMessageContains(fragment: String, block: () -> Unit) {
        val error = assertFailsWith<IllegalArgumentException> { block() }
        assertTrue(
            error.message?.contains(fragment) == true,
            "expected '$fragment' in '${error.message}'",
        )
    }
}
