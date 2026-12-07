package org.oncraft.item.model

import org.oncraft.template.model.ItemTemplate
import org.oncraft.template.model.TemplateRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ItemResolverTest {

    private fun registryWith(vararg templates: ItemTemplate): TemplateRegistry {
        val reg = TemplateRegistry()
        templates.forEach { reg.register(it) }
        return reg
    }

    @Test
    fun `displayName returns customName when present`() {
        val reg = registryWith(
            ItemTemplate(id = "iron_sword", name = "Iron Sword", category = "weapon")
        )
        val resolver = ItemResolver(reg)
        val item = ItemInstance(
            id = "i1", templateId = "iron_sword",
            customName = "Клинок Судьбы",
            count = 1, customStats = emptyMap(), durability = null
        )
        assertEquals("Клинок Судьбы", resolver.displayName(item))
    }

    @Test
    fun `displayName falls back to template name`() {
        val reg = registryWith(
            ItemTemplate(id = "iron_sword", name = "Iron Sword", category = "weapon")
        )
        val resolver = ItemResolver(reg)
        val item = ItemInstance(
            id = "i1", templateId = "iron_sword",
            customName = null,
            count = 1, customStats = emptyMap(), durability = null
        )
        assertEquals("Iron Sword", resolver.displayName(item))
    }

    @Test
    fun `displayName falls back to templateId when template missing`() {
        val resolver = ItemResolver(TemplateRegistry())
        val item = ItemInstance(
            id = "i1", templateId = "unknown",
            customName = null,
            count = 1, customStats = emptyMap(), durability = null
        )
        assertEquals("unknown", resolver.displayName(item))
    }

    @Test
    fun `mergedStats combines template and custom`() {
        val reg = registryWith(
            ItemTemplate(
                id = "iron_sword", name = "Iron Sword", category = "weapon",
                stats = mapOf("damage" to 8, "durability" to 50)
            )
        )
        val resolver = ItemResolver(reg)
        val item = ItemInstance(
            id = "i1", templateId = "iron_sword",
            customName = null,
            count = 1,
            customStats = mapOf("damage" to 10),
            durability = null
        )
        val merged = resolver.mergedStats(item)
        assertEquals(10, merged["damage"])
        assertEquals(50, merged["durability"])
    }

    @Test
    fun `mergedStats returns customStats when no template`() {
        val resolver = ItemResolver(TemplateRegistry())
        val item = ItemInstance(
            id = "i1", templateId = "unknown",
            customName = null,
            count = 1, customStats = mapOf("x" to 5), durability = null
        )
        assertEquals(mapOf("x" to 5), resolver.mergedStats(item))
    }

    @Test
    fun `template returns null when not found`() {
        val resolver = ItemResolver(TemplateRegistry())
        val item = ItemInstance(
            id = "i1", templateId = "unknown",
            customName = null, count = 1, customStats = emptyMap(), durability = null
        )
        assertNull(resolver.template(item))
    }

    @Test
    fun `value returns template value`() {
        val reg = registryWith(
            ItemTemplate(id = "iron_sword", name = "Iron Sword", category = "weapon", value = 100)
        )
        val resolver = ItemResolver(reg)
        val item = ItemInstance(
            id = "i1", templateId = "iron_sword",
            customName = null, count = 1, customStats = emptyMap(), durability = null
        )
        assertEquals(100L, resolver.value(item))
    }
}
