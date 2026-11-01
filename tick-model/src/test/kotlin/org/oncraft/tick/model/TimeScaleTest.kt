package org.oncraft.tick.model

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TimeScaleTest {

    @Test
    fun normal_value_is_1_0() {
        assertEquals(1.0, TimeScale.NORMAL.value, 0.0001)
    }

    @Test
    fun paused_value_is_0_01() {
        assertEquals(0.01, TimeScale.PAUSED.value, 0.0001)
    }

    @Test
    fun slow_value_is_0_5() {
        assertEquals(0.5, TimeScale.SLOW.value, 0.0001)
    }

    @Test
    fun fast_value_is_2_0() {
        assertEquals(2.0, TimeScale.FAST.value, 0.0001)
    }

    @Test
    fun very_fast_value_is_5_0() {
        assertEquals(5.0, TimeScale.VERY_FAST.value, 0.0001)
    }

    @Test
    fun create_with_0_0_throws() {
        assertThrows(IllegalArgumentException::class.java) {
            TimeScale.of(0.0)
        }
    }

    @Test
    fun create_with_negative_throws() {
        assertThrows(IllegalArgumentException::class.java) {
            TimeScale.of(-1.0)
        }
    }

    @Test
    fun create_with_101_0_throws() {
        assertThrows(IllegalArgumentException::class.java) {
            TimeScale.of(101.0)
        }
    }

    @Test
    fun create_with_100_0_is_ok() {
        val ts = TimeScale.of(100.0)
        assertEquals(100.0, ts.value, 0.0001)
    }

    @Test
    fun create_with_50_0_is_ok() {
        val ts = TimeScale.of(50.0)
        assertEquals(50.0, ts.value, 0.0001)
    }

    @Test
    fun create_with_0_1_is_ok() {
        val ts = TimeScale.of(0.1)
        assertEquals(0.1, ts.value, 0.0001)
    }

    @Test
    fun toString_contains_value() {
        val ts = TimeScale.of(2.5)
        assertTrue(ts.toString().contains("2.5"))
    }
}
