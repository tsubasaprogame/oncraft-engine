package org.oncraft.entity.model

/**
 * Сущность с HP — персонажи, NPC, враги.
 */
interface LivingEntity : Entity {
    val hp: Int
    val maxHp: Int
}
