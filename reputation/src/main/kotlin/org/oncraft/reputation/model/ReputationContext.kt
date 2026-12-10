package org.oncraft.reputation.model

/**
 * Контекст для правила репутации.
 * Что правило знает о мире в момент события.
 */
data class ReputationContext(
    val currentReputation: Map<String, Int>,
    val currentTick: Long,
    val playerId: String,
    val playerFactionId: String? = null,
    /**
     * Фракция, к которой относится сам игрок (из `content/factions/player.json`).
     *
     * Нужна правилам, которые решают «был ли удар по игроку». Отдельно
     * от [playerFactionId] не вводим: это одно и то же поле, а два
     * источника истины уже дважды приводили к расхождениям.
     */
    val playerShipFaction: String? = playerFactionId,
    /**
     * Свидетели события — NPC в той же системе, которые могут обновить factionOpinions.
     * Используется для factionOpinions: witness обновляет мнение о фракции attacker'а.
     * Пустой список = нет свидетелей (или witness system не подключена).
     */
    val witnesses: List<WitnessRef> = emptyList(),
    /**
     * Faction shooter'а (resolved из shooterId integration layer'ом).
     * Нужно для правил, которые работают с combat events.
     */
    val shooterFaction: String? = null,
    /**
     * Faction target'а (resolved из targetId integration layer'ом).
     * Нужно для правил, которые работают с combat events.
     */
    val targetFaction: String? = null
)
