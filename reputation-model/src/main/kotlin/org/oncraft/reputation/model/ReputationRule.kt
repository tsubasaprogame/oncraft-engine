package org.oncraft.reputation.model

import org.oncraft.event.model.GameEvent

/**
 * Правило изменения репутации на основе события.
 *
 * Расширяемость: новое правило = новый класс + engine.register(rule).
 * Ядро репутации не меняется.
 */
interface ReputationRule {
    /** Уникальный ID правила (для лога, отладки). */
    val id: String

    /** Применимо ли правило к этому событию. */
    fun appliesTo(event: GameEvent): Boolean

    /** Какие изменения репутации применить. Возвращать ReputationDelta.EMPTY, если нет изменений. */
    fun computeDelta(event: GameEvent, context: ReputationContext): ReputationDelta
}
