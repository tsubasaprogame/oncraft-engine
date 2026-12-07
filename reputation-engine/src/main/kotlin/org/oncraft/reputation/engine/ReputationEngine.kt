package org.oncraft.reputation.engine

import org.oncraft.event.model.GameEvent
import org.oncraft.reputation.model.ReputationContext
import org.oncraft.reputation.model.ReputationDelta
import org.oncraft.reputation.model.ReputationRule

/**
 * Движок репутации. Чистая логика: событие + контекст → список delta.
 *
 * Движок НЕ ЗНАЕТ про EventBus и PlayerState. Интеграция — в :app.
 * Это делает движок тестируемым без инфраструктуры.
 */
class ReputationEngine(
    private val registry: ReputationRuleRegistry = ReputationRuleRegistry()
) {

    fun register(rule: ReputationRule) {
        registry.register(rule)
    }

    fun process(event: GameEvent, context: ReputationContext): List<ReputationDelta> =
        registry.all()
            .filter { it.appliesTo(event) }
            .map { it.computeDelta(event, context) }
            .filter { !it.isEmpty() }

    fun ruleCount(): Int = registry.size()
}
