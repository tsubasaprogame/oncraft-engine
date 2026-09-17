package org.oncraft.template.model

import org.oncraft.core.errors.Result
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TemplateRegistryTest {

    @Test
    fun `register and get`() {
        val registry = TemplateRegistry()
        val item = ItemTemplate("a", "A")
        registry.register(item)
        assertEquals(item, registry.get("a"))
    }

    @Test
    fun `require returns Failure for missing template`() {
        val registry = TemplateRegistry()
        val result = registry.require("missing")
        assertTrue(result is Result.Failure)
    }

    @Test
    fun `byType filters correctly`() {
        val registry = TemplateRegistry()
        registry.register(ItemTemplate("i1", "Item1"))
        registry.register(ShipTemplate("s1", "Ship1"))
        registry.register(ItemTemplate("i2", "Item2"))
        val items = registry.byTypeOf(ItemTemplate::class.java)
        assertEquals(2, items.size)
    }

    @Test
    fun `size and all`() {
        val registry = TemplateRegistry()
        assertEquals(0, registry.size())
        assertTrue(registry.all().isEmpty())
        registry.register(ItemTemplate("a", "A"))
        registry.register(ShipTemplate("b", "B"))
        assertEquals(2, registry.size())
        assertEquals(2, registry.all().size)
    }
}
