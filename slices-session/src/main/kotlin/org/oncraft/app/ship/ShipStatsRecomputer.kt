package org.oncraft.app.ship

import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import org.oncraft.ship.model.ShipInstance
import org.oncraft.stat.model.StatModifier
import org.oncraft.stat.model.StatOp
import org.oncraft.template.model.ShipTemplate
import kotlin.math.pow

/**
 * TD-22: Пересчёт производных характеристик корабля из установленных модулей.
 *
 * Чистая функция. Вызывается из ShipScreen-callbacks (install/uninstall/swap/move).
 *
 * Правила:
 *  - base берётся из ShipTemplate (не из ship — иначе двойной счёт при повторном recompute).
 *  - hull/shield: + sum module.stats["maxHullHp"/"maxShieldHp"].
 *  - reduction (SHIELD_SPECIAL): sum v * 0.5^(i-1) по убыванию (15/10/5 -> 15+5+1.25 = 21).
 *  - engine: + sum stats["speed"], stats["accel"], stats["turn"].
 *  - fuel_tank: + sum stats["maxFuel"].
 *  - cargoCapacity = newMaxHull (правило "100 hull = 100 тонн", КР2-дух).
 *  - hullHp/shieldHp НЕ лечим — только coerceAtMost к новому max.
 */
object ShipStatsRecomputer {

    fun recompute(
        ship: ShipInstance,
        newSlots: List<Slot>,
        modules: ModuleRegistry,
        baseTemplate: ShipTemplate?,
        hull: HullBlueprint? = null,
        overloadMode: String = "hull",
    ): ShipInstance = recomputeWithOverflow(
        ship, newSlots, modules, baseTemplate, hull, overloadMode,
    ).first

