package org.oncraft.combat.model

import org.oncraft.ship.model.ShipInstance

/**
 * TD-20.1: источник оружия корабля.
 *
 * :combat-engine не знает про :blueprint-engine / ModuleRegistry.
 * Реализация — в :app.
 *
 * MVP: возвращает список установленного оружия.
 * Post-MVP: учитывает сломанные слоты, энергопотребление, overdrive.
 */
interface WeaponResolver {
    fun weaponsFor(ship: ShipInstance): List<ResolvedWeapon>
}

/**
 * Плоский DTO — отвязан от WeaponSpec (blueprint-model).
 * Поля — минимально нужные для fire resolution.
 */
data class ResolvedWeapon(
    val slotIndex: Int,
    val moduleId: String,
    val damage: Int,
    val range: Int,
    val initiative: Int = 0,
    /** Тип урона (решение 2026-10-24): корпус сопротивляется по-разному. */
    val damageType: String = "UNKNOWN",
    /**
     * TD-108b: эффект при попадании в формате `"BURN:2:3"` (тип:урон:тики).
     * null — оружие не накладывает эффектов.
     */
    val applyEffect: String? = null,
    /**
     * Шанс попадания в процентах, `1..100`.
     *
     * Default `100`: старые резолверы и тесты не ломаются,
     * а весь текущий контент попадает всегда.
     */
    val accuracy: Int = 100,
    /**
     * Автоперенаведение при смерти цели (TD-20.4).
     *
     * Default `false`: старое поведение — выстрел пропадает.
     */
    val autoRetarget: Boolean = false,
    val knockback: Float = 0f,
) {
    init {
        require(knockback.isFinite() && knockback >= 0f) {
            "Weapon knockback must be finite and non-negative"
        }
    }
}
