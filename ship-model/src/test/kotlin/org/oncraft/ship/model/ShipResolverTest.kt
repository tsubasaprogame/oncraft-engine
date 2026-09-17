package org.oncraft.ship.model

import org.oncraft.template.model.ShipTemplate
import org.oncraft.template.model.TemplateRegistry
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ShipResolverTest {

    private fun registryWith(vararg templates: ShipTemplate): TemplateRegistry {
        val reg = TemplateRegistry()
        templates.forEach { reg.register(it) }
        return reg
    }

    @Test
    fun `displayName from template`() {
        val reg = registryWith(
            ShipTemplate(id = "freighter", name = "Freighter", hullHp = 100)
        )
        val resolver = ShipResolver(reg)
        val s = ShipInstance(
            id = "s1", templateId = "freighter",
            name = "Freighter"
        )
        assertEquals("Freighter", resolver.displayName(s))
    }

    @Test
    fun `displayName custom name`() {
        val reg = registryWith(
            ShipTemplate(id = "freighter", name = "Freighter", hullHp = 100)
        )
        val resolver = ShipResolver(reg)
        val s = ShipInstance(
            id = "s1", templateId = "freighter",
            name = "Корабль"
        )
        assertEquals("Корабль", resolver.displayName(s))
    }

    @Test
    fun `displayName fallback to templateId`() {
        val resolver = ShipResolver(TemplateRegistry())
        val s = ShipInstance(
            id = "s1", templateId = "freighter",
            name = ""
        )
        assertEquals("freighter", resolver.displayName(s))
    }

    @Test
    fun `description from template`() {
        val reg = registryWith(
            ShipTemplate(
                id = "freighter",
                name = "Freighter",
                description = "A cargo freighter",
                hullHp = 100
            )
        )
        val resolver = ShipResolver(reg)
        val s = ShipInstance(id = "s1", templateId = "freighter")
        assertEquals("A cargo freighter", resolver.description(s))
    }

    @Test
    fun `description empty when template not found`() {
        val resolver = ShipResolver(TemplateRegistry())
        val s = ShipInstance(id = "s1", templateId = "unknown")
        assertEquals("", resolver.description(s))
    }

    @Test
    fun `template returns ShipTemplate`() {
        val template = ShipTemplate(id = "freighter", name = "Freighter", hullHp = 100)
        val reg = registryWith(template)
        val resolver = ShipResolver(reg)
        val s = ShipInstance(id = "s1", templateId = "freighter")
        assertNotNull(resolver.template(s))
        assertEquals("freighter", resolver.template(s)?.id)
    }

    @Test
    fun `template returns null when not found`() {
        val resolver = ShipResolver(TemplateRegistry())
        val s = ShipInstance(id = "s1", templateId = "unknown")
        assertNull(resolver.template(s))
    }
}
