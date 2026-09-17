package org.oncraft.player.model

import org.oncraft.core.util.JsonUtil
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class PlayerStateSerializationTest {

    @Test
    fun `round-trip with empty inventory and reputation`() {
        val original = PlayerState.Active(
            playerId = "test_player",
            name = "Ranger",
            credits = 1000L,
            inventory = emptyMap(),
            reputation = emptyMap(),
            shipId = "starter_ship",
            version = 0L
        )
        val json = JsonUtil.toJson(original)
        println("JSON: $json")

        val restored = JsonUtil.fromJson<PlayerState>(json)

        assertEquals(original, restored)
        assertEquals("test_player", restored.playerId)
        assertEquals("Ranger", restored.name)
        assertEquals(1000L, restored.credits)
        assertEquals(emptyMap<String, Int>(), restored.inventory)
        assertEquals(emptyMap<String, Int>(), restored.reputation)
        assertEquals("starter_ship", restored.shipId)
        assertEquals(0L, restored.version)
    }

    @Test
    fun `round-trip with filled inventory`() {
        val original = PlayerState.Active(
            playerId = "test_player",
            name = "Trader",
            credits = 5000L,
            inventory = mapOf("iron" to 10, "gold" to 3),
            reputation = emptyMap(),
            shipId = "freighter",
            version = 1L
        )
        val json = JsonUtil.toJson(original)
        println("JSON: $json")

        val restored = JsonUtil.fromJson<PlayerState>(json)

        assertEquals(original, restored)
        assertEquals(mapOf("iron" to 10, "gold" to 3), restored.inventory)
    }

    @Test
    fun `round-trip with version 42`() {
        val original = PlayerState.Active(
            playerId = "test_player",
            name = "Veteran",
            credits = 99999L,
            inventory = mapOf("fuel_cell" to 5),
            reputation = mapOf("pirates" to -10, "alliance" to 25),
            shipId = "interceptor",
            version = 42L
        )
        val json = JsonUtil.toJson(original)
        println("JSON: $json")

        val restored = JsonUtil.fromJson<PlayerState>(json)

        assertEquals(original, restored)
        assertEquals(42L, restored.version)
        assertEquals(mapOf("pirates" to -10, "alliance" to 25), restored.reputation)
    }
}
