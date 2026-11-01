package org.oncraft.multiplayer.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import kotlin.test.Test
import kotlin.test.assertEquals

class MultiplayerStateSerializationTest {

    private val objectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    @Test
    fun `Single round-trip`() {
        val state = MultiplayerState.Single(
            players = listOf(
                PlayerRef("p1", "Alice", isHost = true)
            ),
            localPlayerId = "p1"
        )

        val json = objectMapper.writeValueAsString(state)
        val restored = objectMapper.readValue(json, MultiplayerState::class.java)

        assertEquals(MultiplayerState.Single::class, restored::class)
        val single = restored as MultiplayerState.Single
        assertEquals(1, single.players.size)
        assertEquals("p1", single.players[0].id)
        assertEquals("Alice", single.players[0].name)
        assertEquals("p1", single.localPlayerId)
    }

    @Test
    fun `TurnBased round-trip с turnOrder`() {
        val state = MultiplayerState.TurnBased(
            players = listOf(
                PlayerRef("p1", "Alice", isHost = true),
                PlayerRef("p2", "Bob")
            ),
            localPlayerId = "p1",
            currentTurnPlayerId = "p2",
            turnNumber = 3,
            turnOrder = listOf("p1", "p2", "p1")
        )

        val json = objectMapper.writeValueAsString(state)
        val restored = objectMapper.readValue(json, MultiplayerState::class.java)

        assertEquals(MultiplayerState.TurnBased::class, restored::class)
        val tb = restored as MultiplayerState.TurnBased
        assertEquals(2, tb.players.size)
        assertEquals("p2", tb.currentTurnPlayerId)
        assertEquals(3, tb.turnNumber)
        assertEquals(listOf("p1", "p2", "p1"), tb.turnOrder)
    }

    @Test
    fun `Bg3 round-trip с initiative`() {
        val state = MultiplayerState.Bg3(
            players = listOf(
                PlayerRef("p1", "Alice", isMaster = true),
                PlayerRef("p2", "Bob"),
                PlayerRef("p3", "Charlie")
            ),
            localPlayerId = "p2",
            initiative = listOf(
                InitiativeEntry("p1", 18, 1),
                InitiativeEntry("p2", 14, 2),
                InitiativeEntry("p3", 11, 3)
            ),
            currentInitiativeIndex = 0,
            paused = false,
            roundNumber = 2
        )

        val json = objectMapper.writeValueAsString(state)
        val restored = objectMapper.readValue(json, MultiplayerState::class.java)

        assertEquals(MultiplayerState.Bg3::class, restored::class)
        val bg3 = restored as MultiplayerState.Bg3
        assertEquals(3, bg3.players.size)
        assertEquals("p2", bg3.localPlayerId)
        assertEquals(3, bg3.initiative.size)
        assertEquals(18, bg3.initiative[0].roll)
        assertEquals(0, bg3.currentInitiativeIndex)
        assertEquals(false, bg3.paused)
        assertEquals(2, bg3.roundNumber)
    }

    @Test
    fun `Async round-trip с waitingForPlayers`() {
        val state = MultiplayerState.Async(
            players = listOf(
                PlayerRef("p1", "Alice", isHost = true),
                PlayerRef("p2", "Bob")
            ),
            localPlayerId = "p1",
            waitingForPlayerIds = listOf("p2"),
            submittedPlayerIds = listOf("p1"),
            turnNumber = 5
        )

        val json = objectMapper.writeValueAsString(state)
        val restored = objectMapper.readValue(json, MultiplayerState::class.java)

        assertEquals(MultiplayerState.Async::class, restored::class)
        val async = restored as MultiplayerState.Async
        assertEquals(2, async.players.size)
        assertEquals("p1", async.localPlayerId)
        assertEquals(listOf("p2"), async.waitingForPlayerIds)
        assertEquals(listOf("p1"), async.submittedPlayerIds)
        assertEquals(5, async.turnNumber)
    }
}
