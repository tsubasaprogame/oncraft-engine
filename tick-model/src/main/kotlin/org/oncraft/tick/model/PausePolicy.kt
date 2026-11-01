package org.oncraft.tick.model

/**
 * Controls whether the logic tick loop is running.
 *
 * Stored in :tick-model next to GameTime/TimeScale until GameState exists (TD-10),
 * then it moves into GameState per project rule
 * ("pause policy in GameState, not in LobbyConfig").
 */
enum class PausePolicy {
    /** Tick always runs (background world). */
    ALWAYS,

    /** Tick only when player is on the flight screen (KSP-style). Default. */
    IN_GAME_ONLY,

    /** Tick never runs (debug, multiplayer non-turn). */
    NEVER
}
