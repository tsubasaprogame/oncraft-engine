package org.oncraft.player.engine

import org.oncraft.core.errors.Result
import org.oncraft.player.model.PlayerState

interface PlayerEngineAPI {
    val playerId: String

    suspend fun current(): Result<PlayerState>
    suspend fun version(): Result<Long>

    // Credits
    suspend fun addCredits(amount: Long, tick: Long = 0L): Result<PlayerState>
    suspend fun spendCredits(amount: Long, tick: Long = 0L): Result<PlayerState>

    // Inventory
    suspend fun addItem(itemId: String, qty: Int, tick: Long = 0L): Result<PlayerState>
    suspend fun removeItem(itemId: String, qty: Int, tick: Long = 0L): Result<PlayerState>
    suspend fun hasItem(itemId: String, qty: Int = 1): Boolean
    suspend fun itemCount(itemId: String): Int

    // Reputation
    suspend fun addReputation(factionId: String, delta: Int, tick: Long = 0L): Result<PlayerState>
    suspend fun reputation(factionId: String): Int

    // Restore
    suspend fun restore(state: PlayerState, tick: Long = 0L): Result<PlayerState>
}
