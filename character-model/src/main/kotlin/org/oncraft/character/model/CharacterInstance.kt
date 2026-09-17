package org.oncraft.character.model

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import org.oncraft.entity.model.Attacker
import org.oncraft.entity.model.Character
import org.oncraft.entity.model.Coordinates
import org.oncraft.entity.model.EntityType
import org.oncraft.entity.model.HasStats
import org.oncraft.entity.model.Movable
import org.oncraft.entity.model.Typed

/**
 * Concrete character instance in the world.
 *
 * Implements Character (LivingEntity + level + xp) + capabilities.
 * Immutable — mutations via copy().
 */
data class CharacterInstance constructor(
    @JsonProperty("id") override val id: String,
    @JsonProperty("templateId") val templateId: String,
    @JsonProperty("name") override val name: String = "Unnamed",
    @JsonProperty("hp") override val hp: Int = 100,
    @JsonProperty("maxHp") override val maxHp: Int = 100,
    @JsonProperty("level") override val level: Int = 1,
    @JsonProperty("xp") override val xp: Long = 0L,
    @JsonProperty("attackPower") override val attackPower: Int = 5,
    @JsonProperty("attackRange") override val attackRange: Int = 1,
    @JsonProperty("coordinates") override val coordinates: Coordinates = Coordinates(0, 0),
    @JsonProperty("speed") override val speed: Int = 5,
    @JsonProperty("stats") override val stats: Map<String, Int> = emptyMap()
) : Character, Attacker, Movable, HasStats, Typed {

    override val type: EntityType = EntityType.CHARACTER

    @get:JsonIgnore
    val isAlive: Boolean get() = hp > 0

    fun takeDamage(amount: Int): CharacterInstance {
        require(amount >= 0) { "Damage must be >= 0, got $amount" }
        return copy(hp = (hp - amount).coerceAtLeast(0))
    }

    fun heal(amount: Int): CharacterInstance {
        require(amount >= 0) { "Heal must be >= 0, got $amount" }
        return copy(hp = (hp + amount).coerceAtMost(maxHp))
    }

    fun move(dx: Int, dy: Int): CharacterInstance =
        copy(coordinates = coordinates.move(dx, dy))

    fun gainXp(amount: Long): CharacterInstance {
        require(amount >= 0) { "XP must be >= 0" }
        return copy(xp = xp + amount)
    }
}
