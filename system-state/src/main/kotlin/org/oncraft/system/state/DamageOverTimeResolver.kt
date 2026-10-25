package org.oncraft.system.state

import org.oncraft.ship.model.DamagePipeline

/**
 * Применение длительных эффектов (DoT) — TD-108b.
 *
 * ## Когда вызывается
 *
 * **Раз за боевой ход**, как регенерация (TD-161) — не каждый тик.
 * Обоснование то же: 90 тиков на ход при 30 Гц дали бы 90-кратный урон,
 * если тикать DoT каждый тик. Реген проверяет `tick % 90 == 0`; здесь
 * факт «ход завершён» определяет вызывающая сторона, чтобы не зависеть
 * от магии числа.
 *
 * ## Через тот же конвейер, что и выстрелы
 *
 * DoT не «пробивает» броню: урон идёт через [DamagePipeline] с теми же
 * `shieldReduction` / `hullArmor` / сопротивлением типу. Иначе горящий
 * корабль с многослойной бронёй получал бы полный урон.
 *
 * ## Детерминизм
 *
 * Корабли обходятся в порядке `shipId` (отсортированная коллекция), эффекты —
 * в порядке своего списка (он стабилизирован при наложении). Никакого
 * `Random()`: сам DoT без случая, разброс не нужен.
 */
object DamageOverTimeResolver {

    /**
     * Результат применения DoT к одному кораблю.
     *
     * @param ship корабль после урона и продвижения счётчиков
     * @param totalDamage сколько дошло до `hullHp` (0 = эффектов не было)
     * @param died true, если корабль был жив и умер от этого DoT
     * @param killerId источник последнего нанёсшего урон DoT (для килл-кредита)
     */
    data class Result(
        val ship: ShipInSpace,
        val totalDamage: Int,
        val died: Boolean,
        val killerId: String?,
    )

    /**
     * Применить все активные эффекты к одному кораблю за один боевой ход.
     *
     * Мёртвый корабль не обрабатывается: `died = false`, состояние
     * возвращается без изменений. Иначе DoT «убивал» бы труп второй раз
     * и публиковал `ShipKilledEvent` повторно.
     */
    fun apply(ship: ShipInSpace): Result {
        if (!ship.ship.isAlive) {
            return Result(ship = ship, totalDamage = 0, died = false, killerId = null)
        }
        if (ship.effects.isEmpty()) {
            return Result(ship = ship, totalDamage = 0, died = false, killerId = null)
        }

        var damaged = ship.ship
        var total = 0
        var lastKiller: String? = null
        val aliveBefore = damaged.isAlive

        // Список стабилен: порядок задан при наложении (см. DamageOverTime).
        for (effect in ship.effects) {
            if (effect.isExpired) continue
            if (!damaged.isAlive) break // дважды не убиваем

            val resistanceKey = "resist${effect.damageType.lowercase().replaceFirstChar { it.uppercase() }}"
            val result = DamagePipeline.apply(
                incoming = effect.damagePerTick,
                shieldReductionPercent = damaged.stats["shieldReduction"] ?: 0,
                hullArmor = damaged.stats["hullArmor"] ?: 0,
                moduleArmor = damaged.stats["armor"] ?: 0,
                typeResistancePercent = damaged.stats[resistanceKey] ?: 0,
            )
            if (result.hullDamage > 0) {
                damaged = damaged.takeDamage(effect.damagePerTick, effect.damageType)
                total += result.hullDamage
                lastKiller = effect.sourceShipId
            }
        }

        // Продвигаем счётчики и выбрасываем исчерпанные. Делается даже если
        // урон был нулевым: эффект с истёкшими тиками не должен висеть вечно.
        val advanced = ship.effects
            .map { it.afterTurn() }
            .filterNot { it.isExpired }

        val died = aliveBefore && !damaged.isAlive
        return Result(
            ship = ship.withShip(damaged).withEffects(advanced),
            totalDamage = total,
            died = died,
            killerId = if (died) lastKiller else null,
        )
    }

    /**
     * Наложить эффект на корабль.
     *
     * **Не стакается по типу** — обновляется сильнейшим. Обоснование в KDoc
     * [DamageOverTime]: три пушки одного типа не должны давать тройной DoT.
     *
     * Эффект с нулевым уроном или нулевой длительностью **не накладывается**
     * вовсе — иначе в состоянии копились бы записи-пустышки.
     */
    fun applyEffect(ship: ShipInSpace, effect: DamageOverTime): ShipInSpace {
        if (effect.isExpired) return ship

        val existing = ship.effects.indexOfFirst { it.type == effect.type }
        val merged = if (existing < 0) {
            ship.effects + effect
        } else {
            val old = ship.effects[existing]
            // Сильнейший побеждает по урону; при равенстве — большая длительность.
            val winner = when {
                effect.damagePerTick > old.damagePerTick -> effect
                effect.damagePerTick < old.damagePerTick -> old
                effect.remainingTicks >= old.remainingTicks -> effect
                else -> old
            }
            ship.effects.toMutableList().also { it[existing] = winner }
        }
        // Сортировка по типу: порядок применения не должен зависеть от того,
        // в каком порядке оружие накладывало эффекты.
        return ship.withEffects(merged.sortedBy { it.type })
    }
}
