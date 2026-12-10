package org.oncraft.script.game

import org.oncraft.net.mode.NetworkWorld
import org.oncraft.script.lua.ScriptCommand
import org.oncraft.script.lua.ScriptHost
import org.oncraft.script.lua.ScriptValue

/**
 * [ScriptHost] implementation for one player in a [NetworkWorld].
 *
 * `tick` is the world tick; `snapshot` is a fresh read-only [LuaWorldSnapshot]; `submit` only
 * appends commands to a local buffer. The host never mutates the world. [LuaWorldRunner] drains the
 * buffer after a successful call, validates it against [LuaWorldCommandPolicy] and applies it at
 * the next step.
 */
class LuaWorldHost(
    val world: NetworkWorld,
    val playerId: String,
) : ScriptHost {

    private val submitted = mutableListOf<ScriptCommand>()

    /** Commands received since the last [drain]/[clear], in submission order. */
    val collected: List<ScriptCommand> get() = submitted.toList()

    override fun tick(): Long = world.tick

    override fun snapshot(): Map<String, ScriptValue> =
        LuaWorldSnapshot.of(world).toScriptValue()

    override fun submit(command: ScriptCommand) {
        submitted += command
    }

    /** Returns the buffered commands and clears the buffer. */
    fun drain(): List<ScriptCommand> {
        val commands = submitted.toList()
        submitted.clear()
        return commands
    }

    /** Clears the buffer without returning it. */
    fun clear() {
        submitted.clear()
    }
}
