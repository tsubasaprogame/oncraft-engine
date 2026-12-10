package org.oncraft.app.slices.session

import org.oncraft.core.errors.Result
import org.oncraft.event.model.EventBus
import org.oncraft.event.model.EventFactory
import org.oncraft.event.model.ModuleDestroyedEvent
import org.oncraft.event.model.ModulesWorn
import org.oncraft.player.engine.PlayerEngineAPI
import org.oncraft.player.model.PlayerState
import org.oncraft.replay.log.CommandLog
import org.oncraft.replay.log.CommandPayload
import org.oncraft.replay.model.CommandKind

class ModuleWearApplier(
    private val playerEngine: PlayerEngineAPI,
    private val eventBus: EventBus,
    private val commandLog: CommandLog,
) {
    private data class WearTarget(
        val slotIndex: Int,
        val instanceId: String,
        val templateId: String,
        val before: Int,
    )

    suspend fun apply(event: ModulesWorn) {
        val player = (playerEngine.current() as? Result.Success)
            ?.value as? PlayerState.Active ?: return
        val ship = player.activeShip ?: return
        if (ship.id != event.shipId || event.wearPerModule <= 0) return

        val requestedSlots = event.slotIndexes.toSet()
        val targets = ship.slots
            .filter { it.index in requestedSlots }
            .sortedBy { it.index }
            .mapNotNull { slot ->
                val instanceId = slot.moduleInstanceId ?: return@mapNotNull null
                val item = player.inventory.find(instanceId) ?: return@mapNotNull null
                val before = item.durability ?: return@mapNotNull null
                if (before <= 0) return@mapNotNull null
                WearTarget(slot.index, instanceId, item.templateId, before)
            }
        if (targets.isEmpty()) return

        val updated = targets.fold(player.inventory) { inventory, target ->
            inventory.wear(target.instanceId, event.wearPerModule)
        }
        val restored = playerEngine.restore(
            player.copy(inventory = updated, version = player.version + 1),
            event.tick,
        )
        if (restored !is Result.Success) return

        targets.forEach { target ->
            val after = updated.find(target.instanceId)?.durability ?: return@forEach
            if (target.before > 0 && after == 0) {
                val destroyed = ModuleDestroyedEvent(
                    eventId = EventFactory.nextId(),
                    timestampMs = EventFactory.at(event.tick),
                    shipId = ship.id,
                    moduleId = target.templateId,
                    slotIndex = target.slotIndex,
                    tick = event.tick,
                )
                eventBus.publish(destroyed)
                commandLog.append(
                    tick = event.tick,
                    playerId = player.playerId,
                    kind = CommandKind.MODULE_DESTROYED,
                    payload = CommandPayload.encode(destroyed),
                )
            }
        }
    }
}
