package org.oncraft.blueprint.engine

import org.oncraft.blueprint.model.AssetRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AssetRegistryTest {

    private fun registry(): AssetRegistry {
        return AssetRegistry().apply {
            register("ship", "ships/default")
            register("module", "modules/default")
        }
    }

    @Test
    fun `custom wins over standard and default`() {
        val r = registry()
        val result = r.resolve(
            "ship",
            AssetRef(custom = "ships/custom_x", standard = "ships/std_y")
        )
        assertEquals("ships/custom_x", result)
    }

    @Test
    fun `standard used when custom null`() {
        val r = registry()
        val result = r.resolve("ship", AssetRef(standard = "ships/std_y"))
        assertEquals("ships/std_y", result)
    }

    @Test
    fun `default used when custom and standard null`() {
        val r = registry()
        val result = r.resolve("ship", AssetRef())
        assertEquals("ships/default", result)
    }

    @Test
    fun `null ref falls back to default`() {
        val r = registry()
        val result = r.resolve("ship", null)
        assertEquals("ships/default", result)
    }

    @Test
    fun `blank custom falls through to standard`() {
        val r = registry()
        val result = r.resolve(
            "ship",
            AssetRef(custom = "   ", standard = "ships/std_y")
        )
        assertEquals("ships/std_y", result)
    }

    @Test
    fun `blank custom and standard fall to default`() {
        val r = registry()
        val result = r.resolve(
            "ship",
            AssetRef(custom = "", standard = "  ")
        )
        assertEquals("ships/default", result)
    }

    @Test
    fun `unresolvable type throws`() {
        val r = registry()
        assertFailsWith<IllegalStateException> {
            r.resolve("unknown_type", AssetRef())
        }
    }

    @Test
    fun `register overrides previous default`() {
        val r = registry()
        r.register("ship", "ships/v2")
        assertEquals("ships/v2", r.defaultFor("ship"))
    }

    @Test
    fun `hasDefault reflects registration`() {
        val r = registry()
        assertTrue(r.hasDefault("ship"))
        assertFalse(r.hasDefault("nope"))
    }

    @Test
    fun `register rejects blank type`() {
        val r = AssetRegistry()
        assertFailsWith<IllegalArgumentException> {
            r.register("", "ships/default")
        }
    }

    @Test
    fun `register rejects blank asset`() {
        val r = AssetRegistry()
        assertFailsWith<IllegalArgumentException> {
            r.register("ship", "")
        }
    }
}
