package org.oncraft.player.engine

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.player.model.*
import org.oncraft.event.model.EventBus
import org.oncraft.event.model.EventFactory
import org.oncraft.event.model.CreditsChangedEvent
import org.oncraft.event.model.ItemAddedEvent
import org.oncraft.event.model.ItemRemovedEvent
import org.oncraft.event.model.ReputationChangedEvent

class PlayerEngine(
    override val playerId: String,
    initialState: PlayerState,
    private val eventBus: EventBus? = null
) : PlayerEngineAPI {

    init {
        require(initialState.playerId == playerId) {
            "initialState.playerId (${initialState.playerId}) != engine.playerId ($playerId)"
        }
    }

    private var currentState: PlayerState = initialState

    override suspend fun current(): Result<PlayerState> {
        return Result.Success(currentState)
    }

    override suspend fun version(): Result<Long> {
        return Result.Success(currentState.version)
    }

    override suspend fun addCredits(amount: Long): Result<PlayerState> {
        return try {
            require(amount > 0) { "Amount must be positive: $amount" }
            if (currentState.credits > Long.MAX_VALUE - amount) {
                return Result.Failure(OnCraftError.InvalidAmount("Credit overflow"))
            }
            val newState = currentState.withCredits(currentState.credits + amount)
            currentState = newState

            eventBus?.publish(CreditsChangedEvent(
                eventId = EventFactory.nextId(),
                timestampMs = EventFactory.now(),
                playerId = playerId,
                oldValue = currentState.credits,
                newValue = newState.credits,
                delta = amount
            ))

            Result.Success(newState)
        } catch (e: IllegalArgumentException) {
            Result.Failure(OnCraftError.InvalidAmount(e.message ?: "Invalid amount"))
        }
    }

    override suspend fun spendCredits(amount: Long): Result<PlayerState> {
        return try {
            require(amount > 0) { "Amount must be positive: $amount" }
            if (currentState.credits < amount) {
                return Result.Failure(OnCraftError.InsufficientFunds(
                    "Need $amount credits, have ${currentState.credits}"
                ))
            }
            val newState = currentState.withCredits(currentState.credits - amount)
            currentState = newState

            eventBus?.publish(CreditsChangedEvent(
                eventId = EventFactory.nextId(),
                timestampMs = EventFactory.now(),
                playerId = playerId,
                oldValue = currentState.credits,
                newValue = newState.credits,
                delta = -amount
            ))

            Result.Success(newState)
        } catch (e: IllegalArgumentException) {
            Result.Failure(OnCraftError.InvalidAmount(e.message ?: "Invalid amount"))
        }
    }

    override suspend fun addItem(itemId: String, qty: Int): Result<PlayerState> {
        return try {
            require(itemId.isNotBlank()) { "Item id must not be blank" }
            require(qty > 0) { "Quantity must be positive: $qty" }

            val currentQty = currentState.inventory[itemId] ?: 0
            if (currentQty > Int.MAX_VALUE - qty) {
                return Result.Failure(OnCraftError.InvalidAmount("Item overflow for $itemId"))
            }
            val newState = currentState.withItem(itemId, currentQty + qty)
            currentState = newState

            eventBus?.publish(ItemAddedEvent(
                eventId = EventFactory.nextId(),
                timestampMs = EventFactory.now(),
                playerId = playerId,
                itemId = itemId,
                count = qty,
                newTotal = newState.inventory[itemId] ?: 0
            ))

            Result.Success(newState)
        } catch (e: IllegalArgumentException) {
            Result.Failure(OnCraftError.InvalidAmount(e.message ?: "Invalid item"))
        }
    }

    override suspend fun removeItem(itemId: String, qty: Int): Result<PlayerState> {
        return try {
            require(itemId.isNotBlank()) { "Item id must not be blank" }
            require(qty > 0) { "Quantity must be positive: $qty" }

            val currentQty = currentState.inventory[itemId] ?: 0
            if (currentQty < qty) {
                return Result.Failure(OnCraftError.InsufficientItems(
                    "Need $qty of $itemId, have $currentQty"
                ))
            }
            val newQty = currentQty - qty
            val newState = currentState.withItem(itemId, newQty)
            currentState = newState

            eventBus?.publish(ItemRemovedEvent(
                eventId = EventFactory.nextId(),
                timestampMs = EventFactory.now(),
                playerId = playerId,
                itemId = itemId,
                count = qty,
                newTotal = newQty
            ))

            Result.Success(newState)
        } catch (e: IllegalArgumentException) {
            Result.Failure(OnCraftError.InvalidAmount(e.message ?: "Invalid item"))
        }
    }

    override suspend fun hasItem(itemId: String, qty: Int): Boolean {
        return (currentState.inventory[itemId] ?: 0) >= qty
    }

    override suspend fun itemCount(itemId: String): Int {
        return currentState.inventory[itemId] ?: 0
    }

    override suspend fun addReputation(factionId: String, delta: Int): Result<PlayerState> {
        return try {
            require(factionId.isNotBlank()) { "Faction id must not be blank" }
            val currentRep = currentState.reputation[factionId] ?: 0
            val newRep = currentRep + delta
            val newState = currentState.withReputation(factionId, newRep)
            currentState = newState

            eventBus?.publish(ReputationChangedEvent(
                eventId = EventFactory.nextId(),
                timestampMs = EventFactory.now(),
                playerId = playerId,
                factionId = factionId,
                oldValue = currentRep,
                newValue = newRep,
                delta = delta
            ))

            Result.Success(newState)
        } catch (e: IllegalArgumentException) {
            Result.Failure(OnCraftError.InvalidAmount(e.message ?: "Invalid faction"))
        }
    }

    override suspend fun reputation(factionId: String): Int {
        return currentState.reputation[factionId] ?: 0
    }

    override suspend fun restore(state: PlayerState): Result<PlayerState> {
        if (state.playerId != this.playerId) {
            return Result.Failure(OnCraftError.PlayerNotFound(
                "State player ${state.playerId} != engine player $playerId"
            ))
        }
        currentState = state
        return Result.Success(state)
    }
}
