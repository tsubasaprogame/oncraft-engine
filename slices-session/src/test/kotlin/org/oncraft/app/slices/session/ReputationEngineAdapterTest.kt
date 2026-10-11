package org.oncraft.app.slices.session

import kotlinx.coroutines.runBlocking
import org.oncraft.core.errors.Result
import org.oncraft.app.dialogue.PlayerDialogueActionApplier
import org.oncraft.dialogue.model.DialogueAction
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.model.DialogueCompletedEvent
import org.oncraft.event.model.EventListener
import org.oncraft.event.model.ReputationChangedEvent
import org.oncraft.mission.engine.MissionEngine
import org.oncraft.mission.model.MissionRegistry
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.reputation.engine.ReputationEngine
import org.oncraft.reputation.model.ReputationDelta
import org.oncraft.reputation.model.ReputationRule
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.InstanceLocation
import org.oncraft.world.model.PersistentInstance
import kotlin.test.Test
import kotlin.test.assertEquals

class ReputationEngineAdapterTest {
    @Test
    fun `dialogue event is processed once and emits reputation changed event`() = runBlocking {
        val bus = InMemoryEventBus()
        val player = PlayerEngine("player-1", playerState())
        val engine = ReputationEngine().apply {
            register(object : ReputationRule {
                override val id = "dialogue"
                override fun appliesTo(event: org.oncraft.event.model.GameEvent) = event is DialogueCompletedEvent
                override fun computeDelta(
                    event: org.oncraft.event.model.GameEvent,
                    context: org.oncraft.reputation.model.ReputationContext,
                ) = ReputationDelta(mapOf("traders" to 7), "dialogue_reward")
            })
        }
        val seen = mutableListOf<ReputationChangedEvent>()
        bus.subscribe(EventListener { if (it is ReputationChangedEvent) seen += it })
        bus.subscribe(ReputationEngineAdapter(engine, player, InstanceRegistry(), bus))
        val event = DialogueCompletedEvent("dialogue-1", 1L, "player-1", "npc-1", "greeting")

        bus.publish(event)
        bus.publish(event)

        assertEquals(7, player.reputation("traders"))
        assertEquals(1, seen.size)
        assertEquals("player-1", seen.single().actorId)
        assertEquals("traders", seen.single().targetId)
        assertEquals("dialogue_reward", seen.single().reason)
    }

    @Test
    fun `dialogue add reputation updates matching npc relation`() = runBlocking {
        val bus = InMemoryEventBus()
        val player = PlayerEngine("player-1", playerState(), bus)
        val instances = InstanceRegistry().apply {
            add(PersistentInstance("npc-1", "trader", location = InstanceLocation.InSystem("sol"), factionId = "traders"))
        }
        bus.subscribe(ReputationEngineAdapter(ReputationEngine(), player, instances, bus))
        val applier = PlayerDialogueActionApplier(player, MissionEngine(MissionRegistry()))

        applier.apply(DialogueAction.AddReputation("traders", 5))

        assertEquals(5, instances.byId("npc-1")!!.relationFor("player-1").reputation)
    }

    @Test
    fun `player faction reputation change updates matching npc relation`() = runBlocking {
        val bus = InMemoryEventBus()
        val player = PlayerEngine("player-1", playerState(), bus)
        val instances = InstanceRegistry().apply {
            add(PersistentInstance("npc-1", "trader", location = InstanceLocation.InSystem("sol"), factionId = "traders"))
        }
        bus.subscribe(ReputationEngineAdapter(ReputationEngine(), player, instances, bus))

        player.addReputation("traders", 5)

        assertEquals(5, instances.byId("npc-1")!!.relationFor("player-1").reputation)
    }

    private fun playerState() = PlayerState.Active(
        playerId = "player-1",
        name = "Player",
        credits = 0,
    )
}
