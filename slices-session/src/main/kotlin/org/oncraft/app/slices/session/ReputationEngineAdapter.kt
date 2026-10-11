package org.oncraft.app.slices.session

import kotlinx.coroutines.runBlocking
import org.oncraft.event.model.EventBus

import org.oncraft.event.model.EventListener
import org.oncraft.event.model.GameEvent
import org.oncraft.event.model.ReputationChangedEvent
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.reputation.engine.ReputationEngine
import org.oncraft.reputation.model.ReputationContext
import org.oncraft.world.engine.InstanceRegistry

/** Synchronous EventBus bridge from pure reputation rules to persistent state. */
class ReputationEngineAdapter(
    private val engine: ReputationEngine,
    private val playerEngine: PlayerEngine,
    private val instances: InstanceRegistry,
    private val eventBus: EventBus,
    private val currentTick: () -> Long = { 0L },
) : EventListener {
    private val processedEventIds = mutableSetOf<String>()

    override fun onEvent(event: GameEvent) {
        if (!processedEventIds.add(event.eventId)) return
        if (event is ReputationChangedEvent) {
            projectPlayerFactionChange(event)
            return
        }
        val player = runBlocking { playerEngine.current() }
            .let { (it as? org.oncraft.core.errors.Result.Success)?.value as? PlayerState.Active }
            ?: return
        val context = ReputationContext(player.reputation, currentTick(), player.playerId)
        engine.process(event, context).forEach { delta ->
            delta.changes.forEach { (targetId, amount) ->
                if (amount == 0 || targetId == player.playerId) return@forEach
                val npc = instances.byId(targetId)
                if (npc != null) {
                    val oldValue = npc.relationFor(player.playerId).reputation
                    val newValue = oldValue + amount
                    instances.update(npc.adjustReputation(player.playerId, amount))
                    eventBus.publish(
                        ReputationChangedEvent(
                            eventId = org.oncraft.event.model.EventFactory.nextId(),
                            timestampMs = org.oncraft.event.model.EventFactory.now(),
                            actorId = player.playerId,
                            targetId = targetId,
                            oldValue = oldValue,
                            newValue = newValue,
                            delta = amount,
                            reason = delta.reason,
                        )
                    )
                } else {
                    runBlocking { playerEngine.addReputationWithReason(targetId, amount, delta.reason) }
                }
            }
        }
    }

    private fun projectPlayerFactionChange(event: ReputationChangedEvent) {
        if (event.actorId != playerEngine.playerId || event.actorId == event.targetId) return
        if (instances.byId(event.targetId) != null) return
        instances.byFaction(event.targetId).forEach { npc ->
            instances.update(npc.adjustReputation(event.actorId, event.delta))
        }
    }
}
