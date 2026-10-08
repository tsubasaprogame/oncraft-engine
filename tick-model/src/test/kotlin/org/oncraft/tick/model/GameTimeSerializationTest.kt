package org.oncraft.tick.model

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class GameTimeSerializationTest {

    private val mapper: ObjectMapper = jacksonObjectMapper()

    @Test
    fun game_time_roundtrip() {
        val original = GameTime(
            tick = 42,
            secondsPerTick = 2.0,
            timeScale = TimeScale.FAST
        )
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue<GameTime>(json)
        assertEquals(original.tick, restored.tick)
        assertEquals(original.secondsPerTick, restored.secondsPerTick, 0.0001)
        assertEquals(original.timeScale, restored.timeScale)
    }

    @Test
    fun game_time_with_defaults_roundtrip() {
        val original = GameTime()
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue<GameTime>(json)
        assertEquals(0, restored.tick)
        // TD-63: дефолт secondsPerTick = 40.0 (90 тиков = 1 час).
        assertEquals(40.0, restored.secondsPerTick, 0.0001)
        assertEquals(TimeScale.NORMAL, restored.timeScale)
    }

    @Test
    fun json_contains_tick() {
        val gt = GameTime(tick = 100)
        val json = mapper.writeValueAsString(gt)
        assertTrue(json.contains("\"tick\":100"))
    }

    @Test
    fun json_contains_seconds_per_tick() {
        val gt = GameTime(secondsPerTick = 2.5)
        val json = mapper.writeValueAsString(gt)
        assertTrue(json.contains("\"secondsPerTick\":2.5"))
    }

    @Test
    fun json_contains_time_scale() {
        val gt = GameTime(timeScale = TimeScale.FAST)
        val json = mapper.writeValueAsString(gt)
        assertTrue(json.contains("\"timeScale\":2.0"))
    }

    @Test
    fun json_does_not_contain_total_seconds() {
        val gt = GameTime(tick = 10, secondsPerTick = 2.0)
        val json = mapper.writeValueAsString(gt)
        assertFalse(json.contains("\"totalSeconds\""))
    }

    @Test
    fun json_does_not_contain_total_minutes() {
        val gt = GameTime(tick = 60)
        val json = mapper.writeValueAsString(gt)
        assertFalse(json.contains("\"totalMinutes\""))
    }

    @Test
    fun json_does_not_contain_total_hours() {
        val gt = GameTime(tick = 3600)
        val json = mapper.writeValueAsString(gt)
        assertFalse(json.contains("\"totalHours\""))
    }

    @Test
    fun time_scale_serializes_as_number() {
        val ts = TimeScale.of(2.5)
        val json = mapper.writeValueAsString(ts)
        assertEquals("2.5", json)
    }

    @Test
    fun time_scale_deserializes_from_number() {
        val json = "1.5"
        val restored = mapper.readValue<TimeScale>(json)
        assertEquals(1.5, restored.value, 0.0001)
    }

    @Test
    fun time_scale_normal_serializes_as_1_0() {
        val json = mapper.writeValueAsString(TimeScale.NORMAL)
        assertEquals("1.0", json)
    }

    @Test
    fun time_scale_paused_serializes_as_0_01() {
        val json = mapper.writeValueAsString(TimeScale.PAUSED)
        assertEquals("0.01", json)
    }

    @Test
    fun game_time_with_paused_time_scale() {
        val original = GameTime(
            tick = 0,
            secondsPerTick = 1.0,
            timeScale = TimeScale.PAUSED
        )
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue<GameTime>(json)
        assertEquals(TimeScale.PAUSED, restored.timeScale)
    }

    @Test
    fun game_time_with_slow_time_scale() {
        val original = GameTime(timeScale = TimeScale.SLOW)
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue<GameTime>(json)
        assertEquals(TimeScale.SLOW, restored.timeScale)
    }

    @Test
    fun game_time_with_very_fast_time_scale() {
        val original = GameTime(timeScale = TimeScale.VERY_FAST)
        val json = mapper.writeValueAsString(original)
        val restored = mapper.readValue<GameTime>(json)
        assertEquals(TimeScale.VERY_FAST, restored.timeScale)
    }
}
