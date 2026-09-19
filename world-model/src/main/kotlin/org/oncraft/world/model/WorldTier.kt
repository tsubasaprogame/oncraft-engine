package org.oncraft.world.model

/**
 * Уровень детализации симуляции системы.
 *
 * - NEAR: игрок в системе. Full sim, 60 Hz, все корабли.
 * - MID: соседняя с игроком система (1 прыжок). 10 Hz упрощённо.
 * - FAR: 2+ прыжка от игрока. Статистика, раз в 100 тиков.
 * - DORMANT: не посещена игроком, не соседняя. Только в save.
 */
enum class WorldTier {
    NEAR,
    MID,
    FAR,
    DORMANT;

    val tickInterval: Int get() = when (this) {
        NEAR -> 1
        MID -> 6
        FAR -> 100
        DORMANT -> Int.MAX_VALUE
    }
}
