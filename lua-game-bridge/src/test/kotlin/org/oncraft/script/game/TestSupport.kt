package org.oncraft.script.game

import org.oncraft.core.errors.Result
import org.oncraft.net.mode.NetworkWorld
import org.oncraft.script.lua.LuaScriptConfig
import kotlin.test.fail

internal fun failureCode(result: Result<*>): LuaWorldErrorCode {
    val failure = result as? Result.Failure ?: fail("Expected a failure, got $result")
    val error = failure.error as? LuaWorldBridgeException
        ?: fail("Expected LuaWorldBridgeException, got ${failure.error}")
    return error.code
}

internal fun luaCodeOf(result: Result<*>): org.oncraft.script.lua.LuaScriptErrorCode? {
    val failure = result as? Result.Failure ?: fail("Expected a failure, got $result")
    val error = failure.error as? LuaWorldBridgeException
        ?: fail("Expected LuaWorldBridgeException, got ${failure.error}")
    return error.luaCode
}

internal fun worldOf(vararg playerIds: String): NetworkWorld {
    val world = NetworkWorld()
    playerIds.forEach { playerId -> world.addPlayer(playerId).getOrThrow() }
    return world
}

internal fun runnerOf(
    world: NetworkWorld,
    source: String,
    playerId: String = "player-1",
    seed: Long = 0L,
    cadenceTicks: Int = 1,
    entryPoint: String = "think",
    config: LuaScriptConfig = LuaScriptConfig(),
    arguments: List<org.oncraft.script.lua.ScriptValue> = emptyList(),
): LuaWorldRunner = LuaWorldRunner.create(
    world,
    listOf(
        LuaWorldPlayer(
            playerId = playerId,
            scriptName = "test/$playerId.lua",
            scriptSource = source,
            seed = seed,
            cadenceTicks = cadenceTicks,
            entryPoint = entryPoint,
            scriptConfig = config,
            arguments = arguments,
        ),
    ),
).getOrThrow()
