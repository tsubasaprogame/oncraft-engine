package org.oncraft.render.bridge

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.player.engine.ItemTransferService
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderPlayer

/** Authoritative connected-player registry and item-transfer entry point. */
class ItemTransferBoundary(
    private val localPlayer: PlayerEngine,
    private val transfers: ItemTransferService = ItemTransferService(),
    private val players: ConnectedPlayerRegistry = ConnectedPlayerRegistry(),
) {
    fun register(player: PlayerEngine) {
        require(player.playerId != localPlayer.playerId) { "Local player cannot be a transfer recipient" }
        players.register(player)
    }

    fun unregister(playerId: String) {
        players.unregister(playerId)
    }

    suspend fun recipients(): List<RenderPlayer> = players.recipients(exceptPlayerId = localPlayer.playerId)

    suspend fun transfer(command: RenderCommand): Result<Unit> {
        val recipientId = command.targetId!!
        val recipient = players.find(recipientId)
            ?: return Result.Failure(OnCraftError.PlayerNotInGame("Recipient is not connected: $recipientId"))
        return transfers.transfer(
            sender = localPlayer,
            recipient = recipient,
            templateId = command.choiceId!!,
            quantity = command.quantity!!,
        )
    }
}
