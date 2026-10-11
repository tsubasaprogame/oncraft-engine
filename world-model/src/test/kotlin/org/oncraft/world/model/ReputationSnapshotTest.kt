package org.oncraft.world.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertEquals

class ReputationSnapshotTest {
    private val mapper = ObjectMapper().apply {
        registerKotlinModule()
        configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
    }

    @Test
    fun `accepts reputation boundaries`() {
        val snapshot = ReputationSnapshot(
            actorId = "npc-1",
            factionReputation = mapOf("alliance" to -100, "pirates" to 100),
            personalReputation = mapOf("instance-2" to 0)
        )

        assertEquals(-100, snapshot.factionReputation["alliance"])
        assertEquals(100, snapshot.factionReputation["pirates"])
    }

    @Test
    fun `rejects values outside reputation range`() {
        assertThrows<IllegalArgumentException> {
            ReputationSnapshot("npc-1", factionReputation = mapOf("pirates" to 101))
        }
        assertThrows<IllegalArgumentException> {
            ReputationSnapshot("npc-1", personalReputation = mapOf("instance-2" to -101))
        }
    }

    @Test
    fun `round-trip preserves faction and personal reputation`() {
        val original = ReputationSnapshot(
            actorId = "npc-1",
            factionReputation = mapOf("alliance" to 25),
            personalReputation = mapOf("instance-2" to -40)
        )

        val restored = mapper.readValue(mapper.writeValueAsString(original), ReputationSnapshot::class.java)

        assertEquals(original, restored)
    }

    @Test
    fun `missing reputation fields use empty defaults`() {
        val restored = mapper.readValue("""{"actorId":"npc-1"}""", ReputationSnapshot::class.java)

        assertEquals(emptyMap(), restored.factionReputation)
        assertEquals(emptyMap(), restored.personalReputation)
    }

    @Test
    fun `unknown fields are ignored`() {
        val restored = mapper.readValue(
            """{"actorId":"npc-1","unknown":"ignored"}""",
            ReputationSnapshot::class.java
        )

        assertEquals("npc-1", restored.actorId)
    }
}
