package org.oncraft.net.mode

import org.junit.jupiter.api.Test
import org.oncraft.core.errors.Result
import org.oncraft.net.NetCommand
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class NetworkWorldStateTest {

    @Test
    fun `state round-trip preserves players controls and order`() {
        val world = NetworkWorld()
        world.addPlayer("zeta").getOrThrow()
        world.addPlayer("alpha").getOrThrow()
        world.step().getOrThrow()
        world.applyCommands("zeta", commands(thrust = "1", turn = "-0.5", brake = "0.25")).getOrThrow()
        world.applyCommands("alpha", commands(thrust = "-0.75", turn = "1")).getOrThrow()

        val state = world.snapshotState()
        assertEquals(1L, state.tick)
        assertEquals(listOf("alpha", "zeta"), state.players.map { it.playerId })
        assertEquals(0.25, state.players.first { it.playerId == "zeta" }.brake)

        val restored = NetworkWorld()
        restored.restore(state).getOrThrow()
        assertEquals(state, restored.snapshotState())
        assertEquals(world.snapshot().state, restored.snapshot().state)

        assertEquals(world.step(), restored.step())
        assertEquals(world.snapshotState(), restored.snapshotState())
        assertEquals(world.snapshot().state, restored.snapshot().state)
    }

    @Test
    fun `restored world continues exactly like the source`() {
        val source = NetworkWorld()
        source.addPlayer("player-1").getOrThrow()
        source.addPlayer("player-2").getOrThrow()
        repeat(10) { tick ->
            source.applyCommands("player-1", commands(thrust = "1", turn = turnFor(tick))).getOrThrow()
            source.applyCommands("player-2", commands(thrust = "0.4", brake = "0.1")).getOrThrow()
            source.step().getOrThrow()
        }

        val restored = NetworkWorld()
        restored.restore(source.snapshotState()).getOrThrow()

        repeat(15) { tick ->
            source.applyCommands("player-1", commands(thrust = "0.8", turn = turnFor(tick + 10))).getOrThrow()
            source.applyCommands("player-2", commands(turn = "-1", brake = "0.2")).getOrThrow()
            restored.applyCommands("player-1", commands(thrust = "0.8", turn = turnFor(tick + 10))).getOrThrow()
            restored.applyCommands("player-2", commands(turn = "-1", brake = "0.2")).getOrThrow()
            assertEquals(source.step(), restored.step())
        }

        assertEquals(source.snapshotState(), restored.snapshotState())
        assertEquals(source.snapshot().state, restored.snapshot().state)
    }

    @Test
    fun `wire snapshot state parses clears controls and re-exports identically`() {
        val world = NetworkWorld()
        world.addPlayer("player-1").getOrThrow()
        repeat(25) { tick ->
            world.applyCommands("player-1", commands(thrust = "1", turn = turnFor(tick))).getOrThrow()
            world.step().getOrThrow()
        }
        val snapshot = world.snapshot()

        val parsed = NetworkWorldState.fromSnapshot(snapshot).getOrThrow()
        assertEquals(snapshot.tick, parsed.tick)
        assertTrue(parsed.players.all { it.thrust == 0.0 && it.turn == 0.0 && it.brake == 0.0 })
        assertEquals(snapshot.state, parsed.toSnapshot().getOrThrow().state)

        val restored = NetworkWorld()
        restored.restore(parsed).getOrThrow()
        assertEquals(snapshot.state, restored.snapshot().state)
    }

    @Test
    fun `parse rejects malformed and incomplete state`() {
        assertFailure(NetworkWorldState.parse(""))
        assertFailure(NetworkWorldState.parse("{"))
        assertFailure(NetworkWorldState.parse("[]"))
        assertFailure(NetworkWorldState.parse("""{"players":[]}"""))
        assertFailure(NetworkWorldState.parse("""{"tick":1}"""))
        assertFailure(NetworkWorldState.parse("""{"tick":-1,"players":[]}"""))
        assertFailure(NetworkWorldState.parse("""{"tick":1.5,"players":[]}"""))
        assertFailure(
            NetworkWorldState.parse(
                """{"tick":1,"players":[{"id":"p1","y":0,"vx":0,"vy":0,"heading":0}]}""",
            ),
        )
        assertFailure(
            NetworkWorldState.parse(
                """{"tick":1,"players":[{"id":"p1","x":0,"y":0,"vx":0,"vy":0}]}""",
            ),
        )
    }

    @Test
    fun `parse rejects duplicate and unsorted players`() {
        val duplicate = """
            {"tick":1,"players":[
              {"id":"p1","x":0,"y":0,"vx":0,"vy":0,"heading":0},
              {"id":"p1","x":1,"y":0,"vx":0,"vy":0,"heading":0}
            ]}
        """.trimIndent()
        assertFailure(NetworkWorldState.parse(duplicate))

        val unsorted = """
            {"tick":1,"players":[
              {"id":"zeta","x":0,"y":0,"vx":0,"vy":0,"heading":0},
              {"id":"alpha","x":1,"y":0,"vx":0,"vy":0,"heading":0}
            ]}
        """.trimIndent()
        assertFailure(NetworkWorldState.parse(unsorted))
    }

    @Test
    fun `parse rejects non-finite and out-of-range values`() {
        assertFailure(
            NetworkWorldState.parse(
                """{"tick":1,"players":[{"id":"p1","x":NaN,"y":0,"vx":0,"vy":0,"heading":0}]}""",
            ),
        )
        assertFailure(
            NetworkWorldState.parse(
                """{"tick":1,"players":[{"id":"p1","x":0,"y":0,"vx":0,"vy":0,"heading":3.141592653589793}]}""",
            ),
        )
        assertFailure(
            NetworkWorldState.parse(
                """{"tick":1,"players":[{"id":"p1","x":0,"y":0,"vx":0,"vy":0,"heading":0,"thrust":2}]}""",
            ),
        )
        assertFailure(
            NetworkWorldState.parse(
                """{"tick":1,"players":[{"id":"p1","x":0,"y":0,"vx":0,"vy":0,"heading":0,"brake":-1}]}""",
            ),
        )
        assertFailure(
            NetworkWorldState.parse(
                """{"tick":1,"players":[{"id":"bad id","x":0,"y":0,"vx":0,"vy":0,"heading":0}]}""",
            ),
        )
    }

    @Test
    fun `restore rejects invalid state without mutating the world`() {
        val world = NetworkWorld()
        world.addPlayer("player-1").getOrThrow()
        world.applyCommands("player-1", commands(thrust = "1")).getOrThrow()
        world.step().getOrThrow()
        val before = world.snapshotState()

        val duplicate = NetworkWorldState(
            tick = 5L,
            players = listOf(player("p1"), player("p1", x = 1.0)),
        )
        assertFailure(world.restore(duplicate))
        assertFailure(world.restore(NetworkWorldState(-1L, emptyList())))
        assertFailure(
            world.restore(
                NetworkWorldState(1L, listOf(player("p1", x = Double.NaN))),
            ),
        )
        assertEquals(before, world.snapshotState())
    }

    @Test
    fun `restore enforces the world player bound`() {
        val world = NetworkWorld(maxPlayers = 1)
        world.addPlayer("p1").getOrThrow()
        val twoPlayers = NetworkWorldState(
            tick = 0L,
            players = listOf(player("p1"), player("p2")),
        )
        assertFailure(world.restore(twoPlayers))
        assertEquals(listOf("p1"), world.playerIds)
    }

    @Test
    fun `fromSnapshot rejects tick and player header mismatches`() {
        val world = NetworkWorld()
        world.addPlayer("p1").getOrThrow()
        val snapshot = world.snapshot()

        assertFailure(
            NetworkWorldState.fromSnapshot(snapshot.copy(tick = snapshot.tick + 1)),
        )
        assertFailure(
            NetworkWorldState.fromSnapshot(
                snapshot.copy(players = emptyList()),
            ),
        )
        assertFailure(
            NetworkWorldState.fromSnapshot(
                snapshot.copy(state = """{"tick":${snapshot.tick},"players":[]}"""),
            ),
        )
    }

    @Test
    fun `toSnapshot is canonical and validates state`() {
        val state = NetworkWorldState(
            tick = 7L,
            players = listOf(
                player("alpha", x = -0.0000001, heading = -1.5),
                player("beta", x = 1.23456789, y = -2.0, vx = 0.5, vy = -0.25, heading = 2.5),
            ),
        )
        val snapshot = state.toSnapshot().getOrThrow()
        assertEquals(7L, snapshot.tick)
        assertEquals(listOf("alpha", "beta"), snapshot.players.map { it.playerId })
        assertEquals(snapshot.state, NetworkWorldState.parse(snapshot.state).getOrThrow()
            .toSnapshot().getOrThrow().state)
        assertFailure(NetworkWorldState(-1L, emptyList()).toSnapshot())
    }

    private fun assertFailure(result: Result<*>) {
        assertIs<Result.Failure>(result)
    }

    private fun player(
        id: String,
        x: Double = 0.0,
        y: Double = 0.0,
        vx: Double = 0.0,
        vy: Double = 0.0,
        heading: Double = 0.0,
        thrust: Double = 0.0,
        turn: Double = 0.0,
        brake: Double = 0.0,
    ) = PlayerWorldState(id, x, y, vx, vy, heading, thrust, turn, brake)

    private fun commands(
        thrust: String? = null,
        turn: String? = null,
        brake: String? = null,
    ): List<NetCommand> = buildList {
        thrust?.let { add(NetCommand("thrust", mapOf("amount" to it))) }
        turn?.let { add(NetCommand("turn", mapOf("amount" to it))) }
        brake?.let { add(NetCommand("brake", mapOf("amount" to it))) }
    }

    private fun turnFor(tick: Int): String = when (tick % 5) {
        0 -> "0.0"
        1 -> "0.5"
        2 -> "1.0"
        3 -> "-0.5"
        else -> "-1.0"
    }
}
