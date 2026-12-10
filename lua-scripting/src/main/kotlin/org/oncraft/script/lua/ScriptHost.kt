package org.oncraft.script.lua

/**
 * The only door between a script and the engine.
 *
 * Implementations must be read-only from the script's point of view:
 * - [tick] returns the current deterministic game tick; scripts never see a wall clock.
 * - [snapshot] returns a read-only value map. The runtime copies it into Lua, so mutating the
 *   returned table inside a script cannot change host state.
 * - [submit] receives validated commands in submission order after a successful script call.
 *   Applying a command is the caller's responsibility; the runtime never mutates the engine.
 */
interface ScriptHost {
    /** Current tick. Must not read a wall clock. */
    fun tick(): Long

    /** Read-only snapshot of the gameplay state exposed to scripts. */
    fun snapshot(): Map<String, ScriptValue>

    /** Receives one validated command. Called after the script returns successfully. */
    fun submit(command: ScriptCommand)
}
