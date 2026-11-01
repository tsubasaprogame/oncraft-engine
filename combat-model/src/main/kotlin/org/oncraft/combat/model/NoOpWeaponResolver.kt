package org.oncraft.combat.model

import org.oncraft.ship.model.ShipInstance

/**
 * TD-20.1: пустая реализация. Корабль без оружия — 0 выстрелов.
 * Используется в CLI/debug, где ModuleRegistry недоступен.
 */
object NoOpWeaponResolver : WeaponResolver {
    override fun weaponsFor(ship: ShipInstance): List<ResolvedWeapon> = emptyList()
}
