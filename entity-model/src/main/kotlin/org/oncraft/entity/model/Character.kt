package org.oncraft.entity.model

/**
 * Игрок как сущность.
 *
 * Тонкий контракт. Полная реализация (с полями, логикой)
 * будет в :character-model.
 */
interface Character : LivingEntity {
    val level: Int
    val xp: Long
}
