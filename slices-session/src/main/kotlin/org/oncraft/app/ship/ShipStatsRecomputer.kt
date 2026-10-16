package org.oncraft.app.ship

import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import org.oncraft.ship.model.ShipInstance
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
    ): ShipInstance {
        // TD-22-hull-slots: если hull задан — генерируем slots из hull-сетки,
        // накладывая существующие модули по типам. HULL-слоты отбрасываем,
        // чтобы не было двойного счёта (hull теперь не модуль).
        val effectiveSlots = if (hull != null) {
            generateSlotsFromHull(hull, newSlots.filter { it.type != SlotType.HULL })
        } else {
            newSlots
        }
        val installed = effectiveSlots.mapNotNull { slot ->
            val moduleId = slot.moduleId ?: slot.moduleInstanceId
            moduleId?.let { modules.get(it) }
        }

        val baseSpeed     = baseTemplate?.speed    ?: ship.speed
        val baseMaxFuel   = baseTemplate?.maxFuel  ?: ship.maxFuel.toInt()
        val baseMaxHull = hull?.baseHullHp ?: baseTemplate?.hullHp ?: ship.maxHullHp
        val baseMaxShield = baseTemplate?.shieldHp ?: ship.maxShieldHp

        val speedBonus  = installed.filter { it.type == SlotType.ENGINE }
            .sumOf { it.stats["speed"] ?: 0 }
        val accelBonus  = installed.filter { it.type == SlotType.ENGINE }
            .sumOf { it.stats["accel"] ?: 0 }
        val turnBonus   = installed.filter { it.type == SlotType.ENGINE }
            .sumOf { it.stats["turn"] ?: 0 }
        val fuelBonus   = installed.filter { it.type == SlotType.FUEL }
            .sumOf { it.stats["maxFuel"] ?: 0 }
        val hullBonus   = installed.filter { it.type == SlotType.HULL }
            .sumOf { it.stats["maxHullHp"] ?: 0 }
        val shieldBonus = installed.filter { it.type == SlotType.SHIELD }
            .sumOf { it.stats["maxShieldHp"] ?: 0 }

        val reductions = installed
            .filter { it.type == SlotType.SHIELD_SPECIAL }
            .mapNotNull { it.stats["damageReduction"] }
            .sortedDescending()
        var reductionAcc = 0.0
        reductions.forEachIndexed { i, v ->
            reductionAcc += v * 0.5.pow(i.toDouble())
        }
        val reductionInt = reductionAcc.toInt().coerceIn(0, 99)

        // TD-22b (Locator): interaction radius — сумма локаторов с затуханием,
        // как SHIELD_SPECIAL.damageReduction. База 0 — без локатора игрок не
        // взаимодействует (только waypoint/флаг).
        val locatorValues = installed
            .filter { it.type == SlotType.LOCATOR }
            .mapNotNull { it.stats["visibilityRadius"] }
            .sortedDescending()
        var locatorAcc = 0.0
        locatorValues.forEachIndexed { i, v ->
            locatorAcc += v * 0.5.pow(i.toDouble())
        }
        val interactionRadius = locatorAcc.toInt()

        // TD-22a (Scanner): сила сканера — сумма с затуханием, как локаторы.
        // Сравнивается с damageReduction цели (SHIELD_SPECIAL) — кто выше, тот "видит".
        val scannerValues = installed
            .filter { it.type == SlotType.SCANNER }
            .mapNotNull { it.stats["scannerPercent"] }
            .sortedDescending()
        var scannerAcc = 0.0
        scannerValues.forEachIndexed { i, v ->
            scannerAcc += v * 0.5.pow(i.toDouble())
        }
        val scannerPercent = scannerAcc.toInt()

        // TD-22c: Cargo Grabber — радиус подбора и скорость притяжения.
        val grabValues = installed
            .filter { it.type == SlotType.UTILITY }
            .filter { it.id.startsWith("cargo_grabber") }
            .mapNotNull { it.stats["grabRadius"] }
            .sortedDescending()
        val pullValues = installed
            .filter { it.type == SlotType.UTILITY }
            .filter { it.id.startsWith("cargo_grabber") }
            .mapNotNull { it.stats["pullSpeed"] }
            .sortedDescending()
        var grabAcc = 0.0
        grabValues.forEachIndexed { i, v -> grabAcc += v * 0.5.pow(i.toDouble()) }
        var pullAcc = 0.0
        pullValues.forEachIndexed { i, v -> pullAcc += v * 0.5.pow(i.toDouble()) }
        val grabRadius = grabAcc.toInt()
        val pullSpeed = pullAcc.toInt()

        // TD-22-module-mass: масса и massFactor.
        val modulesMass = installed.sumOf { it.mass }
        val baseMass = hull?.baseMass ?: 40
        val maxMass = hull?.maxMass ?: 200
        val totalMass = baseMass + modulesMass

        // overloadMode: "strict" = никогда, "free" = всегда, "hull" = по флагу hull.
        val canOverload = when (overloadMode) {
            "strict" -> false
            "free" -> true
            "hull" -> hull?.allowOverload ?: false
            else -> false
        }

        val denom = (maxMass - baseMass).coerceAtLeast(1)
        val loadRatio = (totalMass - baseMass).toDouble() / denom
        val effectiveRatio = if (!canOverload) loadRatio.coerceAtMost(1.0) else loadRatio

        val massFactor = if (effectiveRatio <= 1.0) {
            (1.0 - effectiveRatio * 0.6)
        } else {
            (0.4 / effectiveRatio.pow(1.5)).coerceAtLeast(0.05)
        }.toFloat()

        val overloaded = totalMass > maxMass

        val newMaxHull   = baseMaxHull + hullBonus
        val newMaxShield = baseMaxShield + shieldBonus

        // TD-22: не оставляем damageReduction: 0 — убираем ключ целиком.
        val newStats = if (reductionInt > 0) {
            ship.stats + mapOf("damageReduction" to reductionInt)
        } else {
            ship.stats - "damageReduction"
        }

        return ship.copy(
            slots = effectiveSlots,
            speed = baseSpeed + speedBonus,
            accel = accelBonus,
            turn  = turnBonus,
            maxFuel = (baseMaxFuel + fuelBonus).toDouble(),
            maxHullHp = newMaxHull,
            maxShieldHp = newMaxShield,
            hullHp = ship.hullHp.coerceAtMost(newMaxHull),
            shieldHp = ship.shieldHp.coerceAtMost(newMaxShield),
            cargoCapacity = newMaxHull,
            interactionRadius = interactionRadius,
            scannerPercent = scannerPercent,
            grabRadius = grabRadius,
            pullSpeed = pullSpeed,
            mass = totalMass,
            maxMass = maxMass,
            massFactor = massFactor,
            overloaded = overloaded,
            stats = newStats
        )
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
