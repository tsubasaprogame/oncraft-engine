package org.oncraft.ship.model



/**
 * Конвейер урона в стиле WC3 (решение владельца 2026-10-24).
 *
 * ## Чем отличается от пула HP
 *
 * Раньше щит был **запасом прочности**: пока он не кончится, корпус не
 * страдает. Владелец описал другую механику: щит — это **процентная редукция**,
 * которая действует, пока модуль запитан. Она не тратится и не кончается:
 * кончилась энергия или модуль сломан — редукция ноль.
 *
 * ## Порядок (важен и зафиксирован тестами)
 *
 * ```
 * 1. щит:  −N% (N зависит от вложенной энергии, 0..MAX_REDUCTION)
 * 2. броня корпуса: −M (плоское число)
 * 3. прочие модули: −K (плоские числа)
 * 4. остаток идёт в hullHp
 * ```
 *
 * Порядок не коммутативен: процент до вычитания и после дают разное число.
 * Владелец описал именно «щит отбил 10% → корпус ещё −2», поэтому здесь
 * процент идёт первым.
 *
 * ## Урон может быть нулём, но не отрицательным
 *
 * Редукция только **понижает** урон. Если сумма редукции больше входящего
 * урона, в корпус приходит **0**, а не лечение: атакующий с уроном > 0 не может
 * вылечить цель. Отрицательный урон возможен только явно (heal-механики WC3),
 * и это не задача атаки.
 */
data class DamageResult(
    val incoming: Int,
    val afterShield: Int,
    val afterArmor: Int,
    val afterModules: Int,
    /** Сколько дошло до `hullHp`. Всегда >= 0. */
    val hullDamage: Int,
    /** Сколько урона снял щит (для отображения попапа). */
    val shieldAbsorbed: Int,
)

object DamagePipeline {

    /** Максимальная редукция щита в процентах. 100 = полная неуязвимость. */
    const val MAX_REDUCTION = 80

    /**
     * Применить урон.
     *
     * @param incoming входящий урон (может быть <= 0 — тогда это лечение,
     *   и оно идёт напрямую в hullHp без редукции)
     * @param shieldReductionPercent редукция щита, 0 если нет энергии или сломан
     * @param hullArmor плоская броня корпуса (например +2)
     * @param moduleArmor плоская броня прочих модулей (сумма)
     */
    fun apply(
        incoming: Int,
        shieldReductionPercent: Int,
        hullArmor: Int,
        moduleArmor: Int = 0,
        /** Сопротивление корпуса типу урона, 0..MAX_REDUCTION. */
        typeResistancePercent: Int = 0,
    ): DamageResult {
        // Явный heal (WC3-школа): отрицательный урон лечит и не режется.
        if (incoming <= 0) {
            return DamageResult(
                incoming = incoming,
                afterShield = incoming,
                afterArmor = incoming,
                afterModules = incoming,
                hullDamage = incoming,
                shieldAbsorbed = 0,
            )
        }

        val pct = shieldReductionPercent.coerceIn(0, MAX_REDUCTION)
        val afterShieldRaw = if (pct > 0) {
            incoming - incoming * pct / 100
        } else {
            incoming
        }

        // Сопротивление типу урона — свойство корпуса, до брони.
        val resist = typeResistancePercent.coerceIn(0, MAX_REDUCTION)
        val afterShield = if (resist > 0) {
            afterShieldRaw - afterShieldRaw * resist / 100
        } else {
            afterShieldRaw
        }

        val afterArmor = (afterShield - hullArmor).coerceAtLeast(0)
        val afterModules = (afterArmor - moduleArmor).coerceAtLeast(0)

        return DamageResult(
            incoming = incoming,
            afterShield = afterShield,
            afterArmor = afterArmor,
            afterModules = afterModules,
            hullDamage = afterModules,
            shieldAbsorbed = incoming - afterShield,
        )
    }
}
