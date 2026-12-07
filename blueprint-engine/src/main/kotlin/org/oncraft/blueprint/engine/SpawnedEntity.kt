package org.oncraft.blueprint.engine

import org.oncraft.blueprint.model.BlueprintKind
import org.oncraft.character.model.CharacterInstance
import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemInstance
import org.oncraft.ship.model.ShipInstance

/**
 * Результат спавна из blueprint.
 * Все поля опциональны — зависит от kind.
 */
data class SpawnedEntity(
    val blueprintId: String,
    val kind: BlueprintKind,
    val ship: ShipInstance? = null,
    val pilot: CharacterInstance? = null,
    val inventory: Inventory = Inventory.EMPTY,
    val loot: List<ItemInstance> = emptyList(),
    val faction: String? = null,
    val behavior: String? = null,
    val dialogue: String? = null,
    val voiceProfile: String? = null
)
