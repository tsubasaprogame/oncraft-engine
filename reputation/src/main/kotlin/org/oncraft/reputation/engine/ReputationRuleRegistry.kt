package org.oncraft.reputation.engine

import org.oncraft.reputation.model.ReputationRule

/**
 * Реестр правил репутации.
 * Расширяемость: engine.register(rule) — новое правило без правок ядра.
 */
class ReputationRuleRegistry(
    private val rules: MutableList<ReputationRule> = mutableListOf()
) {
    fun register(rule: ReputationRule) {
        rules.add(rule)
    }

    fun all(): List<ReputationRule> = rules.toList()

    fun remove(id: String): Boolean = rules.removeIf { it.id == id }

    fun size(): Int = rules.size
}
