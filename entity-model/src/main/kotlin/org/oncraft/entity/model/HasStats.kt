package org.oncraft.entity.model

/**
 * Сущность с набором характеристик (strength, agility, intelligence, ...).
 * Гибкие String -> Int, чтобы не мигрировать схему при новых статах.
 */
interface HasStats : Entity {
    val stats: Map<String, Int>
    fun stat(name: String): Int = stats[name] ?: 0
}
