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
data class ModuleOverflow(
    val templateId: String,
    val instanceId: String?,
)

internal object ShipStatsRecomputer {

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
     * @return пара (корабль, список потерявших место модулей с template/instance ссылками)
     */
    fun recomputeWithOverflow(
        ship: ShipInstance,
        newSlots: List<Slot>,
        modules: ModuleRegistry,
        baseTemplate: ShipTemplate?,
        hull: HullBlueprint? = null,
        overloadMode: String = "hull",
        /**
         * TD-22 Ф3a: переносить модули в свободные слоты того же типа.
         *
         * `false` — модуль живёт строго на своём индексе, несовпавшие уходят
         * в инвентарь (миграция старых сейвов: неизвестно, что ждёт игрок,
         * лучше не двигать ничего).
         *
         * `true` — жадно: сначала свой индекс, потом любой слот того же типа
         * (осознанная смена корпуса игроком). Иначе весь лоадаут уезжает
         * в трюм и переодеться без ручной перестановки невозможно.
         */
        greedyRemap: Boolean = false,
        instanceTemplateId: (String) -> String? = { null },
    ): Pair<ShipInstance, List<ModuleOverflow>> {
        if (hull == null && !ship.hasHull) {
            return ship.copy(
                slots = emptyList(),
                speed = 0,
                accel = 0,
                turn = 0,
                maxFuel = 0.0,
                maxHullHp = 0,
                maxShieldHp = 0,
                hullHp = 0,
                shieldHp = 0,
                cargoCapacity = 0,
                interactionRadius = 0,
                scannerPercent = 0,
                grabRadius = 0,
                pullSpeed = 0,
                mass = 0,
                maxMass = 0,
                massFactor = 0.0f,
                overloaded = false,
                stats = ship.stats + mapOf(
                    "shieldReduction" to 0,
                    "hullArmor" to 0,
                    "armor" to 0,
                ) - "damageReduction",
            ) to emptyList()
        }

        // INVENTORY-ROADMAP шаг 1: тело переведено на единый конвейер ShipStatsCalculator.
        //
        // Историческая семантика сохранена полностью:
        //  - бонусы speed/accel/turn и maxFuel берутся только с модулей своего типа;
        //  - диминишинг и cargoCapacity считаются в калькуляторе;
        //  - hullHp/shieldHp не лечатся, только coerceAtMost.
        val effectiveSlots = if (hull != null) {
            // HULL-слот — это сам корпус в центре сетки. Он не модуль и не участвует
            // в расчёте статов, но должен остаться в списке слотов ради отрисовки
            // и чтобы игрок видел, куда возвращать корпус.
            val statSlots = generateSlotsFromHull(
                hull,
                newSlots.filter { it.type != SlotType.HULL },
                greedyRemap,
                instanceTemplateId,
            )
            val hullSlots = generateHullSlots(hull, newSlots)
            (statSlots + hullSlots).sortedBy { it.index }
        } else {
            newSlots
        }
        // §3.8: модули, которым не хватило места в новой сетке, возвращаются вызывающему.
        val overflow = overflowModules(
            hull,
            newSlots.filter { it.type != SlotType.HULL },
            greedyRemap,
            instanceTemplateId,
        )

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
            // HULL-слот содержит сам корпус и статы из `HullBlueprint`, поэтому
            // его `stats.maxHullHp` НЕ добавляем: это легаси-бонус из
            // `content/modules/hull_mk*.json`, из-за которого 200 (корпус)
            // и 50 (модуль) складывались в 250 HP.
            installed.filter { it.type == SlotType.SHIELD }.forEach { m ->
                m.stats["maxShieldHp"]?.let { add(StatModifier(m.id, "maxShieldHp", StatOp.ADD, it)) }
            }
            // Решение 2026-10-24: щит — процентная редукция от вложенной энергии.
            // Нет энергии или модуль сломан — редукция 0 (не пул!).
            // Уровень щита задаёт blueprint (`stats.shieldReduction`), а энергия
            // масштабирует его так же, как остальные статы.
            installed.filter { it.type == SlotType.SHIELD }.forEach { m ->
                m.stats["shieldReduction"]?.let { add(StatModifier(m.id, "shieldReduction", StatOp.ADD, it)) }
            }
            // Броня корпуса — плоская редукция урона после щита.
            hull?.baseArmor?.takeIf { it != 0 }?.let {
                add(StatModifier(hull.id, "hullArmor", StatOp.ADD, it))
            }
            // Сопротивление типам урона (решение 2026-10-24): свойство корпуса.
            // Ключи вида `resistKinetic` читает `ShipInstance.takeDamage`.
            hull?.damageResistance?.forEach { (type, pct) ->
                if (pct != 0) {
                    add(StatModifier(hull.id, "resist$type", StatOp.ADD, pct))
                }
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

        // Решение 2026-10-24: щит — редукция (%), броня — плоское число.
        // Ключи пишутся всегда, даже нулём: HUD показывает оба параметра
        // даже когда они 0, и отсутствие ключа неотличимо от нуля только
        // до первого чтения.
        val shieldReduction = resolved["shieldReduction"]?.toInt() ?: 0
        val hullArmor = resolved["hullArmor"]?.toInt() ?: 0
        val moduleArmor = resolved["armor"]?.toInt() ?: 0
        // Сопротивления по типам урона — только заданные, чтобы не мусорить в stats.
        val resistances = resolved
            .filterKeys { it.startsWith("resist") }
            .mapValues { it.value.toInt() }
        val newStats = ship.stats +
            mapOf(
                "shieldReduction" to shieldReduction,
                "hullArmor" to hullArmor,
                "armor" to moduleArmor,
            ) +
            resistances -
            "damageReduction"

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
     * Правило совпадает с [generateSlotsFromHull]: модуль живёт на своём индексе.
     * Значит «лишний» — тот, чьего индекса нет в новой сетке или там теперь
     * другой тип слота. Это позволяет вернуть их в инвентарь, а не потерять.
     */
    private fun overflowModules(
        hull: HullBlueprint?,
        existingSlots: List<Slot>,
        greedyRemap: Boolean = false,
        instanceTemplateId: (String) -> String?,
    ): List<ModuleOverflow> {
        if (hull == null) return emptyList()
        val allowed = hull.providesSlots.associate { it.index to it.type }
        // TD-22 Ф3a: два режима — как в `generateSlotsFromHull`.
        //
        // ТА ЖЕ сетка: лишний — тот, чей индекс/тип не совпал с корпусом
        // (снятие модуля не должно ничего двигать).
        // НОВАЯ сетка: лишний — тот, кому не хватило слотов своего типа
        // (жадный перенос уже расставил максимум возможного).
        val sameGrid = !greedyRemap
        if (sameGrid) {
            return existingSlots
                .filter { !it.isEmpty }
                .filter { allowed[it.index] != it.type }
                .mapNotNull { overflowOf(it, instanceTemplateId) }
        }

        val capacity = mutableMapOf<SlotType, Int>()
        hull.providesSlots.forEach { def ->
            capacity[def.type] = (capacity[def.type] ?: 0) + 1
        }

        val overflow = mutableListOf<ModuleOverflow>()
        existingSlots
            .filter { !it.isEmpty }
            .groupBy { it.type }
            .forEach { (type, slots) ->
                val fits = capacity[type] ?: 0
                slots.drop(fits).forEach { slot ->
                    overflowOf(slot, instanceTemplateId)?.let { overflow += it }
                }
            }
        return overflow
    }

    private fun overflowOf(
        slot: Slot,
        instanceTemplateId: (String) -> String?,
    ): ModuleOverflow? {
        val templateId = slot.moduleId
            ?: slot.moduleInstanceId?.let(instanceTemplateId)
            ?: return null
        return ModuleOverflow(templateId, slot.moduleInstanceId)
    }

    /**
     * TD-22-hull-slots: сгенерировать slots из hull-сетки.
     *
     * **Модуль остаётся на своём индексе.** Раньше модули переносились
     * «первый свободный по типу», и при снятии одного модуля остальные
     * съезжали в освободившиеся слоты — игрок видел, что «модули перемещаются
     * в корабле сами». Теперь совпадение ищется строго по `index`;
     * тип нужен только как защита от рассинхрона контента.
     *
     * Модули, чей индекс исчез из сетки или чей тип больше не подходит,
     * возвращаются вызывающему через [overflowModules].
     */
    /**
     * HULL-слоты из сетки корпуса — сам корпус в центре корабля.
     *
     * Особый случай: это не модуль, а носитель. Он всегда занят «собой»:
     * `moduleId` = id корпуса, чтобы UI мог отрисовать его и показать,
     * что снять его можно только в доке (`LoadoutRules.canChangeHull`).
     */
    private fun generateHullSlots(
        hull: HullBlueprint,
        existingSlots: List<Slot>,
    ): List<Slot> = hull.providesSlots
        .filter { it.type == SlotType.HULL }
        .map { def ->
            val existing = existingSlots.firstOrNull {
                it.type == SlotType.HULL && it.index == def.index
            }
            Slot(
                type = SlotType.HULL,
                index = def.index,
                x = def.x,
                y = def.y,
                // Корпус «установлен» всегда, пока он есть у корабля.
                // existing.moduleId может быть null/пустым — берём id блюпринта.
                moduleId = existing?.moduleId?.takeIf { it.isNotBlank() } ?: hull.id,
            )
        }

    private fun generateSlotsFromHull(
        hull: HullBlueprint,
        existingSlots: List<Slot>,
        greedyRemap: Boolean = false,
        instanceTemplateId: (String) -> String?,
    ): List<Slot> {
        val byIndex = existingSlots.associateBy { it.index }
        // TD-22 Ф3a: два режима переноса.
        //
        // 1. Сетка ТА ЖЕ (обычная правка лоадаута, снятие/установка модуля):
        //    модуль живёт строго на своём индексе. Иначе снятие одного
        //    вызывало бы «съезд» остальных — закреплено `ModuleStaysInPlaceTest`.
        //
        // 2. Сетка НОВАЯ (смена корпуса): индексы меняются, поэтому модуль
        //    ищет любой свободный слот своего типа. Иначе весь лоадаут уезжал
        //    в инвентарь и переодеться было невозможно.
        val sameGrid = !greedyRemap
        val taken = mutableSetOf<Int>()
        val free = existingSlots.filter { !it.isEmpty }.toMutableList()
        // HULL-слоты добавляются отдельно (`generateHullSlots`), иначе получим дубли.
        return hull.providesSlots.filter { it.type != SlotType.HULL }.map { def ->
            val existing = if (sameGrid) {
                // Строго по индексу: снятие модуля не двигает соседей.
                byIndex[def.index]?.takeIf { it.type == def.type && !it.isEmpty }
            } else {
                // Новая сетка: сначала позиция, потом любой слот того же типа.
                byIndex[def.index]?.takeIf {
                    it.type == def.type && !it.isEmpty && def.index !in taken
                } ?: free.firstOrNull { it.type == def.type && it.index !in taken }
            }

            existing?.let {
                taken += it.index
                free.removeAll { f -> f.index == it.index }
            }
            val keep = existing != null
            Slot(
                type = def.type,
                index = def.index,
                x = def.x,
                y = def.y,
                moduleId = if (keep) {
                    existing.moduleId ?: existing.moduleInstanceId?.let(instanceTemplateId)
                } else {
                    null
                },
                moduleInstanceId = if (keep) existing.moduleInstanceId else null,
                // Настройки энергии переживают пересборку сетки.
                // Без этого любая правка лоадаута (а также установка/снятие
                // другого модуля) сбрасывала allocation и enabled в дефолт —
                // кнопки +/- в UI выглядели нерабочими.
                enabled = if (keep) existing!!.enabled else true,
                energyAllocation = if (keep) existing!!.energyAllocation else Slot.DEFAULT_ALLOCATION,
            )
        }
    }
}
