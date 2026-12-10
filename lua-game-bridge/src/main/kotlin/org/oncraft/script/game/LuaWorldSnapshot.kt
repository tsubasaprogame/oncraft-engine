package org.oncraft.script.game

import org.oncraft.net.mode.NetworkWorld
import org.oncraft.net.mode.PlayerSnapshot
import org.oncraft.script.lua.ScriptValue

/**
 * Read-only projection of one `NetworkWorld` snapshot for Lua scripts.
 *
 * Lua always sees a Lua table with exactly:
 *
 * ```lua
 * {
 *   tick = <number>,
 *   players = {
 *     { id = "player-1", x = 0.0, y = 0.0, vx = 0.0, vy = 0.0, heading = 0.0 },
 *     ...
 *   }
 * }
 * ```
 *
 * Players are sorted by `playerId`; map keys are sorted on export. The runner copies these values
 * into a fresh Lua table for every call, so mutating the table inside a script cannot change host
 * state. No wall clock, RNG, locale or hash-order participates.
 */
data class LuaWorldSnapshot(
    val tick: Long,
    val players: List<PlayerSnapshot>,
) {
    /** Converts the snapshot into the deterministic [ScriptValue] graph handed to Lua. */
    fun toScriptValue(): Map<String, ScriptValue> {
        val rows = players
            .sortedBy { player -> player.playerId }
            .map { player ->
                ScriptValue.MapValue(
                    sortedMapOf(
                        "heading" to ScriptValue.Decimal(player.heading),
                        "id" to ScriptValue.Text(player.playerId),
                        "vx" to ScriptValue.Decimal(player.vx),
                        "vy" to ScriptValue.Decimal(player.vy),
                        "x" to ScriptValue.Decimal(player.x),
                        "y" to ScriptValue.Decimal(player.y),
                    ),
                )
            }
        return sortedMapOf(
            "tick" to ScriptValue.Integer(tick),
            "players" to ScriptValue.ListValue(rows),
        )
    }

    companion object {
        /** Builds the projection from the world's current canonical snapshot. */
        fun of(world: NetworkWorld): LuaWorldSnapshot {
            val snapshot = world.snapshot()
            return LuaWorldSnapshot(
                tick = snapshot.tick,
                players = snapshot.players.sortedBy { player -> player.playerId },
            )
        }
    }
}
