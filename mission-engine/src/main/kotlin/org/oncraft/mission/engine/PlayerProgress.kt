package org.oncraft.mission.engine

/**
 * Абстракция прогресса игрока для проверки prerequisites.
 * Отделяет :mission-engine от :player-model.
 */
data class PlayerProgress(
    val items: Map<String, Int> = emptyMap(),
    val reputation: Map<String, Int> = emptyMap(),
    val completedMissionIds: Set<String> = emptySet()
) {
    companion object {
        val EMPTY = PlayerProgress()
    }
}
