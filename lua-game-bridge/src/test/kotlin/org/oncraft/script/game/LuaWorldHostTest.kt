package org.oncraft.script.game

import org.junit.jupiter.api.Test
import org.oncraft.script.lua.ScriptCommand
import org.oncraft.script.lua.ScriptValue
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuaWorldHostTest {

    @Test
    fun `snapshot is sorted deterministic and exposes exactly the documented fields`() {
        val world = worldOf("zeta", "alpha", "mid")
        val host = LuaWorldHost(world, "alpha")

        val first = host.snapshot()
        val second = host.snapshot()

        assertEquals(first, second)
        assertEquals(listOf("players", "tick"), first.keys.toList())
        assertEquals(ScriptValue.Integer(0L), first["tick"])

        val players = (first["players"] as ScriptValue.ListValue).values
        assertEquals(
            listOf("alpha", "mid", "zeta"),
            players.map { row ->
                ((row as ScriptValue.MapValue).values.getValue("id") as ScriptValue.Text).value
            },
        )
        val firstRow = (players.first() as ScriptValue.MapValue).values
        assertEquals(
            listOf("heading", "id", "vx", "vy", "x", "y"),
            firstRow.keys.toList(),
        )
        assertEquals(ScriptValue.Decimal(0.0), firstRow.getValue("x"))
        assertEquals(ScriptValue.Decimal(0.0), firstRow.getValue("heading"))
    }

    @Test
    fun `host snapshot reflects the world tick and positions`() {
        val world = worldOf("player-1")
        world.applyCommands(
            "player-1",
            listOf(org.oncraft.net.NetCommand("thrust", mapOf("amount" to "1"))),
        ).getOrThrow()
        world.step().getOrThrow()

        val host = LuaWorldHost(world, "player-1")
        val snapshot = host.snapshot()
        val row = ((snapshot["players"] as ScriptValue.ListValue).values.single()
            as ScriptValue.MapValue).values

        assertEquals(ScriptValue.Integer(1L), snapshot["tick"])
        assertTrue((row.getValue("x") as ScriptValue.Decimal).value > 0.0)
        assertTrue((row.getValue("vx") as ScriptValue.Decimal).value > 0.0)
    }

    @Test
    fun `script cannot mutate host snapshot or world state`() {
        val world = worldOf("player-1")
        val runner = runnerOf(
            world,
            """
            function think(self)
                local state = host.snapshot()
                state.tick = 999
                state.players[1].x = 999
                state.injected = "escape"
                return {
                    tick = state.tick,
                    x = state.players[1].x,
                    injected = state.injected,
                }
            end
            """.trimIndent(),
        )

        val call = runner.call("player-1").getOrThrow()

        assertEquals(
            ScriptValue.MapValue(
                sortedMapOf(
                    "injected" to ScriptValue.Text("escape"),
                    "tick" to ScriptValue.Integer(999L),
                    "x" to ScriptValue.Integer(999L),
                ),
            ),
            call.value,
        )
        assertEquals(0L, world.tick)
        assertEquals(0.0, world.snapshot().players.single().x)

        runner.step().getOrThrow()
        assertEquals(1L, world.tick)
        assertEquals(0.0, world.snapshot().players.single().x)
    }

    @Test
    fun `host collects commands in submission order and drain clears them`() {
        val host = LuaWorldHost(worldOf("player-1"), "player-1")
        val first = ScriptCommand("thrust", mapOf("amount" to "1"))
        val second = ScriptCommand("turn", mapOf("amount" to "-1"))

        host.submit(first)
        host.submit(second)

        assertEquals(listOf(first, second), host.collected)
        assertEquals(listOf(first, second), host.drain())
        assertTrue(host.collected.isEmpty())
    }
}
