package org.oncraft.entity.model

/**
 * Базовый интерфейс для всех игровых сущностей.
 * Только контракт — никаких полей и реализаций.
 */
interface Entity {
    val id: String
    val name: String
}
