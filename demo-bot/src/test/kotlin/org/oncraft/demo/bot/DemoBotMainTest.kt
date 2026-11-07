package org.oncraft.demo.bot

import org.junit.jupiter.api.Test
import java.lang.reflect.InvocationTargetException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DemoBotMainTest {
    @Test
    fun `configured port accepts default and boundaries and rejects invalid values`() {
        withPort(null) {
            assertEquals(4747, configuredPort())
        }
        withPort("1") {
            assertEquals(1, configuredPort())
        }
        withPort("65535") {
            assertEquals(65535, configuredPort())
        }
        listOf("invalid", "0", "-1", "65536").forEach { value ->
            withPort(value) {
                assertFailsWith<IllegalArgumentException> { configuredPort() }
            }
        }
    }

    private fun withPort(value: String?, action: () -> Unit) {
        val previous = System.getProperty(PORT_PROPERTY)
        try {
            if (value == null) System.clearProperty(PORT_PROPERTY) else System.setProperty(PORT_PROPERTY, value)
            action()
        } finally {
            if (previous == null) System.clearProperty(PORT_PROPERTY) else System.setProperty(PORT_PROPERTY, previous)
        }
    }

    private fun configuredPort(): Int {
        val method = Class.forName("org.oncraft.demo.bot.DemoBotMainKt").getDeclaredMethod("configuredPort")
        method.isAccessible = true
        return try {
            method.invoke(null) as Int
        } catch (error: InvocationTargetException) {
            throw error.targetException
        }
    }

    private companion object {
        const val PORT_PROPERTY = "oncraft.render.port"
    }
}
