package org.oncraft.reputation.model

/**
 * Контекст для правила репутации.
 * Что правило знает о мире в момент события.
 */
data class ReputationContext(
    val currentReputation: Map<String, Int>,
    val currentTick: Long,
    val playerId: String,
    val playerFactionId: String? = null
)
