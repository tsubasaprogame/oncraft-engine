package org.oncraft.reputation.model

/**
 * Свидетель события — NPC в той же системе, который может обновить factionOpinions.
 *
 * Хранит только instanceId и factionId — достаточно для resolve без загрузки
 * всего PersistentInstance в engine.
 */
data class WitnessRef(
    val instanceId: String,
    val factionId: String
)
