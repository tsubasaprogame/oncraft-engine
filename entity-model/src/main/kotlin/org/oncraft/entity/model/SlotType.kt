package org.oncraft.entity.model

/**
 * Тип слота. Универсальный — для корабля, инвентаря, станции, планеты.
 */
enum class SlotType {
    WEAPON,
    SHIELD,
    ENGINE,
    REACTOR,
    CARGO,
    SPECIAL,
    // TD-22:
    HULL,
    SHIELD_SPECIAL,
    FUEL,
    SCANNER,
    LOCATOR,
    UTILITY
}
