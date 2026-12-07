package org.oncraft.tick.model

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TickAccumulatorTest {

    @Test
    fun accumulator_starts_at_zero() {
        val acc = TickAccumulator()
        assertEquals(0.0, acc.residual, 1e-9)
    }

    @Test
    fun negative_residual_throws() {
        assertThrows(IllegalArgumentException::class.java) {
            TickAccumulator(-0.1)
        }
    }

    @Test
    fun residual_equal_to_one_throws() {
        assertThrows(IllegalArgumentException::class.java) {
            TickAccumulator(1.0)
        }
    }

    @Test
    fun zero_game_speed_throws() {
        val acc = TickAccumulator()
        assertThrows(IllegalArgumentException::class.java) {
            acc.step(0.0)
        }
    }

    @Test
    fun normal_speed_runs_one_tick_per_step() {
        var acc = TickAccumulator()
        var totalTicks = 0
        repeat(30) {
            val result = acc.step(1.0)
            totalTicks += result.ticksToRun
            acc = result.next
        }
        assertEquals(30, totalTicks)
        assertEquals(0.0, acc.residual, 1e-9)
    }

    @Test
    fun half_speed_runs_half_ticks() {
        var acc = TickAccumulator()
        var totalTicks = 0
        repeat(30) {
            val result = acc.step(0.5)
            totalTicks += result.ticksToRun
            acc = result.next
        }
        assertEquals(15, totalTicks)
    }

    @Test
    fun five_times_speed_runs_five_ticks_per_step() {
        var acc = TickAccumulator()
        var totalTicks = 0
        repeat(10) {
            val result = acc.step(5.0)
            totalTicks += result.ticksToRun
            acc = result.next
        }
        assertEquals(50, totalTicks)
        assertEquals(0.0, acc.residual, 1e-9)
    }

    @Test
    fun residual_persists_across_steps() {
        var acc = TickAccumulator()
        var result1 = acc.step(1.3)
        assertEquals(1, result1.ticksToRun)
        assertEquals(0.3, result1.next.residual, 1e-9)

        var result2 = result1.next.step(1.3)
        assertEquals(1, result2.ticksToRun)
        assertEquals(0.6, result2.next.residual, 1e-9)

        var result3 = result2.next.step(1.3)
        assertEquals(1, result3.ticksToRun)
        assertEquals(0.9, result3.next.residual, 1e-9)
    }

    @Test
    fun residual_carries_over_to_whole_tick() {
        var acc = TickAccumulator()
        var result1 = acc.step(1.5)
        assertEquals(1, result1.ticksToRun)
        assertEquals(0.5, result1.next.residual, 1e-9)

        var result2 = result1.next.step(1.5)
        assertEquals(2, result2.ticksToRun)
        assertEquals(0.0, result2.next.residual, 1e-9)
    }

    @Test
    fun determinism_same_input_same_output() {
        fun runSequence(gameSpeed: Double, iterations: Int): List<Pair<Int, Double>> {
            var acc = TickAccumulator()
            val results = mutableListOf<Pair<Int, Double>>()
            repeat(iterations) {
                val result = acc.step(gameSpeed)
                results.add(Pair(result.ticksToRun, result.next.residual))
                acc = result.next
            }
            return results
        }

        val seq1 = runSequence(1.0, 100)
        val seq2 = runSequence(1.0, 100)

        assertEquals(seq1.size, seq2.size)
        for (i in seq1.indices) {
            assertEquals(seq1[i].first, seq2[i].first)
            assertEquals(seq1[i].second, seq2[i].second, 1e-9)
        }
    }
}
