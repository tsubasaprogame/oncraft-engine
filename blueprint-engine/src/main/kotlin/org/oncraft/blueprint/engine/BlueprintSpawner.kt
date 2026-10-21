package org.oncraft.blueprint.engine

import org.oncraft.blueprint.model.HullRegistry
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
    private val moduleRegistry: org.oncraft.blueprint.model.ModuleRegistry,
    private val hullRegistry: HullRegistry,
    private val lootRoller: LootRoller = LootRoller()
) {

    fun spawn(
        blueprint: EntityBlueprint,
        coordinates: Coordinates = Coordinates(0, 0),
        rng: Random = Random.Default
    ): SpawnedEntity {

        val ship = blueprint.ship?.let { spawnShip(it, blueprint.inventory, coordinates, rng) }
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
        entityInventory: List<org.oncraft.blueprint.model.ItemRef>,
        coordinates: Coordinates,
        rng: Random
    ): org.oncraft.ship.model.ShipInstance {
        // TD-22-hull-slots: hull-based генерация для NPC.
        val hullIdNonNull = blueprint.hullId
        if (hullIdNonNull != null) {
            val hull = hullRegistry.get(hullIdNonNull)
            if (hull != null) {
                val template = templates.get(blueprint.templateId) as? ShipTemplate
                // Решение 2026-10-21: щит — от корпуса, а не от шаблона.
                // ShipTemplate.shieldHp больше не читается (вариант C).
                val baseShip = if (template != null) {
                    ShipFactory.create(template, customName = blueprint.customName)
                        .copy(shieldHp = hull.baseShieldHp, maxShieldHp = hull.baseShieldHp)
                } else {
                    org.oncraft.ship.model.ShipInstance(
                        id = ShipFactory.newId(),
                        templateId = blueprint.templateId,
                        name = blueprint.customName ?: blueprint.templateId,
                        hullHp = hull.baseHullHp, maxHullHp = hull.baseHullHp,
                        shieldHp = hull.baseShieldHp, maxShieldHp = hull.baseShieldHp,
                        fuel = 20.0, maxFuel = 20.0,
                        cargoCapacity = hull.baseHullHp, speed = 5,
                        stats = emptyMap()
                    )
                }
                // Решение 2026-10-21: модули ставятся в слот по ТИПУ, а не по позиции.
                // Раньше modules[i] шёл в providesSlots[i]: после смены сетки корпуса
                // (4 оружия + 2 двигателя) двигатель пирата попадал в WEAPON-слот и
                // отбрасывался, поэтому NPC стояли без двигателей и не летали.
                val remaining = blueprint.modules.toMutableList()
                val slots = hull.providesSlots.map { def ->
                    val match = remaining.firstOrNull { moduleId ->
                        moduleRegistry.get(moduleId)?.type == def.type
                    }
                    if (match != null) remaining.remove(match)
                    org.oncraft.entity.model.Slot(
                        type = def.type,
                        index = def.index,
                        x = def.x,
                        y = def.y,
                        moduleId = match,
                    )
                }
                return baseShip.copy(
                    hullId = hullIdNonNull,
                    slots = slots,
                )
                // recompute не здесь — layer violation. Делает SystemSpawner.
            }
        }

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
        val withSlots = if (blueprint.slots.isEmpty()) withStats
                        else withStats.copy(slots = blueprint.slots)
        // TD-20.8b: установить equipped-модули из inventory в пустые слоты
        return installEquippedModules(withSlots, entityInventory)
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

    /**
     * TD-20.8b: проходит по inventory, для каждого equipped=true —
     * устанавливает moduleId в первый подходящий по типу пустой слот.
     */
    private fun installEquippedModules(
        ship: org.oncraft.ship.model.ShipInstance,
        inventory: List<org.oncraft.blueprint.model.ItemRef>
    ): org.oncraft.ship.model.ShipInstance {
        if (inventory.isEmpty()) return ship
        val equipped = inventory.filter { it.equipped }
        if (equipped.isEmpty()) return ship

        var slots = ship.slots
        for (item in equipped) {
            // Проверить что модуль подходит слоту по типу.
            val moduleBp = moduleRegistry.get(item.templateId) ?: continue
            val idx = slots.indexOfFirst { slot ->
                slot.type == moduleBp.type && slot.isEmpty
            }
            if (idx < 0) continue
            slots = slots.toMutableList().also { list ->
                list[idx] = list[idx].copy(moduleId = item.templateId)
            }
        }
        return ship.copy(slots = slots)
    }
}
