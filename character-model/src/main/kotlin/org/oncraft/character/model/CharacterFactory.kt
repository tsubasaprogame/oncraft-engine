package org.oncraft.character.model

import org.oncraft.entity.model.Coordinates
import org.oncraft.template.model.CharacterTemplate
import java.util.UUID

object CharacterFactory {

    fun newId(): String = UUID.randomUUID().toString()

    fun create(
        template: CharacterTemplate,
        coordinates: Coordinates = Coordinates(0, 0),
        customName: String? = null
    ): CharacterInstance = CharacterInstance(
        id = newId(),
        templateId = template.id,
        name = customName ?: template.name,
        hp = template.hp,
        maxHp = template.hp,
        level = 1,
        xp = 0L,
        attackPower = template.attackPower,
        attackRange = template.attackRange,
        coordinates = coordinates,
        speed = template.speed,
        stats = template.stats
    )
}