    /**
     * То же, что [recompute], но возвращает ещё и модули, не поместившиеся в новую сетку.
     *
     * `recompute` исторически терял их молча — §3.8 INVENTORY-ROADMAP.
     * Вызывающий код должен положить их в инвентарь, иначе игрок теряет предметы
     * при смене корпуса.
     *
     * @return пара (корабль, список потерявших место модуль-ids)
     */
    fun recomputeWithOverflow(
        ship: ShipInstance,
        newSlots: List<Slot>,
        modules: ModuleRegistry,
        baseTemplate: ShipTemplate?,
        hull: HullBlueprint? = null,
        overloadMode: String = "hull",
    ): Pair<ShipInstance, List<String>> {
        // INVENTORY-ROADMAP шаг 1: тело переведено на единый конвейер ShipStatsCalculator.
        // Сигнатура сохранена — все 21 вызов (ShipFactory, SystemSpawner, Main.kt, тесты)
        // остаются валидными без правок.
        //
        // Историческая семантика сохранена полностью:
        //  - бонусы speed/accel/turn и maxFuel берутся только с модулей своего типа;
        //  - диминишинг и cargoCapacity считаются в калькуляторе;
        //  - hullHp/shieldHp не лечатся, только coerceAtMost.
        val effectiveSlots = if (hull != null) {
            generateSlotsFromHull(hull, newSlots.filter { it.type != SlotType.HULL })
        } else {
            newSlots
        }
        // §3.8: модули, которым не хватило места в новой сетке, возвращаются вызывающему.
        val overflow = overflowModules(hull, newSlots.filter { it.type != SlotType.HULL })

        val baseSpeed = baseTemplate?.speed ?: ship.speed
        val baseMaxFuel = baseTemplate?.maxFuel ?: ship.maxFuel.toInt()
        val baseMaxHull = hull?.baseHullHp ?: baseTemplate?.hullHp ?: ship.maxHullHp
        // Решение 2026-10-21: щит — от корпуса, а не от ShipTemplate.
        // ShipTemplate.shieldHp больше не читается в основном пути (вариант C).
        val baseMaxShield = hull?.baseShieldHp ?: 0
        val baseMass = hull?.baseMass ?: 40
        val maxMass = hull?.maxMass ?: 200

        // Тип-специфичные бонусы остаются здесь: конвейер применяет их как обычные
        // ADD-модификаторы, а фильтрация по типу слота — правило этого метода.
        val installed = effectiveSlots.mapNotNull { slot ->
            val moduleId = slot.moduleId ?: slot.moduleInstanceId
            moduleId?.let { modules.get(it) }
        }
        val typeScopedModifiers = buildList {
            installed.filter { it.type == SlotType.ENGINE }.forEach { m ->
                m.stats["speed"]?.let { add(StatModifier(m.id, "speed", StatOp.ADD, it)) }
                m.stats["accel"]?.let { add(StatModifier(m.id, "accel", StatOp.ADD, it)) }
                m.stats["turn"]?.let { add(StatModifier(m.id, "turn", StatOp.ADD, it)) }
            }
            installed.filter { it.type == SlotType.FUEL }.forEach { m ->
                m.stats["maxFuel"]?.let { add(StatModifier(m.id, "maxFuel", StatOp.ADD, it)) }
            }
            installed.filter { it.type == SlotType.HULL }.forEach { m ->
                m.stats["maxHullHp"]?.let { add(StatModifier(m.id, "maxHullHp", StatOp.ADD, it)) }
            }
            installed.filter { it.type == SlotType.SHIELD }.forEach { m ->
                m.stats["maxShieldHp"]?.let { add(StatModifier(m.id, "maxShieldHp", StatOp.ADD, it)) }
            }
        }
        val resolved = ShipStatsCalculator.resolve(
            typeScopedModifiers,
            base = mapOf(
                "speed" to baseSpeed.toDouble(),
                "maxFuel" to baseMaxFuel.toDouble(),
                "maxHullHp" to baseMaxHull.toDouble(),
                "maxShieldHp" to baseMaxShield.toDouble(),
            ),
        )

        val derived = ShipStatsCalculator.calculate(
            slots = effectiveSlots,
            modules = modules,
            baseSpeed = baseSpeed,
            baseMaxHullHp = baseMaxHull,
            baseMaxShieldHp = baseMaxShield,
            baseMaxFuel = baseMaxFuel,
            baseMass = baseMass,
            maxMass = maxMass,
            allowOverload = hull?.allowOverload ?: false,
            overloadMode = overloadMode,
        )

        val newMaxHull = resolved["maxHullHp"]?.toInt() ?: baseMaxHull
        val newMaxShield = resolved["maxShieldHp"]?.toInt() ?: baseMaxShield

        // TD-22: не оставляем damageReduction: 0 — убираем ключ целиком.
        val newStats = if (derived.damageReduction > 0) {
            ship.stats + mapOf("damageReduction" to derived.damageReduction)
        } else {
            ship.stats - "damageReduction"
        }

        return ship.copy(
            slots = effectiveSlots,
            speed = resolved["speed"]?.toInt() ?: baseSpeed,
            accel = resolved["accel"]?.toInt() ?: 0,
            turn = resolved["turn"]?.toInt() ?: 0,
            maxFuel = resolved["maxFuel"] ?: baseMaxFuel.toDouble(),
            maxHullHp = newMaxHull,
            maxShieldHp = newMaxShield,
            hullHp = ship.hullHp.coerceAtMost(newMaxHull),
            shieldHp = ship.shieldHp.coerceAtMost(newMaxShield),
            cargoCapacity = derived.cargoCapacity,
            interactionRadius = derived.interactionRadius,
            scannerPercent = derived.scannerPercent,
            grabRadius = derived.grabRadius,
            pullSpeed = derived.pullSpeed,
            mass = derived.totalMass,
            maxMass = derived.maxMass,
            massFactor = derived.massFactor,
            overloaded = derived.overloaded,
            stats = newStats
        ) to overflow
    }

    /**
     * Модули, которые не поместились в новую сетку корпуса (§3.8).
     *
     * Считаем по типам: для каждого типа сколько занятых слотов осталось без пары.
     * Это позволяет вызывающему коду вернуть их в инвентарь вместо потери.
     */
    private fun overflowModules(
        hull: HullBlueprint?,
        existingSlots: List<Slot>,
    ): List<String> {
        if (hull == null) return emptyList()
        val pool = existingSlots.filter { !it.isEmpty }.toMutableList()
        hull.providesSlots.forEach { def ->
            val match = pool.firstOrNull { it.type == def.type }
            if (match != null) pool.remove(match)
        }
        return pool.mapNotNull { it.moduleId ?: it.moduleInstanceId }
    }

    /**
     * TD-22-hull-slots: сгенерировать slots из hull-сетки.
     * Модули из existingSlots переносятся по совпадению типа (первый свободный).
     * Модули, не поместившиеся — теряются (обработка возврата в UI — отдельно).
     */
    private fun generateSlotsFromHull(
        hull: HullBlueprint,
        existingSlots: List<Slot>,
    ): List<Slot> {
        val pool = existingSlots.toMutableList()
        return hull.providesSlots.map { def ->
            val match = pool.firstOrNull { it.type == def.type && !it.isEmpty }
                ?: pool.firstOrNull { it.type == def.type }
            if (match != null) pool.remove(match)
            Slot(
                type = def.type,
                index = def.index,
                x = def.x,
                y = def.y,
                moduleId = match?.moduleId,
                moduleInstanceId = match?.moduleInstanceId,
            )
        }
    }
}
