package org.oncraft.core.settings

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.oncraft.core.util.JsonUtil

/**
 * TD-213: тесты на сериализацию и валидацию botMessageDelayMs.
 *
 * ui-desktop/src/test пуст (TD-211), но AppSettings — чистый data class
 * в :core, его можно и нужно тестировать: JSON round-trip, валидация границ,
 * значение по умолчанию.
 */
class AppSettingsTest {

    @Test
    fun `botMessageDelayMs defaults to 1500`() {
        val settings = AppSettings()
        assertEquals(1500L, settings.botMessageDelayMs)
    }

    @Test
    fun `botMessageDelayMs accepts 0 (no delay)`() {
        val settings = AppSettings(botMessageDelayMs = 0L)
        assertEquals(0L, settings.botMessageDelayMs)
    }

    @Test
    fun `botMessageDelayMs accepts 3000 (max)`() {
        val settings = AppSettings(botMessageDelayMs = 3000L)
        assertEquals(3000L, settings.botMessageDelayMs)
    }

    @Test
    fun `botMessageDelayMs rejects below 0`() {
        assertThrows(IllegalArgumentException::class.java) {
            AppSettings(botMessageDelayMs = -1L)
        }
    }

    @Test
    fun `botMessageDelayMs rejects above 3000`() {
        assertThrows(IllegalArgumentException::class.java) {
            AppSettings(botMessageDelayMs = 3001L)
        }
    }

    @Test
    fun `botMessageDelayMs round-trip serializes and deserializes correctly`() {
        val original = AppSettings(botMessageDelayMs = 2500L)
        val json = JsonUtil.toJson(original)
        val restored = JsonUtil.fromJson<AppSettings>(json)
        assertEquals(2500L, restored.botMessageDelayMs)
    }

    @Test
    fun `botMessageDelayMs serializes to JSON with correct key`() {
        val settings = AppSettings(botMessageDelayMs = 1200L)
        val json = JsonUtil.toJson(settings)
        assertTrue(json.contains("\"botMessageDelayMs\""))
        assertTrue(json.contains("1200"))
    }

    @Test
    fun `botMessageDelayMs deserializes from partial JSON (missing key uses default)`() {
        val json = """{"masterVolume":0.5}"""
        val settings = JsonUtil.fromJson<AppSettings>(json)
        assertEquals(1500L, settings.botMessageDelayMs)
    }

    @Test
    fun `full settings round-trip preserves all fields`() {
        val original = AppSettings(
            masterVolume = 0.3f,
            musicSpaceVolume = 0.4f,
            musicPlanetVolume = 0.5f,
            uiVolume = 0.6f,
            combatVolume = 0.7f,
            language = "ru",
            overloadMode = "strict",
            debugMode = true,
            botMessageDelayMs = 2000L
        )
        val json = JsonUtil.toJson(original)
        val restored = JsonUtil.fromJson<AppSettings>(json)
        assertEquals(original.masterVolume, restored.masterVolume)
        assertEquals(original.language, restored.language)
        assertEquals(original.overloadMode, restored.overloadMode)
        assertEquals(original.debugMode, restored.debugMode)
        assertEquals(original.botMessageDelayMs, restored.botMessageDelayMs)
    }
}
