package org.oncraft.world.model

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import org.oncraft.entity.model.Coordinates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PersistentInstanceSerializationTest {
    @Test
    fun `relations round trip with generic target id`() {
        val instance = PersistentInstance(
            instanceId = "npc-1",
            blueprintId = "trader",
            location = InstanceLocation.InSystem("sol", Coordinates(10, 20)),
            relations = mapOf("npc-2" to NpcRelation(targetId = "npc-2", reputation = -20)),
        )

        val restored: PersistentInstance = jacksonObjectMapper().readValue(
            jacksonObjectMapper().writeValueAsString(instance)
        )

        assertEquals("npc-1", restored.instanceId)
        assertEquals(
            NpcRelation(targetId = "npc-2", reputation = -20),
            restored.relations["npc-2"]
        )
        assertEquals(-20, restored.relationFor("npc-2").reputation)
    }

    @Test
    fun `factionOpinions default empty`() {
        val instance = PersistentInstance(
            instanceId = "npc-1",
            blueprintId = "trader",
            location = InstanceLocation.InSystem("sol", Coordinates(10, 20)),
        )

        assertTrue(instance.factionOpinions.isEmpty())
    }

    @Test
    fun `factionOpinions round trip`() {
        val instance = PersistentInstance(
            instanceId = "npc-1",
            blueprintId = "trader",
            location = InstanceLocation.InSystem("sol", Coordinates(10, 20)),
            factionOpinions = mapOf("rangers" to 30, "bandits" to -40),
        )

        val restored: PersistentInstance = jacksonObjectMapper().readValue(
            jacksonObjectMapper().writeValueAsString(instance)
        )

        assertEquals("npc-1", restored.instanceId)
        assertEquals(30, restored.factionOpinions["rangers"])
        assertEquals(-40, restored.factionOpinions["bandits"])
        assertEquals(2, restored.factionOpinions.size)
    }
}
