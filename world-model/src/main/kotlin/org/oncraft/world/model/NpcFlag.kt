package org.oncraft.world.model

/**
 * Флаги NPC для priority/relevance LOD (см. 3.16 AI_CONTEXT).
 *
 * Player-driven — ставятся событиями игрока, снимаются через время.
 * World-driven — ставятся Director/квестами, снимаются сюжетно.
 * Temporal — временные состояния.
 */
enum class NpcFlag {
    // Player-driven
    PlayerNearby,
    PlayerTargeted,
    PlayerAttacked,
    PlayerHelped,
    PlayerMet,
    PlayerOwes,
    PlayerHuntedBy,

    // World-driven
    FactionCritical,
    QuestGiver,
    QuestTarget,
    DirectorFocus,
    StoryFlag,

    // Temporal
    RecentlyActive,
    InTransit,
    Cooling
}
