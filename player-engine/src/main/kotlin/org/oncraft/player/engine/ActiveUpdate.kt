package org.oncraft.player.engine

import org.oncraft.player.model.PlayerState

sealed interface ActiveUpdate<out T> {
    data class Commit<T>(
        val state: PlayerState.Active,
        val value: T,
    ) : ActiveUpdate<T>

    data class Keep<T>(
        val value: T,
    ) : ActiveUpdate<T>
}
