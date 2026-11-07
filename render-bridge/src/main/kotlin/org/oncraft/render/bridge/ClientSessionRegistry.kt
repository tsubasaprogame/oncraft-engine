package org.oncraft.render.bridge

import kotlinx.coroutines.runBlocking
import org.oncraft.inventory.model.Inventory
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderInteraction
import org.oncraft.render.api.RenderInventoryItem
import org.oncraft.render.api.RenderPlayer
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.session.api.FlightSession

/**
 * Owns independent player profiles for simultaneously connected render clients.
 * The first client retains the legacy world-control session; later clients may only trade.
 */
class ClientSessionRegistry(
    private val rootPlayer: PlayerEngine,
    private val rootGate: CommandGate,
    private val connectedPlayers: ConnectedPlayerRegistry,
    private val rootInteraction: InteractionBoundary? = null,
) {
    private class SecondarySession(
        val player: PlayerEngine,
        val gate: CommandGate,
        var interaction: RenderInteraction,
    )

    private val lock = Any()
    private val secondarySessions = LinkedHashMap<Long, SecondarySession>()
    private var rootClientId: Long? = null
    private var rootAssigned = false
    private var cachedRootInteraction: RenderInteraction? = null

    fun connect(clientId: Long) {
        synchronized(lock) {
            if (!rootAssigned) {
                rootAssigned = true
                rootClientId = clientId
                connectedPlayers.register(rootPlayer)
                if (rootInteraction == null) {
                    cachedRootInteraction = runBlocking { project(rootPlayer) }
                }
                return
            }
            val playerId = "player-$clientId"
            val player = PlayerEngine(
                playerId,
                PlayerState.Active(
                    playerId = playerId,
                    name = "Пилот $clientId",
                    inventory = Inventory.EMPTY,
                ),
            )
            connectedPlayers.register(player)
            val gate = CommandGate(
                itemTransferBoundary = ItemTransferBoundary(player, players = connectedPlayers),
                allowedKinds = setOf(RenderCommandKind.TRANSFER_ITEM),
            )
            secondarySessions[clientId] = SecondarySession(
                player = player,
                gate = gate,
                interaction = runBlocking { project(player) },
            )
        }
    }

    fun disconnect(clientId: Long) {
        synchronized(lock) {
            if (rootClientId == clientId) {
                rootClientId = null
                connectedPlayers.unregister(rootPlayer.playerId)
            } else {
                secondarySessions.remove(clientId)?.let { connectedPlayers.unregister(it.player.playerId) }
            }
            if (rootClientId == null && secondarySessions.isEmpty()) {
                rootAssigned = false
                cachedRootInteraction = null
            }
        }
    }

    fun submit(clientId: Long, command: RenderCommand): CommandAck? {
        val gate = synchronized(lock) {
            if (rootClientId == clientId) rootGate else secondarySessions[clientId]?.gate
        }
        if (gate != null) return gate.submit(command)
        return CommandAck(
            commandId = command.commandId,
            accepted = false,
            code = "CLIENT_NOT_CONNECTED",
            message = "Client session is not connected",
        )
    }

    fun snapshotForClient(snapshot: RenderSnapshot, clientId: Long): RenderSnapshot {
        val interaction = synchronized(lock) {
            when {
                rootClientId == clientId -> rootInteraction?.current() ?: cachedRootInteraction
                else -> secondarySessions[clientId]?.interaction
            }
        }
        return snapshot.copy(interaction = interaction)
    }

    suspend fun drainSecondary(session: FlightSession, server: RenderTcpServer): List<CommandAck> {
        val sessions = synchronized(lock) { secondarySessions.entries.toList() }
        return sessions.flatMap { (clientId, client) ->
            client.gate.drain(session).also { acknowledgements ->
                acknowledgements.forEach { server.sendAck(clientId, it) }
            }
        }
    }

    suspend fun refreshAndPublish(server: RenderTcpServer) {
        val rootBefore = synchronized(lock) {
            rootClientId?.let { it to (rootInteraction?.current() ?: cachedRootInteraction) }
        }
        if (rootInteraction != null) {
            rootInteraction.refresh()?.let {
                server.sendError(it)
                return
            }
        }
        val rootProjection = rootBefore?.let { rootInteraction?.current() ?: project(rootPlayer) }
        val secondary = synchronized(lock) {
            secondarySessions.entries.map { it.key to it.value.player }
        }
        val refreshedSecondary = secondary.map { (clientId, player) -> clientId to project(player) }
        val changed = mutableListOf<Long>()
        synchronized(lock) {
            if (rootBefore != null && rootProjection != null && rootClientId == rootBefore.first) {
                if (rootBefore.second != rootProjection) changed += rootBefore.first
                if (rootInteraction == null) cachedRootInteraction = rootProjection
            }
            refreshedSecondary.forEach { (clientId, projection) ->
                secondarySessions[clientId]?.let { session ->
                    if (session.interaction != projection) changed += clientId
                    session.interaction = projection
                }
            }
        }
        changed.forEach(server::publish)
    }

    private suspend fun project(player: PlayerEngine): RenderInteraction {
        val active = player.current().getOrThrow() as? PlayerState.Active
            ?: error("Player is not active: ${player.playerId}")
        return RenderInteraction(
            credits = active.credits,
            player = RenderPlayer(
                playerId = active.playerId,
                name = active.name,
                reputation = active.reputation,
            ),
            inventory = active.inventory.available()
                .groupBy { it.templateId }
                .map { (templateId, items) ->
                    RenderInventoryItem(templateId, items.sumOf { it.count })
                }
                .sortedBy { it.templateId },
            tradePartners = connectedPlayers.recipients(exceptPlayerId = active.playerId),
        )
    }
}
