package org.oncraft.world.model

import org.oncraft.faction.model.Faction
import org.oncraft.faction.model.FactionRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReputationResolverTest {
    @Test
    fun `returns empty snapshot when no runtime data is available`() {
        val snapshot = ReputationResolver().snapshotFor(actorId = "npc-1")

        assertEquals("npc-1", snapshot.actorId)
        assertTrue(snapshot.factionReputation.isEmpty())
        assertTrue(snapshot.personalReputation.isEmpty())
    }

    @Test
    fun `returns faction default when relations are empty`() {
        val factions = FactionRegistry().apply {
            register(Faction(id = "rangers", name = "Rangers", startingReputation = 25))
        }

        val snapshot = ReputationResolver(factions).snapshotFor(
            actorId = "npc-1",
            factionId = "rangers",
        )

        assertEquals(mapOf("rangers" to 25), snapshot.factionReputation)
        assertEquals(ReputationSource.CONTENT_DEFAULT, snapshot.factionSourceFor("rangers"))
        assertTrue(snapshot.personalReputation.isEmpty())
    }

    @Test
    fun `marks personal relation sources per key`() {
        val snapshot = ReputationResolver().snapshotFor(
            actorId = "npc-1",
            relations = mapOf("player-1" to NpcRelation("player-1", reputation = -40))
        )

        assertEquals(ReputationSource.PERSONAL_RELATION, snapshot.personalSourceFor("player-1"))
    }

    @Test
    fun `resolver returns hostile fallback -50 for hostile faction`() {
        val factions = FactionRegistry().apply {
            register(Faction(id = "rangers", name = "Rangers", startingReputation = 25, hostileTo = listOf("bandits")))
            register(Faction(id = "bandits", name = "Bandits", startingReputation = -10))
        }

        val snapshot = ReputationResolver(factions).snapshotFor(
            actorId = "npc-1",
            factionId = "rangers",
            factionOpinions = emptyMap(),
        )

        assertEquals(-50, snapshot.factionReputation["bandits"])
    }

    @Test
    fun `resolver returns neutral fallback 0 for neutral faction`() {
        val factions = FactionRegistry().apply {
            register(Faction(id = "rangers", name = "Rangers", startingReputation = 25))
            register(Faction(id = "merchants", name = "Merchants", startingReputation = 10))
        }

        val snapshot = ReputationResolver(factions).snapshotFor(
            actorId = "npc-1",
            factionId = "rangers",
            factionOpinions = emptyMap(),
        )

        assertEquals(0, snapshot.factionReputation["merchants"])
    }

    @Test
    fun `resolver prefers explicit factionOpinions over fallback`() {
        val factions = FactionRegistry().apply {
            register(Faction(id = "rangers", name = "Rangers", startingReputation = 25, hostileTo = listOf("bandits")))
            register(Faction(id = "bandits", name = "Bandits", startingReputation = -10))
        }

        val snapshot = ReputationResolver(factions).snapshotFor(
            actorId = "npc-1",
            factionId = "rangers",
            factionOpinions = mapOf("bandits" to 70),
        )

        // Явное значение > fallback -50
        assertEquals(70, snapshot.factionReputation["bandits"])
    }
}
