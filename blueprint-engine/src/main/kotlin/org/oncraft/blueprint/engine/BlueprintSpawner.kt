package org.oncraft.blueprint.engine

import org.oncraft.blueprint.model.EntityBlueprint
import org.oncraft.character.model.CharacterFactory
import org.oncraft.entity.model.Coordinates
import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemFactory
import org.oncraft.item.model.ItemInstance
import org.oncraft.ship.model.ShipFactory
import org.oncraft.template.model.CharacterTemplate
import org.oncraft.template.model.ShipTemplate
import org.oncraft.template.model.TemplateRegistry
import kotlin.random.Random

/**
 * Создаёт SpawnedEntity из EntityBlueprint.
 *
 * Использует TemplateRegistry для поиска ShipTemplate / CharacterTemplate.
 * Если шаблон не найден — использует дефолтные значения.
 * ItemInstance создаётся через ItemFactory (без template lookup).
 */
class BlueprintSpawner(
    private val templates: TemplateRegistry,
    private val lootRoller: LootRoller = LootRoller()
) {

    fun spawn(
        blueprint: EntityBlueprint,
        coordinates: Coordinates = Coordinates(0, 0),
        rng: Random = Random.Default
    ): SpawnedEntity {

        val ship = blueprint.ship?.let { spawnShip(it, coordinates, rng) }
        val pilot = blueprint.pilot?.let { spawnPilot(it) }
        val inventory = spawnInventory(blueprint)
        val loot = lootRoller.roll(blueprint.loot, rng)

        return SpawnedEntity(
            blueprintId = blueprint.id,
            kind = blueprint.kind,
            ship = ship,
            pilot = pilot,
            inventory = inventory,
            loot = loot,
            faction = blueprint.faction,
            behavior = blueprint.behavior,
            dialogue = blueprint.dialogue,
            voiceProfile = blueprint.voiceProfile
        )
    }

    private fun spawnShip(
        blueprint: org.oncraft.blueprint.model.ShipBlueprint,
        coordinates: Coordinates,
        rng: Random
    ): org.oncraft.ship.model.ShipInstance {
        val template = templates.get(blueprint.templateId) as? ShipTemplate

        val base = if (template != null) {
            ShipFactory.create(template, customName = blueprint.customName)
        } else {
            // Fallback: создать без шаблона
            org.oncraft.ship.model.ShipInstance(
                id = ShipFactory.newId(),
                templateId = blueprint.templateId,
                name = blueprint.customName ?: blueprint.templateId,
                hullHp = 100, maxHullHp = 100,
                shieldHp = 50, maxShieldHp = 50,
                fuel = 20.0, maxFuel = 20.0,
                cargoCapacity = 10, speed = 5,
                stats = emptyMap()
            )
        }

        // Применить override stats из blueprint
        val withStats = applyShipStats(base, blueprint.stats)
        return if (blueprint.slots.isEmpty()) withStats
               else withStats.copy(slots = blueprint.slots)
    }

    private fun applyShipStats(
        ship: org.oncraft.ship.model.ShipInstance,
        overrides: Map<String, Int>
    ): org.oncraft.ship.model.ShipInstance {
        if (overrides.isEmpty()) return ship
        val hullHp = overrides["hullHp"] ?: ship.hullHp
        // TD-20.1 fix: если hullHp переопределён, а maxHullHp нет — max подтягиваем к hullHp.
        val maxHullHp = overrides["maxHullHp"] ?: maxOf(ship.maxHullHp, hullHp)
        val shieldHp = overrides["shieldHp"] ?: ship.shieldHp
        val maxShieldHp = overrides["maxShieldHp"] ?: maxOf(ship.maxShieldHp, shieldHp)
        val speed = overrides["speed"] ?: ship.speed
        return ship.copy(
            hullHp = hullHp,
            maxHullHp = maxHullHp,
            shieldHp = shieldHp,
            maxShieldHp = maxShieldHp,
            speed = speed
        )
    }

    private fun spawnPilot(
        blueprint: org.oncraft.blueprint.model.PilotBlueprint
    ): org.oncraft.character.model.CharacterInstance {
        val template = templates.get(blueprint.templateId) as? CharacterTemplate

        return if (template != null) {
            CharacterFactory.create(template, customName = blueprint.customName)
        } else {
            org.oncraft.character.model.CharacterInstance(
                id = CharacterFactory.newId(),
                templateId = blueprint.templateId,
                name = blueprint.customName ?: blueprint.templateId,
                hp = 50, maxHp = 50,
                level = 1, xp = 0L,
                attackPower = 3, attackRange = 1,
                coordinates = Coordinates(0, 0),
                speed = 4,
                stats = blueprint.skills
            )
        }
    }

    private fun spawnInventory(blueprint: EntityBlueprint): Inventory {
        if (blueprint.inventory.isEmpty()) return Inventory.EMPTY

        var inv = Inventory.EMPTY
        blueprint.inventory.forEach { ref ->
            val item = ItemInstance(
                id = ItemFactory.newInstanceId(),
                templateId = ref.templateId,
                customName = null,
                count = ref.count,
                customStats = emptyMap(),
                durability = null
            )
            inv = inv.add(item)
        }
        return inv
    }
}
