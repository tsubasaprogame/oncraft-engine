package org.oncraft.app.slices.core

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * Плотность населения — параметр баланса, а не логика.
 *
 * Владелец должен менять её без пересборки, но мусор в системном свойстве
 * не должен выключать NPC или ронять запуск: пустой космос хуже дефолта.
 */
class AppConfigNpcPerHangarTest {

    private val key = "oncraft.npcPerHangar"

    @AfterEach
    fun cleanup() {
        System.clearProperty(key)
    }

    @Test
    fun `default density is 6 per hangar`() {
        System.clearProperty(key)
        assertEquals(6, AppConfig.DEFAULT_NPC_PER_HANGAR)
        assertEquals(6, AppConfig.readNpcPerHangar())
    }

    @Test
    fun `property overrides the default`() {
        System.setProperty(key, "12")
        assertEquals(12, AppConfig.readNpcPerHangar())
    }

    @Test
    fun `garbage falls back to default instead of crashing`() {
        System.setProperty(key, "много")
        assertEquals(6, AppConfig.readNpcPerHangar())
    }

    @Test
    fun `zero and negative are rejected`() {
        System.setProperty(key, "0")
        assertEquals(6, AppConfig.readNpcPerHangar(), "0 тихо выключил бы всех NPC")

        System.setProperty(key, "-5")
        assertEquals(6, AppConfig.readNpcPerHangar())
    }

    @Test
    fun `whitespace is trimmed`() {
        System.setProperty(key, "  9  ")
        assertEquals(9, AppConfig.readNpcPerHangar())
    }

    @Test
    fun `default config carries the value from the property`() {
        System.setProperty(key, "7")
        assertEquals(7, AppConfig.default().npcPerHangar)
    }

    @Test
    fun `fromArgs carries the value from the property`() {
        System.setProperty(key, "11")
        assertEquals(11, AppConfig.fromArgs(emptyArray()).npcPerHangar)
    }
}
