package org.oncraft.net.prediction

import org.oncraft.net.mode.PlayerWorldState

/**
 * Merged render view produced by [PredictionEngine.renderState].
 *
 * [players] always contains the predicted local player (when present) plus remote players at the
 * caller-chosen render tick, sorted by player id. [sampledRemoteTick] is the tick remote players
 * were sampled at. It equals the last applied server tick when interpolation is disabled.
 */
data class PredictionRenderState(
    val predictedTick: Long,
    val sampledRemoteTick: Double,
    val interpolated: Boolean,
    val localPlayerId: String,
    val players: List<PlayerWorldState>,
) {
    /** Number of remote players in the merged view. */
    val remotePlayerCount: Int get() = players.count { it.playerId != localPlayerId }

    /** Predicted local player, or `null` when it is absent from authority. */
    val localPlayer: PlayerWorldState? get() =
        players.firstOrNull { it.playerId == localPlayerId }

    /** Remote-only players, sorted by id. */
    val remotePlayers: List<PlayerWorldState> get() =
        players.filter { it.playerId != localPlayerId }
}
