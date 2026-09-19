package org.oncraft.reputation.model

/**
 * Результат применения правила.
 * changes: factionId → изменение репутации (может быть + и -).
 * reason: короткая строка для лога/UI ("attacked_pirate_ship").
 */
data class ReputationDelta(
    val changes: Map<String, Int>,
    val reason: String
) {
    companion object {
        val EMPTY = ReputationDelta(emptyMap(), "noop")
    }

    fun isEmpty(): Boolean = changes.isEmpty()
}
