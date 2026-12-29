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

    @Test
    fun `transfer moves complete player state atomically and keeps worlds independent`() {
        val source = NetworkWorld(maxPlayers = 2)
        val target = NetworkWorld(maxPlayers = 2)
        source.addPlayer("player-a").getOrThrow()
        source.addPlayer("player-b").getOrThrow()
        target.addPlayer("player-c").getOrThrow()

        source.applyCommands("player-a", listOf(NetCommand("thrust", mapOf("amount" to "1")), NetCommand("turn", mapOf("amount" to "0.5")))).getOrThrow()
        source.applyCommands("player-b", listOf(NetCommand("thrust", mapOf("amount" to "0.3")), NetCommand("turn", mapOf("amount" to "-1")))).getOrThrow()
        source.step().getOrThrow()
        source.applyCommands("player-a", listOf(NetCommand("thrust", mapOf("amount" to "0.7")), NetCommand("turn", mapOf("amount" to "-0.25")), NetCommand("brake", mapOf("amount" to "0.4")))).getOrThrow()
        source.applyCommands("player-b", listOf(NetCommand("thrust", mapOf("amount" to "0.1")))).getOrThrow()
        // Leave pending controls on both players (no step): transfer must carry A's controls exactly.

        target.step().getOrThrow()
        target.step().getOrThrow()

        val sourceBefore = source.snapshotState()
        val targetBefore = target.snapshotState()
        val aBefore = sourceBefore.players.single { it.playerId == "player-a" }
        val bBefore = sourceBefore.players.single { it.playerId == "player-b" }
        assertTrue(aBefore.thrust != 0.0 || aBefore.turn != 0.0 || aBefore.brake != 0.0)

        val transferred = source.transferPlayerTo(target, "player-a").getOrThrow()
        assertEquals(aBefore, transferred)

        val sourceAfter = source.snapshotState()
        val targetAfter = target.snapshotState()
        assertEquals(sourceBefore.tick, sourceAfter.tick, "source tick must not change")
        assertEquals(targetBefore.tick, targetAfter.tick, "target tick must not change")
        assertEquals(listOf("player-b"), sourceAfter.players.map { it.playerId })
        assertEquals(bBefore, sourceAfter.players.single { it.playerId == "player-b" })
        assertEquals(listOf("player-a", "player-c"), targetAfter.players.map { it.playerId })
        assertEquals(aBefore, targetAfter.players.single { it.playerId == "player-a" })
        assertEquals(targetBefore.players.single { it.playerId == "player-c" }, targetAfter.players.single { it.playerId == "player-c" })

        val targetStep = target.step().getOrThrow()
        assertEquals(targetBefore.tick + 1, targetStep)
        val sourceStep = source.step().getOrThrow()
        assertEquals(sourceBefore.tick + 1, sourceStep)

        val targetMovedA = target.snapshotState().players.single { it.playerId == "player-a" }
        assertTrue(targetMovedA.x != aBefore.x || targetMovedA.y != aBefore.y || targetMovedA.heading != aBefore.heading)
        assertEquals(0.0, targetMovedA.thrust)
        assertEquals(0.0, targetMovedA.turn)
        assertEquals(0.0, targetMovedA.brake)

        val sourceB = source.snapshotState().players.single { it.playerId == "player-b" }
        assertTrue(sourceB.x != bBefore.x || sourceB.y != bBefore.y || sourceB.heading != bBefore.heading)
        assertFalse(source.hasPlayer("player-a"))
    }

    @Test
    fun `transfer rejects invalid cases and leaves both worlds unchanged`() {
        val source = NetworkWorld(maxPlayers = 2)
        val target = NetworkWorld(maxPlayers = 1)
        source.addPlayer("player-a").getOrThrow()
        source.addPlayer("player-b").getOrThrow()
        target.addPlayer("player-a").getOrThrow()

        source.applyCommands("player-a", listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
        val sourceBefore = source.snapshotState()
        val targetBefore = target.snapshotState()

        assertTrue(source.transferPlayerTo(source, "player-a") is org.oncraft.core.errors.Result.Failure)
        assertTrue(source.transferPlayerTo(target, "missing") is org.oncraft.core.errors.Result.Failure)
        assertTrue(source.transferPlayerTo(target, "player-a") is org.oncraft.core.errors.Result.Failure)

        target.removePlayer("player-a")
        target.addPlayer("player-c").getOrThrow()
        val targetFullBefore = target.snapshotState()
        assertTrue(source.transferPlayerTo(target, "player-a") is org.oncraft.core.errors.Result.Failure)

        assertEquals(sourceBefore, source.snapshotState())
        assertEquals(targetFullBefore, target.snapshotState())
        assertTrue(source.hasPlayer("player-a"))
        assertTrue(source.hasPlayer("player-b"))
        assertTrue(target.hasPlayer("player-c"))
        assertFalse(target.hasPlayer("player-a"))
    }

    @Test
    fun `applyCommands is all-or-nothing for mixed valid and invalid amount`() {
        val world = NetworkWorld()
        world.addPlayer("player-1").getOrThrow()
        val before = world.snapshotState()

        val result = world.applyCommands(
            "player-1",
            listOf(
                NetCommand("thrust", mapOf("amount" to "1")),
                NetCommand("turn", mapOf("amount" to "0.5")),
                NetCommand("brake", mapOf("amount" to "wat")),
            ),
        )

        assertTrue(result is org.oncraft.core.errors.Result.Failure)
        assertEquals(before, world.snapshotState())
        world.step().getOrThrow()
        val afterStep = world.snapshotState().players.single()
        assertEquals(0.0, afterStep.x)
        assertEquals(0.0, afterStep.y)
        assertEquals(0.0, afterStep.vx)
        assertEquals(0.0, afterStep.vy)
        assertEquals(0.0, afterStep.heading)
    }

    @Test
    fun `applyCommands is all-or-nothing for unsupported command after valid prefix`() {
        val world = NetworkWorld()
        world.addPlayer("player-1").getOrThrow()
        val before = world.snapshotState()

        val result = world.applyCommands(
            "player-1",
            listOf(
                NetCommand("thrust", mapOf("amount" to "1")),
                NetCommand("warp", mapOf("amount" to "1")),
            ),
        )

        assertTrue(result is org.oncraft.core.errors.Result.Failure)
        assertEquals(before, world.snapshotState())
    }

    @Test
    fun `failed frame preserves prior valid controls and duplicate semantics remain last-wins`() {
        val world = NetworkWorld()
        world.addPlayer("player-1").getOrThrow()

        world.applyCommands(
            "player-1",
            listOf(
                NetCommand("thrust", mapOf("amount" to "0.2")),
                NetCommand("thrust", mapOf("amount" to "0.8")), // last wins
                NetCommand("turn", mapOf("amount" to "0.25")),
            ),
        ).getOrThrow()
        val afterValid = world.snapshotState()
        assertEquals(0.8, afterValid.players.single().thrust)
        assertEquals(0.25, afterValid.players.single().turn)
        assertTrue(world.applyCommands("unknown-player", listOf(NetCommand("thrust"))) is org.oncraft.core.errors.Result.Failure)
        assertEquals(afterValid, world.snapshotState())

        val failed = world.applyCommands(
            "player-1",
            listOf(
                NetCommand("turn", mapOf("amount" to "-1")),
                NetCommand("thrust", mapOf("amount" to "NaN")),
            ),
        )
        assertTrue(failed is org.oncraft.core.errors.Result.Failure)
        assertEquals(afterValid, world.snapshotState(), "failed frame must not replace prior valid controls")

        // Empty frame is a no-op (does not clear pending controls).
        world.applyCommands("player-1", emptyList()).getOrThrow()
        assertEquals(afterValid, world.snapshotState())

        world.step().getOrThrow()
        val stepped = world.snapshotState().players.single()
        assertTrue(stepped.x > 0.0, "prior thrust control should still apply")
        assertTrue(stepped.heading > 0.0, "prior turn control should still apply")
        assertEquals(0.0, stepped.thrust)
        assertEquals(0.0, stepped.turn)
        assertEquals(0.0, stepped.brake)
    }
}
