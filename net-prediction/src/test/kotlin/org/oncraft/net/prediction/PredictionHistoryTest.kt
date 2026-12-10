package org.oncraft.net.prediction

import org.junit.jupiter.api.Test
import org.oncraft.core.errors.Result
import org.oncraft.net.NetCommand
import org.oncraft.net.mode.PlayerWorldState
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PredictionHistoryTest {

    @Test
    fun `records states by tick and trims the oldest entry`() {
        val history = PredictionHistory(capacity = 3)
        repeat(5) { tick ->
            history.record(input(tick), state(tick)).getOrThrow()
        }

        assertEquals(3, history.size)
        assertEquals(2L, history.oldestTick)
        assertEquals(4L, history.newestTick)
        assertNull(history.stateAt(1L))
        assertEquals(state(2), history.stateAt(2L))
        assertEquals(input(4).commands, history.inputAt(4L)?.commands)
    }

    @Test
    fun `duplicate or rewound ticks are rejected`() {
        val history = PredictionHistory(capacity = 8)
        history.record(input(3), state(3)).getOrThrow()
        assertIs<Result.Failure>(history.record(input(3), state(3)))
        assertIs<Result.Failure>(history.record(input(2), state(2)))
        assertEquals(1, history.size)
    }

    @Test
    fun `discardBefore removes acknowledged input`() {
        val history = PredictionHistory(capacity = 8)
        repeat(6) { history.record(input(it), state(it)).getOrThrow() }
        assertEquals(3, history.discardBefore(3L))
        assertEquals(3L, history.oldestTick)
        assertEquals(3, history.size)
        assertEquals(0, history.discardBefore(0L))
    }

    @Test
    fun `range helpers require contiguous retained ticks`() {
        val history = PredictionHistory(capacity = 8)
        repeat(5) { history.record(input(it), state(it)).getOrThrow() }

        assertTrue(history.hasEntries(1L, 5L))
        assertTrue(!history.hasEntries(1L, 6L))
        assertTrue(!history.hasEntries(-1L, 2L))
        assertEquals(listOf(1L, 2L), history.inputsInRange(1L, 3L).map { it.tick })
    }

    @Test
    fun `state refresh updates an existing entry`() {
        val history = PredictionHistory(capacity = 4)
        history.record(input(1), state(1, x = 1.0)).getOrThrow()
        assertTrue(history.updateStateAt(1L, state(1, x = 9.0)))
        assertEquals(9.0, history.stateAt(1L)?.x)
        assertTrue(!history.updateStateAt(2L, state(2)))
    }

    @Test
    fun `clear empties the history`() {
        val history = PredictionHistory(capacity = 4)
        history.record(input(1), state(1)).getOrThrow()
        history.clear()
        assertEquals(0, history.size)
        assertNull(history.oldestTick)
    }

    private fun input(tick: Int): PredictedInput = PredictedInput(
        tick.toLong(),
        listOf(NetCommand("thrust", mapOf("amount" to "1"))),
    )

    private fun state(tick: Int, x: Double = tick.toDouble()): PlayerWorldState =
        PlayerWorldState("player-1", x, 0.0, 0.0, 0.0, 0.0)
}
