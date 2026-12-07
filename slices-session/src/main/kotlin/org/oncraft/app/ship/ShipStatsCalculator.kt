package org.oncraft.app.ship

import org.oncraft.stat.model.StatModifier
import org.oncraft.stat.model.StatOp
import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType
import kotlin.math.pow

/**
 * INVENTORY-ROADMAP шаг 1 (узкий срез): единый конвейер статов корабля.
 *
 * Зачем: сейчас статы корабля живут в двух слоях — **полями** `ShipInstance`
 * (`speed`, `maxHullHp`, `mass`, …) и **мапой** `ShipInstance.stats`
 * (`damageReduction`, `repairRate`). Правило сложения при этом разное:
 * `ShipStatsRecomputer` суммирует, а `ItemResolver.mergedStats` перекрывает.
 * Для модели «предмет даёт +2 к скорости» это ломается — поле перезаписывается целиком.
 *
 * **Этот класс ничего не отменяет.** `ShipStatsRecomputer` остаётся рабочим путём,
 * пока конвейер не покроет его полностью тестами. `ShipStatsCalculator` — новая,
 * чистая реализация рядом, у которой:
 *  - один тип модификатора ([StatModifier] с [StatOp]);
 *  - порядок разрешения ADD → PERCENT → OVERRIDE, детерминированный;
 *  - диминишинг стаков как явный режим, а не «блок кода на каждый тип»;
 *  - результат — отдельный value-объект, а не мутация `ShipInstance`.
 *
 * Важно для боя (RELEASE-SCOPE §9.5): **энергия и масса идут через тот же конвейер**,
 * а не считаются отдельными ветками. Энергия — боевой ресурс за такт, масса влияет
 * на манёвр (massFactor).
 */
internal object ShipStatsCalculator {

    /**
     * Производные характеристики. Не `ShipInstance`: это вычисление, а не состояние.
     *
     * @param energyCapacity суммарный запас энергии за такт от реакторов
     * @param energyPerTurn расход энергии всем установленным оружием за такт
     * @param totalMass базовая масса корпуса + масса модулей
     * @param massFactor множитель манёвра (1.0 = пустой корабль, ниже = тяжелее)
     * @param overloaded масса превысила предел корпуса
     */
    data class ShipDerivedStats(
        val speed: Int = 0,
        val accel: Int = 0,
        val turn: Int = 0,
        val maxHullHp: Int = 0,
        val maxShieldHp: Int = 0,
        val maxFuel: Int = 0,
        val cargoCapacity: Int = 0,
        val damageReduction: Int = 0,
        val interactionRadius: Int = 0,
        val scannerPercent: Int = 0,
        val grabRadius: Int = 0,
        val pullSpeed: Int = 0,
        val energyCapacity: Int = 0,
        val energyPerTurn: Int = 0,
        val totalMass: Int = 0,
        val maxMass: Int = 0,
        val massFactor: Float = 1.0f,
        val overloaded: Boolean = false,
    )

    /** Значения, которые уже собраны из модулей до разрешения модификаторов. */
    private data class Accumulated(
        val flat: MutableMap<String, Double> = mutableMapOf(),
        val percent: MutableMap<String, Double> = mutableMapOf(),
    ) {
        fun add(target: String, op: StatOp, value: Double) {
            val bucket = if (op == StatOp.PERCENT) percent else flat
            bucket[target] = (bucket[target] ?: 0.0) + value
        }

        fun value(target: String): Double {
            val base = flat[target] ?: 0.0
            val pct = percent[target] ?: 0.0
            return base * (1.0 + pct / 100.0)
        }
    }

    /**
     * Собрать модификаторы из установленных модулей.
     *
     * Семантика `ModuleBlueprint.stats: Map<String, Int>` — **ADD** (обратная совместимость
     * с 33 существующими JSON). Явные `StatModifier` из [ModuleBlueprint.modifiers]
     * добавляются поверх и могут нести `PERCENT`/`OVERRIDE`.
     */
    fun collectModifiers(
        installed: List<ModuleBlueprint>,
    ): List<StatModifier> {
        val result = mutableListOf<StatModifier>()
        for (module in installed) {
            for ((target, value) in module.stats) {
                result += StatModifier(
                    sourceId = module.id,
                    target = target,
                    op = StatOp.ADD,
                    value = value,
                )
            }
            result += module.modifiers
        }
        return result
    }

