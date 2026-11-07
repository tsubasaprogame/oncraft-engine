package org.oncraft.player.engine

import kotlinx.coroutines.CancellationException
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.item.model.ItemFactory
import org.oncraft.item.model.ItemInstance
import org.oncraft.player.model.PlayerState
import org.oncraft.player.model.withInventory

/** Transfers items between authoritative player engines on the game thread. */
class ItemTransferService {
    suspend fun transfer(
        sender: PlayerEngine,
        recipient: PlayerEngine,
        templateId: String,
        quantity: Int,
    ): Result<Unit> {
        if (templateId.isBlank() || quantity <= 0) {
            return Result.Failure(OnCraftError.InvalidAmount("Transfer requires an item and positive quantity"))
        }
        if (sender.playerId == recipient.playerId) {
            return Result.Failure(OnCraftError.ValidationError("Cannot transfer items to the same player"))
        }
        return try {
            val item = ItemFactory.create(templateId = templateId, count = quantity)
            val senderReady = inspectSender(sender, templateId, quantity)
            if (senderReady is Result.Failure) return senderReady
            val recipientReady = inspectRecipient(recipient, item)
            if (recipientReady is Result.Failure) return recipientReady

            val removed = removeFromSender(sender, templateId, quantity)
            if (removed is Result.Failure) return removed
            val added = addToRecipient(recipient, item)
            if (added is Result.Failure) {
                val rollback = addToRecipient(sender, item)
                if (rollback is Result.Failure) {
                    return Result.Failure(
                        OnCraftError.EngineError(
                            "Item transfer failed and sender rollback was rejected",
                            rollback.error,
                        ),
                    )
                }
                return added
            }
            Result.Success(Unit)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.Failure(OnCraftError.EngineError("Item transfer failed", error))
        }
    }

    private suspend fun inspectSender(
        sender: PlayerEngine,
        templateId: String,
        quantity: Int,
    ): Result<Unit> = sender.updateActiveOutcome { active ->
        ActiveUpdate.Keep(validateSender(active, templateId, quantity))
    }.flatten()

    private suspend fun inspectRecipient(recipient: PlayerEngine, item: ItemInstance): Result<Unit> =
        recipient.updateActiveOutcome { active ->
            ActiveUpdate.Keep(validateRecipient(active, item))
        }.flatten()

    private suspend fun removeFromSender(
        sender: PlayerEngine,
        templateId: String,
        quantity: Int,
    ): Result<Unit> = sender.updateActiveOutcome { active ->
        when (val validation = validateSender(active, templateId, quantity)) {
            is Result.Failure -> ActiveUpdate.Keep(validation)
            is Result.Success -> ActiveUpdate.Commit(
                active.withInventory(active.inventory.removeByTemplate(templateId, quantity)),
                Result.Success(Unit),
            )
        }
    }.flatten()

    private suspend fun addToRecipient(recipient: PlayerEngine, item: ItemInstance): Result<Unit> =
        recipient.updateActiveOutcome { active ->
            when (val validation = validateRecipient(active, item)) {
                is Result.Failure -> ActiveUpdate.Keep(validation)
                is Result.Success -> ActiveUpdate.Commit(
                    active.withInventory(active.inventory.add(item)),
                    Result.Success(Unit),
                )
            }
        }.flatten()

    private fun validateSender(
        active: PlayerState.Active,
        templateId: String,
        quantity: Int,
    ): Result<Unit> {
        val available = active.inventory.available()
            .filter { it.templateId == templateId }
            .sumOf { it.count.toLong() }
        if (available < quantity.toLong()) {
            return Result.Failure(
                OnCraftError.InsufficientItems("Need $quantity of $templateId, have $available"),
            )
        }
        return Result.Success(Unit)
    }

    private fun validateRecipient(active: PlayerState.Active, item: ItemInstance): Result<Unit> {
        val compatible = active.inventory.available().firstOrNull { it.canStackWith(item) } ?: return Result.Success(Unit)
        if (compatible.count.toLong() + item.count.toLong() > Int.MAX_VALUE) {
            return Result.Failure(
                OnCraftError.ItemStackOverflow("Recipient stack overflows for ${item.templateId}"),
            )
        }
        return Result.Success(Unit)
    }

    private fun Result<Result<Unit>>.flatten(): Result<Unit> = when (this) {
        is Result.Success -> value
        is Result.Failure -> this
    }
}
