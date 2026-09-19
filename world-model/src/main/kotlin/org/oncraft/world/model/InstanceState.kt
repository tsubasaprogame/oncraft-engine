package org.oncraft.world.model

/**
 * Состояние persistent instance NPC.
 */
enum class InstanceState {
    ALIVE,
    DEAD,
    FLED,       // ушёл из системы, но не мёртв
    CAPTURED,   // захвачен (для будущего)
    UNKNOWN     // потерян из виду
}