    /**
     * Разрешить список модификаторов в значения по цели.
     *
     * Порядок фиксирован: ADD → PERCENT → OVERRIDE. Это и есть «одно правило сложения».
     * Диминишинг — отдельный вызов [sumWithDiminishing] для целей, где он нужен
     * (защита, сканер, локатор), а не «режим внутри общей суммы».
     */
    fun resolve(
        modifiers: List<StatModifier>,
        base: Map<String, Double> = emptyMap(),
    ): Map<String, Double> {
        val acc = Accumulated()
        for ((target, value) in base) acc.add(target, StatOp.ADD, value)

        // 1. ADD — суммируем
        modifiers.filter { it.op == StatOp.ADD }
            .forEach { acc.add(it.target, StatOp.ADD, it.asDouble) }
        // 2. PERCENT — процент от уже сложенной базы
        modifiers.filter { it.op == StatOp.PERCENT }
            .forEach { acc.add(it.target, StatOp.PERCENT, it.asDouble) }
        // 3. OVERRIDE — перекрывает итог целиком (последний выигрывает, порядок стабилен)
        val overrides = modifiers.filter { it.op == StatOp.OVERRIDE }
        val resolved = acc.flat.keys.union(acc.percent.keys)
            .associateWith { acc.value(it) }
            .toMutableMap()
        overrides.forEach { resolved[it.target] = it.asDouble }

        return resolved
    }

    /**
     * Сумма значений с диминишингом `v * 0.5^i` по убыванию.
     *
     * Это поведение уже есть в `ShipStatsRecomputer` для SHIELD_SPECIAL/LOCATOR/SCANNER/
     * UTILITY — здесь оно вынесено в одну функцию вместо четырёх копий блока кода.
     */
    fun sumWithDiminishing(values: List<Int>, floor: Int = 0): Int {
        var acc = 0.0
        values.sortedDescending().forEachIndexed { i, v ->
            acc += v * 0.5.pow(i.toDouble())
        }
        return acc.toInt().coerceAtLeast(floor)
    }

    /**
     * Расчёт от корпуса — основной путь после решения 2026-10-21.
     *
     * Корпус — единственный источник базовых статов:
     * слоты, `baseHullHp`, `baseShieldHp`, `baseMass`, `maxMass`, `allowOverload`.
     *
     * **`hull == null` — корабль без корпуса.** Все статы нулевые, слотов нет.
     * Корабль существует (маяк погибшего игрока, NPC вне корабля), но не летает —
     * проверка лётности живёт в сессии, а не здесь.
     */
    fun calculate(
        hull: HullBlueprint?,
        modules: ModuleRegistry,
        instanceTemplateId: ((String) -> String?)? = null,
        overloadMode: String = "hull",
    ): ShipDerivedStats {
        if (hull == null) {
            return ShipDerivedStats(
                speed = 0, accel = 0, turn = 0,
                maxHullHp = 0, maxShieldHp = 0, maxFuel = 0,
                cargoCapacity = 0, damageReduction = 0,
                interactionRadius = 0, scannerPercent = 0,
                grabRadius = 0, pullSpeed = 0,
                energyCapacity = 0, energyPerTurn = 0,
                totalMass = 0, maxMass = 0,
                massFactor = 0.0f, overloaded = false,
            )
        }
        return calculate(
            slots = hull.providesSlots.map {
                Slot(type = it.type, index = it.index, x = it.x, y = it.y)
            },
            modules = modules,
            baseSpeed = 0,
            baseMaxHullHp = hull.baseHullHp,
            baseMaxShieldHp = hull.baseShieldHp,
            baseMaxFuel = 0,
            baseMass = hull.baseMass,
            maxMass = hull.maxMass,
            allowOverload = hull.allowOverload,
            instanceTemplateId = instanceTemplateId,
            overloadMode = overloadMode,
        )
    }

