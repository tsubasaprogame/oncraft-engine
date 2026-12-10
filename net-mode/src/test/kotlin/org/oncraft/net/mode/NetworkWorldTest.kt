package org.oncraft.net.mode

import org.junit.jupiter.api.Test
import org.oncraft.net.NetChecksum
import org.oncraft.net.NetCommand
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NetworkWorldTest {

    @Test
    fun `same script and different join order produce identical snapshot bytes`() {
        val forward = runWorld(listOf("player-1", "player-2"), ticks = 40)
        Thread.sleep(5)
        val reversed = runWorld(listOf("player-2", "player-1"), ticks = 40)

        assertEquals(forward.checksum, reversed.checksum)
        assertEquals(forward.state, reversed.state)
        assertContentEquals(
            forward.state.toByteArray(Charsets.UTF_8),
            reversed.state.toByteArray(Charsets.UTF_8),
        )
    }

    @Test
    fun `player order is stable and sorted by id`() {
        val world = NetworkWorld()
        listOf("zeta", "alpha", "mid").forEach { world.addPlayer(it).getOrThrow() }

        assertEquals(listOf("alpha", "mid", "zeta"), world.snapshot().players.map { it.playerId })
        assertEquals(listOf("alpha", "mid", "zeta"), world.playerIds)
    }

    @Test
    fun `snapshot carries both world and state checksums`() {
        val world = NetworkWorld()
        world.addPlayer("player-1").getOrThrow()
        world.applyCommands("player-1", listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
        world.step().getOrThrow()

        val snapshot = world.snapshot()
        assertEquals(1L, snapshot.tick)
        assertTrue(snapshot.checksum.matches(Regex("[0-9a-f]{64}")))
        assertEquals(NetChecksum.of(snapshot.state), snapshot.stateChecksum)
        assertTrue(snapshot.state.contains("\"checksum\":\"${snapshot.checksum}\""))
        assertTrue(snapshot.state.contains("\"tick\":1"))
    }

    @Test
    fun `state evolves deterministically and tick advances by one per step`() {
        val world = NetworkWorld()
        world.addPlayer("player-1").getOrThrow()
        val initial = world.snapshot()

        world.applyCommands("player-1", listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
        assertEquals(1L, world.step().getOrThrow())
        val moving = world.snapshot()
        assertEquals(1L, moving.tick)
        assertTrue(moving.players.single().x > initial.players.single().x)
        assertTrue(moving.players.single().vx > 0.0)

        world.step().getOrThrow()
        assertEquals(2L, world.snapshot().tick)
    }

    @Test
    fun `world accepts one to eight players and rejects overflow`() {
        val world = NetworkWorld()
        repeat(8) { index ->
            assertTrue(world.addPlayer("player-${index + 1}").getOrThrow())
        }
        assertFalse(world.addPlayer("player-1").getOrThrow(), "re-adding keeps the player")
        assertEquals(8, world.playerCount)
        assertTrue(
            world.addPlayer("player-9") is org.oncraft.core.errors.Result.Failure,
            "a ninth player must be rejected",
        )
    }

    @Test
    fun `removing a player frees its slot and drops it from snapshots`() {
        val world = NetworkWorld(maxPlayers = 1)
        world.addPlayer("player-1").getOrThrow()
        world.step().getOrThrow()
        assertEquals(1, world.snapshot().players.size)

        assertTrue(world.removePlayer("player-1"))
        assertFalse(world.hasPlayer("player-1"))
        assertEquals(0, world.playerCount)
        assertEquals(0, world.snapshot().players.size)
        assertFalse(world.removePlayer("player-1"), "removing twice is a no-op")

        assertTrue(world.addPlayer("player-2").getOrThrow(), "the freed slot must be reusable")
        assertEquals(listOf("player-2"), world.snapshot().players.map { it.playerId })
    }

    @Test
    fun `invalid commands and unknown players fail without throwing`() {
        val world = NetworkWorld()
        world.addPlayer("player-1").getOrThrow()

        assertTrue(
            world.applyCommands("missing", emptyList()) is org.oncraft.core.errors.Result.Failure,
        )
        assertTrue(
            world.applyCommands(
                "player-1",
                listOf(NetCommand("teleport", mapOf("amount" to "1"))),
            ) is org.oncraft.core.errors.Result.Failure,
        )
        assertTrue(
            world.applyCommands(
                "player-1",
                listOf(NetCommand("thrust", mapOf("amount" to "NaN"))),
            ) is org.oncraft.core.errors.Result.Failure,
        )
    }

    private fun runWorld(players: List<String>, ticks: Int): WorldSnapshot {
        val world = NetworkWorld()
        players.forEach { world.addPlayer(it).getOrThrow() }
        for (tick in 1..ticks) {
            players.forEach { playerId ->
                world.applyCommands(playerId, script(playerId, tick)).getOrThrow()
            }
            world.step().getOrThrow()
        }
        return world.snapshot()
    }

    private fun script(playerId: String, tick: Int): List<NetCommand> {
        val index = playerId.last().digitToInt()
        val phase = (tick + index * 5) % 20
        val commands = mutableListOf(
            NetCommand("thrust", mapOf("amount" to if (phase < 12) "1" else "0.2")),
            NetCommand(
                "turn",
                mapOf("amount" to when ((tick / 4 + index) % 4) {
                    0 -> "1"
                    1 -> "0"
                    2 -> "-0.5"
                    else -> "-1"
                }),
            ),
        )
        if ((tick + index) % 9 == 0) {
            commands += NetCommand("brake", mapOf("amount" to "0.6"))
        }
        return commands
    }
}
