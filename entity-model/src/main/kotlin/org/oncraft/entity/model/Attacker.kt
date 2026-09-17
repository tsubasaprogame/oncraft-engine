package org.oncraft.entity.model

/**
 * Что-то, что может атаковать. Капабилити — можно "миксовать" в реализации.
 *
 * Пример (в :character-model):
 *   data class Warrior(...) : Character, Attacker, HasStats, Movable
 */
interface Attacker : Entity {
    val attackPower: Int
    val attackRange: Int
}