    /**
     * Полный расчёт из слотов.
     *
     * Масса и энергия считаются здесь же — отдельные ветки для них запрещены
     * (RELEASE-SCOPE §9.5).
     *
     * @param instanceTemplateId резолвер `instanceId -> templateId`; без него
     *   слоты с `moduleInstanceId` пропускаются (как в `ModuleWeaponResolver`).
     */
    fun calculate(
        slots: List<Slot>,
        modules: ModuleRegistry,
        baseSpeed: Int,
        baseMaxHullHp: Int,
        baseMaxShieldHp: Int,
        baseMaxFuel: Int,
        baseMass: Int,
        maxMass: Int,
        allowOverload: Boolean,
        instanceTemplateId: ((String) -> String?)? = null,
        overloadMode: String = "hull",
    ): ShipDerivedStats {
        val active = activeModules(slots, modules, instanceTemplateId)
        // Выключенные/обесточенные модули не дают статов, но всё ещё весят.
        val running = active.filter { it.efficiency > 0f }
        val installed = active.map { it.module }
        val modifiers = collectModifiers(running.map { it.module })

        // Статы, зависящие от эффективности: собираем вручную, а не через `collectModifiers`,
        // потому что масштаб зависит от слота, а не от типа модуля.
        val scaledStats = mutableMapOf<String, Int>()
        running.forEach { entry ->
            entry.module.stats.forEach { (key, value) ->
                val factor = energyScaledKeys(key) ?: return@forEach
                if (factor) {
                    scaledStats[key] = (scaledStats[key] ?: 0) + scaled(value, entry.efficiency)
                }
            }
        }
        // Независящие от энергии статы (защита, сканер, локатор) — только у работающих
        // модулей; выключенный щит не должен давать защиту.
        val unscaled = running
            .flatMap { entry -> entry.module.stats.filterKeys { energyScaledKeys(it) != true }.entries }
            .groupBy({ it.key }, { it.value })

        val base = mapOf(
            "speed" to baseSpeed.toDouble(),
            "maxHullHp" to baseMaxHullHp.toDouble(),
            "maxShieldHp" to baseMaxShieldHp.toDouble(),
            "maxFuel" to baseMaxFuel.toDouble(),
        )
        // База + уже масштабированные энергетические статы.
        // `collectModifiers` берёт статы как есть, поэтому энергозависимые
        // параметры не должны туда попадать дважды — они приходят из `scaledStats`.
        val resolvedBase = base.entries.associate { (key, value) ->
            key to (value + (scaledStats[key] ?: 0))
        }
        val energyAwareModifiers = modifiers.filter { energyScaledKeys(it.target) != true } +
            running.flatMap { entry ->
                entry.module.modifiers.filter { energyScaledKeys(it.target) == true }
            }
        val resolved = resolve(energyAwareModifiers, resolvedBase)

        val modulesMass = installed.sumOf { it.mass }
        val totalMass = baseMass + modulesMass
        val overloaded = totalMass > maxMass
        val canOverload = when (overloadMode) {
            "strict" -> false
            "free" -> true
            "hull" -> allowOverload
            else -> false
        }
        val massFactor = computeMassFactor(totalMass, baseMass, maxMass, canOverload)

        return ShipDerivedStats(
            speed = resolved["speed"]?.toInt() ?: baseSpeed,
            accel = resolved["accel"]?.toInt() ?: 0,
            turn = resolved["turn"]?.toInt() ?: 0,
            maxHullHp = resolved["maxHullHp"]?.toInt() ?: baseMaxHullHp,
            maxShieldHp = resolved["maxShieldHp"]?.toInt() ?: baseMaxShieldHp,
            maxFuel = resolved["maxFuel"]?.toInt() ?: baseMaxFuel,
            cargoCapacity = resolved["cargoCapacity"]?.toInt()
                ?: (resolved["maxHullHp"]?.toInt() ?: baseMaxHullHp),
            damageReduction = sumWithDiminishing(
                unscaled[REDUCTION_KEY] ?: emptyList()
            ).coerceIn(0, 99),
            interactionRadius = sumWithDiminishing(
                unscaled[LOCATOR_KEY] ?: emptyList()
            ),
            scannerPercent = sumWithDiminishing(
                unscaled[SCANNER_KEY] ?: emptyList()
            ),
            grabRadius = sumWithDiminishing(
                running.filter { it.module.id.startsWith(GRABBER_PREFIX) }
                    .mapNotNull { it.module.stats[GRAB_RADIUS_KEY] }
            ),
            pullSpeed = sumWithDiminishing(
                running.filter { it.module.id.startsWith(GRABBER_PREFIX) }
                    .mapNotNull { it.module.stats[PULL_SPEED_KEY] }
            ),
            energyCapacity = resolved[ENERGY_CAPACITY_KEY]?.toInt() ?: 0,
            // Траты считаем только у работающих модулей: выключенный не тратит энергию.
            energyPerTurn = running.filter { it.consumesEnergy }.sumOf { it.module.energyCost },
            totalMass = totalMass,
            maxMass = maxMass,
            massFactor = massFactor,
            overloaded = overloaded,
        )
    }

