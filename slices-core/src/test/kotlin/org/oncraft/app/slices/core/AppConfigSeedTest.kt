package org.oncraft.app.slices.core

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class AppConfigSeedTest {
    private val key = "oncraft.seed"
    private val newKey = "oncraft.gameSeed"

    @AfterEach
    fun cleanup() {
        System.clearProperty(key)
        System.clearProperty(newKey)
    }

    @Test
    fun `valid property overrides fallback and is trimmed`() {
        System.setProperty(key, "  -42  ")
        assertEquals(-42L, AppConfig.readGameSeed { error("fallback must not run") })
    }

    @Test
    fun `gameSeed property takes precedence over legacy seed`() {
        System.setProperty(key, "111")
        System.setProperty(newKey, "222")
        assertEquals(222L, AppConfig.readGameSeed { error("fallback must not run") })
    }

    @Test
    fun `missing property uses current fallback`() {
        System.clearProperty(key)
        assertEquals(123L, AppConfig.readGameSeed { 123L })
    }

    @Test
    fun `garbage uses fallback instead of crashing`() {
        System.setProperty(key, "not-a-long")
        assertEquals(456L, AppConfig.readGameSeed { 456L })
    }

    @Test
    fun `default and fromArgs use the property`() {
        System.setProperty(key, "789")
        assertEquals(789L, AppConfig.default().gameSeed)
        assertEquals(789L, AppConfig.fromArgs(emptyArray()).gameSeed)
    }
}
