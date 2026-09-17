package org.oncraft.entity.model

/**
 * Предмет в мире.
 *
 * Тонкий контракт. Полная реализация (с полями, логикой)
 * будет в :item-model.
 */
interface Item : Entity {
    val description: String
}