    /**
     * Множитель манёвра. Вынесен отдельно, чтобы одинаково считался и здесь,
     * и в `ShipStatsRecomputer` — расхождение массы между путями недопустимо.
     */
    internal fun computeMassFactor(
        totalMass: Int,
        baseMass: Int,
        maxMass: Int,
        canOverload: Boolean,
    ): Float {
        val denom = (maxMass - baseMass).coerceAtLeast(1)
        val loadRatio = (totalMass - baseMass).toDouble() / denom
        val effectiveRatio = if (!canOverload) loadRatio.coerceAtMost(1.0) else loadRatio
        return if (effectiveRatio <= 1.0) {
            (1.0 - effectiveRatio * 0.6)
        } else {
            (0.4 / effectiveRatio.pow(1.5)).coerceAtLeast(0.05)
        }.toFloat()
    }

    private fun installedModules(
        slots: List<Slot>,
        modules: ModuleRegistry,
        instanceTemplateId: ((String) -> String?)?,
    ): List<ModuleBlueprint> = slots.mapNotNull { slot ->
        val templateId = slot.moduleId ?: slot.moduleInstanceId?.let { instanceTemplateId?.invoke(it) }
        templateId?.let { modules.get(it) }
    }

    /**
     * Модуль, реально работающий в слоте, с учётом управления энергией.
     *
     * Решение 2026-10-21 (три состояния):
     *  - выключен или обесточен — не влияет ни на что, кроме массы и энергии;
     *  - `allocation < 100` — недокорм: статы падают пропорционально;
     *  - `allocation > 100` — форсаж: статы растут пропорционально.
     *
     * @param efficiency множитель статов (`1.0` — норма)
     */
    private data class ActiveModule(
        val module: ModuleBlueprint,
        val efficiency: Float,
        val consumesEnergy: Boolean,
    )

    private fun activeModules(
        slots: List<Slot>,
        modules: ModuleRegistry,
        instanceTemplateId: ((String) -> String?)?,
    ): List<ActiveModule> = slots.mapNotNull { slot ->
        val templateId = slot.moduleId ?: slot.moduleInstanceId?.let { instanceTemplateId?.invoke(it) }
        val module = templateId?.let { modules.get(it) } ?: return@mapNotNull null

        // Реактор не потребляет энергию и работает всегда, пока стоит.
        val isReactor = module.type == SlotType.REACTOR
        val operating = isReactor || slot.isOperating

        ActiveModule(
            module = module,
            efficiency = if (operating) slot.efficiency else 0f,
            consumesEnergy = operating && !isReactor,
        )
    }

    /**
     * Применить эффективность к статам модуля.
     *
     * Округляем вниз: недокорм не может случайно дать больше нормы,
     * а форсаж 110% на стате 5 даёт 5 (а не 6) — чтобы числа были предсказуемы.
     */
    private fun scaled(value: Int, efficiency: Float): Int =
        (value * efficiency).toInt()

    /**
     * Зависит ли стат от выделенной энергии.
     *
     * Масштабируются «силовые» параметры: скорость, тяга, урон корпуса.
     * Защита и радиусы сканера/локатора — бинарные: либо модуль работает,
     * либо нет; недокорм их не ослабляет (иначе щит на 50% был бы бесполезен
     * вдвойне — и поглощение, и ёмкость).
     *
     * @return `true` — масштабировать, `false` — как есть, `null` — не наш стат
     */
    private fun energyScaledKeys(key: String): Boolean? = when (key) {
        "speed", "accel", "turn", "maxFuel", "repairRate" -> true
        "maxHullHp", "maxShieldHp", "damageReduction",
        "visibilityRadius", "scannerPercent", "grabRadius", "pullSpeed",
        "energyCapacity" -> false
        else -> null
    }

    private const val REDUCTION_KEY = "damageReduction"
    private const val LOCATOR_KEY = "visibilityRadius"
    private const val SCANNER_KEY = "scannerPercent"
    private const val GRAB_RADIUS_KEY = "grabRadius"
    private const val PULL_SPEED_KEY = "pullSpeed"
    private const val ENERGY_CAPACITY_KEY = "energyCapacity"
    private const val GRABBER_PREFIX = "cargo_grabber"
}
