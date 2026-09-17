package org.oncraft.blueprint.model

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Универсальный конструктор сущности.
 *
 * Один blueprint = один тип врага/союзника/NPC/станции.
 * BlueprintSpawner (:blueprint-engine) создаст конкретные экземпляры.
 *
 * @param id Уникальный id blueprint, например "pirate_raider_basic"
 * @param kind Тип сущности
 * @param displayName Имя для отладки, не показывается игроку
 * @param ship Настройки корабля (null для NPC без корабля)
 * @param pilot Настройки пилота (null для станции)
 * @param inventory Что в трюме
 * @param loot Что выпадет при уничтожении
 * @param faction К какой фракции принадлежит
 * @param reputation Изменение репутации при взаимодействии
 * @param behavior Идентификатор AI-поведения ("aggressive", "defensive")
 * @param dialogue Идентификатор диалога
 * @param voiceProfile Идентификатор голоса
 */
data class EntityBlueprint(
    @JsonProperty("id") val id: String,
    @JsonProperty("kind") val kind: BlueprintKind,
    @JsonProperty("displayName") val displayName: String = "",
    @JsonProperty("ship") val ship: ShipBlueprint? = null,
    @JsonProperty("pilot") val pilot: PilotBlueprint? = null,
    @JsonProperty("inventory") val inventory: List<ItemRef> = emptyList(),
    @JsonProperty("loot") val loot: List<LootEntry> = emptyList(),
    @JsonProperty("faction") val faction: String? = null,
    @JsonProperty("reputation") val reputation: Map<String, Int> = emptyMap(),
    @JsonProperty("behavior") val behavior: String? = null,
    @JsonProperty("dialogue") val dialogue: String? = null,
    @JsonProperty("voiceProfile") val voiceProfile: String? = null
) {
    init {
        require(id.isNotBlank()) { "blueprint id must not be blank" }
        if (kind == BlueprintKind.SHIP) {
            require(ship != null) { "SHIP blueprint must have ship" }
        }
    }

    @get:JsonIgnore
    val hasShip: Boolean get() = ship != null

    @get:JsonIgnore
    val hasPilot: Boolean get() = pilot != null

    @get:JsonIgnore
    val hasLoot: Boolean get() = loot.isNotEmpty()

    @get:JsonIgnore
    val hasInventory: Boolean get() = inventory.isNotEmpty()
}
