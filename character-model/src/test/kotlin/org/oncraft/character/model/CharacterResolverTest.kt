package org.oncraft.character.model

import org.oncraft.template.model.CharacterTemplate
import org.oncraft.template.model.TemplateRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CharacterResolverTest {

    private fun registryWith(vararg templates: CharacterTemplate): TemplateRegistry {
        val reg = TemplateRegistry()
        templates.forEach { reg.register(it) }
        return reg
    }

    @Test
    fun `displayName from template`() {
        val reg = registryWith(
            CharacterTemplate(id = "warrior", name = "Warrior", hp = 100)
        )
        val resolver = CharacterResolver(reg)
        val c = CharacterInstance(
            id = "c1", templateId = "warrior",
            name = "Warrior"
        )
        assertEquals("Warrior", resolver.displayName(c))
    }

    @Test
    fun `displayName custom name`() {
        val reg = registryWith(
            CharacterTemplate(id = "warrior", name = "Warrior", hp = 100)
        )
        val resolver = CharacterResolver(reg)
        val c = CharacterInstance(
            id = "c1", templateId = "warrior",
            name = "Ветеран"
        )
        assertEquals("Ветеран", resolver.displayName(c))
    }

    @Test
    fun `description from template`() {
        val reg = registryWith(
            CharacterTemplate(
                id = "warrior",
                name = "Warrior",
                description = "A brave warrior",
                hp = 100
            )
        )
        val resolver = CharacterResolver(reg)
        val c = CharacterInstance(id = "c1", templateId = "warrior")
        assertEquals("A brave warrior", resolver.description(c))
    }

    @Test
    fun `template null when not found`() {
        val resolver = CharacterResolver(TemplateRegistry())
        val c = CharacterInstance(
            id = "c1", templateId = "unknown",
            name = ""  // empty so fallback to templateId
        )
        assertEquals("unknown", resolver.displayName(c))
    }
}
