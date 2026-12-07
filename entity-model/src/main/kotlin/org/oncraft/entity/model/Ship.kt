package org.oncraft.entity.model

/**
 * Корабль как сущность.
 *
 * Тонкий контракт. Полная реализация (с полями, логикой)
 * будет в :ship-model.
 */
interface Ship : Entity {
    val hullHp: Int
    val maxHullHp: Int
    val shieldHp: Int
    val maxShieldHp: Int
    val fuel: Double
    val maxFuel: Double
}
