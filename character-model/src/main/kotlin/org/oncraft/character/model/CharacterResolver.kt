package org.oncraft.character.model

import org.oncraft.template.model.CharacterTemplate
import org.oncraft.template.model.TemplateRegistry

class CharacterResolver(
    private val templates: TemplateRegistry
) {
    fun template(character: CharacterInstance): CharacterTemplate? =
        templates.get(character.templateId) as? CharacterTemplate

    fun displayName(character: CharacterInstance): String =
        character.name.ifBlank {
            template(character)?.name ?: character.templateId
        }

    fun description(character: CharacterInstance): String =
        template(character)?.description ?: ""
}
