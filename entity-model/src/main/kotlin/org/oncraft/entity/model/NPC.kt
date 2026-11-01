package org.oncraft.entity.model

/**
 * NPC — неуправляемая сущность.
 *
 * Тонкий контракт. Полная реализация (с полями, логикой)
 * будет в :character-model.
 */
interface NPC : LivingEntity {
    val factionId: String
}
