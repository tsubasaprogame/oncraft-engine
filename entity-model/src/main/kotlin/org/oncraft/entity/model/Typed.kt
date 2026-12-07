package org.oncraft.entity.model

/**
 * Сущность, знающая свой EntityType.
 */
interface Typed : Entity {
    val type: EntityType
}
