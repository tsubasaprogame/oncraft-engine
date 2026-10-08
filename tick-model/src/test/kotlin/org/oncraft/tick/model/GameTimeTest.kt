package org.oncraft.tick.model

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class GameTimeTest {

    @Test
    fun default_tick_is_0() {
        val gt = GameTime()
        assertEquals(0, gt.tick)
    }

    @Test
    fun default_seconds_per_tick_is_40() {
        // TD-63: 1 ход = 90 тиков = 1 игровой час.
        // 3600 сек / 90 тиков = 40 сек на тик.
        val gt = GameTime()
        assertEquals(40.0, gt.secondsPerTick, 0.0001)
    }

    @Test
    fun default_time_scale_is_normal() {
        val gt = GameTime()
        assertEquals(TimeScale.NORMAL, gt.timeScale)
    }

    @Test
    fun advance_increases_tick_by_1() {
        val gt = GameTime(tick = 5)
        val next = gt.advance()
        assertEquals(6, next.tick)
        assertEquals(5, gt.tick)
    }

    @Test
    fun advance_5_increases_by_5() {
        val gt = GameTime(tick = 10)
        val next = gt.advance(5)
        assertEquals(15, next.tick)
        assertEquals(10, gt.tick)
    }

    @Test
    fun advance_0_does_not_change() {
        val gt = GameTime(tick = 42)
        val next = gt.advance(0)
        assertEquals(42, next.tick)
    }

    @Test
    fun advance_negative_throws() {
        val gt = GameTime(tick = 10)
        assertThrows(IllegalArgumentException::class.java) {
            gt.advance(-1)
        }
    }

    @Test
    fun with_scale_changes_time_scale() {
        val gt = GameTime()
        val next = gt.withScale(TimeScale.FAST)
        assertEquals(TimeScale.FAST, next.timeScale)
        assertEquals(TimeScale.NORMAL, gt.timeScale)
    }

    @Test
    fun total_seconds_tick_10_seconds_per_tick_2_0() {
        val gt = GameTime(tick = 10, secondsPerTick = 2.0)
        assertEquals(20.0, gt.totalSeconds, 0.0001)
    }

    @Test
    fun total_seconds_tick_0() {
        val gt = GameTime(tick = 0, secondsPerTick = 5.0)
        assertEquals(0.0, gt.totalSeconds, 0.0001)
    }

    @Test
    fun total_minutes_tick_60_seconds_per_tick_1_0() {
        val gt = GameTime(tick = 60, secondsPerTick = 1.0)
        assertEquals(1.0, gt.totalMinutes, 0.0001)
    }

    @Test
    fun total_hours_tick_3600() {
        val gt = GameTime(tick = 3600, secondsPerTick = 1.0)
        assertEquals(1.0, gt.totalHours, 0.0001)
    }

    @Test
    fun formatted_tick_0_returns_0s() {
        val gt = GameTime(tick = 0, secondsPerTick = 1.0)
        assertEquals("0s", gt.formatted())
    }

    @Test
    fun formatted_tick_90_returns_1m_30s() {
        val gt = GameTime(tick = 90, secondsPerTick = 1.0)
        assertEquals("1m 30s", gt.formatted())
    }

    @Test
    fun formatted_tick_3661_returns_1h_1m_1s() {
        val gt = GameTime(tick = 3661, secondsPerTick = 1.0)
        assertEquals("1h 1m 1s", gt.formatted())
    }

    @Test
    fun formatted_tick_90000_returns_1d_1h_0m() {
        val gt = GameTime(tick = 90000, secondsPerTick = 1.0)
        assertEquals("1d 1h 0m", gt.formatted())
    }

    @Test
    fun formatted_with_hours_and_seconds() {
        val gt = GameTime(tick = 3723, secondsPerTick = 1.0)
        assertEquals("1h 2m 3s", gt.formatted())
    }

    @Test
    fun formatted_with_days_hours_and_minutes() {
        val gt = GameTime(tick = 100000, secondsPerTick = 1.0)
        val formatted = gt.formatted()
        assertTrue(formatted.startsWith("1d"))
    }

    @Test
    fun with_custom_values() {
        val gt = GameTime(
            tick = 100,
            secondsPerTick = 2.0,
            timeScale = TimeScale.FAST
        )
        assertEquals(100, gt.tick)
        assertEquals(2.0, gt.secondsPerTick, 0.0001)
        assertEquals(TimeScale.FAST, gt.timeScale)
        assertEquals(200.0, gt.totalSeconds, 0.0001)
    }

    @Test
    fun zero_seconds_per_tick_throws() {
        assertThrows(IllegalArgumentException::class.java) {
            GameTime(secondsPerTick = 0.0)
        }
    }

    @Test
    fun negative_seconds_per_tick_throws() {
        assertThrows(IllegalArgumentException::class.java) {
            GameTime(secondsPerTick = -1.0)
        }
    }
}
