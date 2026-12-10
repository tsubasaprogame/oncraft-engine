package org.oncraft.script.game

import org.oncraft.core.errors.Result
import org.oncraft.net.NetCommand
import org.oncraft.net.mode.NetworkWorld
import org.oncraft.script.lua.LuaScript
import org.oncraft.script.lua.LuaScriptConfig
import org.oncraft.script.lua.LuaScriptException
import org.oncraft.script.lua.LuaScriptRuntime
import org.oncraft.script.lua.ScriptValue

/**
 * Content and harness configuration for one Lua-controlled player.
 *
 * [scriptConfig] is cloned by [LuaWorldRunner.create] and its command allowlist is replaced with
 * [LuaWorldCommandPolicy.ALLOWED_TYPES]. The entry function is called as
 * `entryPoint(selfPlayerId, *arguments)`.
 */
data class LuaWorldPlayer(
    val playerId: String,
    val scriptName: String,
    val scriptSource: String,
    val seed: Long = 0L,
    val cadenceTicks: Int = 1,
    val entryPoint: String = "think",
    val scriptConfig: LuaScriptConfig = LuaScriptConfig(),
    val arguments: List<ScriptValue> = emptyList(),
)

/**
 * Deterministic conductor between the sandboxed Lua runtime and one [NetworkWorld].
 *
 * The caller owns ticks and the wall clock. A script call never mutates the world: it only produces
 * a pending command list. The next [step] validates and applies every pending list through
 * [NetworkWorld.applyCommands], then calls [NetworkWorld.step] exactly once. Pending commands are
 * cleared on success, so a successful call is applied exactly once.
 *
 * [tick] additionally calls each script when its `cadenceTicks` is due:
 * `world.tick % cadenceTicks == 0`. No clock, RNG, thread or hash-order is used; agents are kept in
 * ascending `playerId` order.
 */
class LuaWorldRunner private constructor(
    val world: NetworkWorld,
    val versions: LuaWorldVersions,
    private val agents: List<Agent>,
) {
    private val commandLog = mutableListOf<LuaWorldCommandRecord>()

    /** World players controlled by this runner, sorted by id. */
    val playerIds: List<String> get() = agents.map { agent -> agent.playerId }

    /** Number of successful script calls. */
    val callCount: Int get() = agents.sumOf { agent -> agent.calls }

    /** Deterministic replay log of every applied command. */
    val commands: List<LuaWorldCommandRecord> get() = commandLog.toList()

    /**
     * Calls the script for [playerId] and stores its validated commands for the next [step].
     *
     * Fails with [LuaWorldErrorCode.WRONG_PLAYER] when the player exists but is not controlled by
     * this runner, [LuaWorldErrorCode.UNKNOWN_PLAYER] when the world has no such player, and
     * [LuaWorldErrorCode.PENDING_CALL] when a previous call is still waiting for a step.
     */
    fun call(playerId: String): Result<LuaWorldCallResult> {
        val agent = agents.firstOrNull { candidate -> candidate.playerId == playerId }
            ?: return if (world.hasPlayer(playerId)) {
                bridgeFailure(
                    LuaWorldErrorCode.WRONG_PLAYER,
                    "player '$playerId' is not controlled by this runner " +
                        "(${playerIds.joinToString()})",
                )
            } else {
                bridgeFailure(
                    LuaWorldErrorCode.UNKNOWN_PLAYER,
                    "world has no player '$playerId'",
                )
            }
        if (!world.hasPlayer(playerId)) {
            return bridgeFailure(
                LuaWorldErrorCode.UNKNOWN_PLAYER,
                "world no longer has player '$playerId'",
            )
        }
        if (agent.pending != null) {
            return bridgeFailure(
                LuaWorldErrorCode.PENDING_CALL,
                "player '$playerId' already has a script call waiting for the next step",
            )
        }

        val callTick = world.tick
        agent.host.clear()
        val scriptResult = when (val called = agent.script.call(
            functionName = agent.spec.entryPoint,
            arguments = argumentsFor(agent),
            host = agent.host,
        )) {
            is Result.Failure -> {
                agent.host.clear()
                return Result.Failure(
                    LuaWorldBridgeException.scriptFailure(playerId, called.error),
                )
            }
            is Result.Success -> called.value
        }

        // submit() only buffered; nothing has touched the world.
        val submitted = agent.host.drain()
        if (submitted != scriptResult.commands) {
            return bridgeFailure(
                LuaWorldErrorCode.SCRIPT_FAILED,
                "host buffer diverged from script result for '$playerId'",
            )
        }

        val validated = mutableListOf<NetCommand>()
        for (command in submitted) {
            when (val converted = LuaWorldCommandPolicy.toNetCommand(command)) {
                is Result.Failure -> return converted
                is Result.Success -> validated += converted.value
            }
        }

        agent.pending = PendingCall(callTick, validated)
        agent.calls += 1
        return Result.Success(
            LuaWorldCallResult(
                playerId = playerId,
                tick = callTick,
                value = scriptResult.value,
                logs = scriptResult.logs,
                commands = validated.toList(),
                instructionsExecuted = scriptResult.instructionsExecuted,
                scriptVersion = agent.scriptVersion,
                configVersion = versions.configVersion,
            ),
        )
    }

    /**
     * Applies every pending command list in ascending `playerId` order, then advances the world by
     * exactly one `NetworkWorld.step()`.
     *
     * Pending calls are cleared after a successful apply. An apply or step failure returns a
     * stable bridge failure without advancing the world past a partial success.
     */
    fun step(): Result<LuaWorldStepResult> {
        val stepTick = world.tick
        for (agent in agents) {
            val pending = agent.pending ?: continue
            if (!world.hasPlayer(agent.playerId)) {
                agent.pending = null
                return bridgeFailure(
                    LuaWorldErrorCode.UNKNOWN_PLAYER,
                    "world no longer has player '${agent.playerId}'",
                )
            }
            when (val validated = world.validateCommands(pending.commands)) {
                is Result.Failure -> {
                    agent.pending = null
                    return bridgeFailure(
                        LuaWorldErrorCode.APPLY_FAILED,
                        "world rejected pending commands for '${agent.playerId}'",
                        cause = validated.error,
                    )
                }
                is Result.Success -> Unit
            }
        }

        val applied = mutableListOf<LuaWorldApplied>()
        for (agent in agents) {
            val pending = agent.pending ?: continue
            when (val result = world.applyCommands(agent.playerId, pending.commands)) {
                is Result.Failure -> {
                    agent.pending = null
                    return bridgeFailure(
                        LuaWorldErrorCode.APPLY_FAILED,
                        "world rejected commands for '${agent.playerId}'",
                        cause = result.error,
                    )
                }
                is Result.Success -> {
                    val records = pending.commands.map { command ->
                        val amount = command.payload
                            .getValue(LuaWorldCommandPolicy.AMOUNT_KEY)
                            .toDouble()
                        LuaWorldCommandRecord(
                            producedTick = pending.producedTick,
                            appliedTick = stepTick,
                            playerId = agent.playerId,
                            command = command,
                            effectiveAmount = LuaWorldCommandPolicy.clampedAmount(
                                command.type,
                                amount,
                            ),
                            scriptVersion = agent.scriptVersion,
                            configVersion = versions.configVersion,
                        )
                    }
                    commandLog += records
                    applied += LuaWorldApplied(agent.playerId, records)
                    agent.pending = null
                }
            }
        }

        val steppedTick = when (val stepped = world.step()) {
            is Result.Failure -> return bridgeFailure(
                LuaWorldErrorCode.STEP_FAILED,
                "world step failed at tick $stepTick",
                cause = stepped.error,
            )
            is Result.Success -> stepped.value
        }
        val snapshot = world.snapshot()
        return Result.Success(
            LuaWorldStepResult(
                tick = steppedTick,
                applied = applied,
                checksum = snapshot.checksum,
                stateChecksum = snapshot.stateChecksum,
                state = snapshot.state,
            ),
        )
    }

    /**
     * One caller-owned tick: invokes every script whose cadence is due, then runs [step].
     *
     * A script is due when `world.tick % cadenceTicks == 0`. An already pending manual [call] is
     * not repeated; it is simply applied by this step.
     */
    fun tick(): Result<LuaWorldStepResult> {
        val currentTick = world.tick
        for (agent in agents) {
            if (currentTick % agent.spec.cadenceTicks != 0L) continue
            if (agent.pending != null) continue
            when (val called = call(agent.playerId)) {
                is Result.Failure -> return called
                is Result.Success -> Unit
            }
        }
        return step()
    }

    /** Runs [ticks] caller-owned [tick] iterations and returns per-tick checksums. */
    fun run(ticks: Int): Result<LuaWorldRunResult> {
        if (ticks < 0) {
            return bridgeFailure(
                LuaWorldErrorCode.CONFIG_INVALID,
                "ticks must be >= 0, got $ticks",
            )
        }
        val summaries = ArrayList<LuaWorldTickSummary>(ticks)
        var finalStep = currentStep()
        repeat(ticks) {
            val step = when (val result = tick()) {
                is Result.Failure -> return result
                is Result.Success -> result.value
            }
            summaries += LuaWorldTickSummary(step.tick, step.checksum, step.stateChecksum)
            finalStep = step
        }
        return Result.Success(
            LuaWorldRunResult(
                ticks = ticks,
                callCount = callCount,
                commandCount = commandLog.size,
                final = finalStep,
                tickSummaries = summaries.toList(),
                commandLog = commandLog.toList(),
            ),
        )
    }

    private fun argumentsFor(agent: Agent): List<ScriptValue> =
        buildList {
            add(ScriptValue.Text(agent.playerId))
            addAll(agent.spec.arguments.toList())
        }

    private fun currentStep(): LuaWorldStepResult {
        val snapshot = world.snapshot()
        return LuaWorldStepResult(
            tick = snapshot.tick,
            applied = emptyList(),
            checksum = snapshot.checksum,
            stateChecksum = snapshot.stateChecksum,
            state = snapshot.state,
        )
    }

    private class Agent(
        val spec: LuaWorldPlayer,
        val script: LuaScript,
        val host: LuaWorldHost,
        val scriptVersion: String,
    ) {
        val playerId: String get() = spec.playerId
        var pending: PendingCall? = null
        var calls: Int = 0
    }

    private data class PendingCall(
        val producedTick: Long,
        val commands: List<NetCommand>,
    )

    companion object {
        /** Default entry function for bridge scripts. */
        const val DEFAULT_ENTRY_POINT: String = "think"

        /**
         * Validates specs, forces the command allowlist and compiles every script.
         *
         * The world must already contain every requested player. Compilation happens here, once,
         * so a bad script is a load-time failure rather than a mid-run surprise.
         */
        fun create(
            world: NetworkWorld,
            players: List<LuaWorldPlayer>,
        ): Result<LuaWorldRunner> {
            if (players.isEmpty()) {
                return bridgeFailure(
                    LuaWorldErrorCode.CONFIG_INVALID,
                    "at least one Lua-controlled player is required",
                )
            }
            val sorted = players.sortedBy { player -> player.playerId }
            val ids = sorted.map { player -> player.playerId }
            if (ids.distinct().size != ids.size) {
                return bridgeFailure(
                    LuaWorldErrorCode.CONFIG_INVALID,
                    "duplicate Lua-controlled player id in ${ids.joinToString()}",
                )
            }

            val effectiveConfigs = sortedMapOf<String, LuaScriptConfig>()
            for (spec in sorted) {
                if (!NetworkWorld.isValidPlayerId(spec.playerId)) {
                    return bridgeFailure(
                        LuaWorldErrorCode.CONFIG_INVALID,
                        "invalid player id '${spec.playerId}'",
                    )
                }
                if (!world.hasPlayer(spec.playerId)) {
                    return bridgeFailure(
                        LuaWorldErrorCode.UNKNOWN_PLAYER,
                        "world has no player '${spec.playerId}'",
                    )
                }
                if (spec.cadenceTicks < 1) {
                    return bridgeFailure(
                        LuaWorldErrorCode.CONFIG_INVALID,
                        "cadenceTicks must be >= 1 for '${spec.playerId}'",
                    )
                }
                if (spec.entryPoint.isBlank()) {
                    return bridgeFailure(
                        LuaWorldErrorCode.CONFIG_INVALID,
                        "entryPoint must not be blank for '${spec.playerId}'",
                    )
                }
                effectiveConfigs[spec.playerId] = enforcedConfig(spec.scriptConfig)
            }

            val scriptVersions = sortedMapOf<String, String>()
            for (spec in sorted) {
                scriptVersions[spec.playerId] = scriptVersionOf(spec)
            }
            val versions = LuaWorldVersions(
                bridgeVersion = LuaWorldBridgeVersion.BRIDGE,
                snapshotSchemaVersion = LuaWorldBridgeVersion.SNAPSHOT_SCHEMA,
                commandSchemaVersion = LuaWorldBridgeVersion.COMMAND_SCHEMA,
                scriptVersion = overallScriptVersion(scriptVersions),
                configVersion = configVersionOf(sorted, effectiveConfigs, scriptVersions),
                scriptVersions = scriptVersions.toMap(),
            )

            val agents = mutableListOf<Agent>()
            for (spec in sorted) {
                val config = effectiveConfigs.getValue(spec.playerId)
                val loaded = when (val result = LuaScriptRuntime(config, spec.seed)
                    .load(spec.scriptName, spec.scriptSource)) {
                    is Result.Failure -> return bridgeFailure(
                        LuaWorldErrorCode.COMPILE_FAILED,
                        "script '${spec.scriptName}' for '${spec.playerId}' did not compile",
                        cause = result.error,
                        luaCode = (result.error as? LuaScriptException)?.code,
                    )
                    is Result.Success -> result.value
                }
                agents += Agent(
                    spec = spec,
                    script = loaded,
                    host = LuaWorldHost(world, spec.playerId),
                    scriptVersion = scriptVersions.getValue(spec.playerId),
                )
            }
            return Result.Success(LuaWorldRunner(world, versions, agents.toList()))
        }

        private fun enforcedConfig(config: LuaScriptConfig): LuaScriptConfig = LuaScriptConfig(
            maxInstructions = config.maxInstructions,
            maxLogLines = config.maxLogLines,
            maxStringLength = config.maxStringLength,
            maxSourceLength = config.maxSourceLength,
            maxResultEntries = config.maxResultEntries,
            maxCommandPayloadEntries = config.maxCommandPayloadEntries,
            maxCommandsPerCall = config.maxCommandsPerCall,
            allowCommands = LuaWorldCommandPolicy.ALLOWED_TYPES,
        )

        private fun scriptVersionOf(spec: LuaWorldPlayer): String =
            "sha256:" + StableHash.sha256(
                "name=${spec.scriptName}\n" +
                    "length=${spec.scriptSource.length}\n" +
                    "source=${spec.scriptSource}",
            )

        private fun overallScriptVersion(scriptVersions: Map<String, String>): String =
            "sha256:" + StableHash.sha256(
                scriptVersions.entries.joinToString(separator = "\n") { entry ->
                    "${entry.key}=${entry.value}"
                },
            )

        private fun configVersionOf(
            players: List<LuaWorldPlayer>,
            configs: Map<String, LuaScriptConfig>,
            scriptVersions: Map<String, String>,
        ): String {
            val body = buildString {
                append("bridge=").append(LuaWorldBridgeVersion.BRIDGE).append('\n')
                append("snapshot=").append(LuaWorldBridgeVersion.SNAPSHOT_SCHEMA).append('\n')
                append("command=").append(LuaWorldBridgeVersion.COMMAND_SCHEMA).append('\n')
                for (spec in players) {
                    val config = configs.getValue(spec.playerId)
                    append("player=").append(spec.playerId).append('\n')
                    append("script=").append(scriptVersions.getValue(spec.playerId)).append('\n')
                    append("seed=").append(spec.seed).append('\n')
                    append("cadence=").append(spec.cadenceTicks).append('\n')
                    append("entry=").append(spec.entryPoint).append('\n')
                    append("maxInstructions=").append(config.maxInstructions).append('\n')
                    append("maxLogLines=").append(config.maxLogLines).append('\n')
                    append("maxStringLength=").append(config.maxStringLength).append('\n')
                    append("maxSourceLength=").append(config.maxSourceLength).append('\n')
                    append("maxResultEntries=").append(config.maxResultEntries).append('\n')
                    append("maxPayloadEntries=")
                        .append(config.maxCommandPayloadEntries).append('\n')
                    append("maxCommandsPerCall=")
                        .append(config.maxCommandsPerCall).append('\n')
                    append("allow=")
                        .append(LuaWorldCommandPolicy.ALLOWED_TYPES.joinToString(","))
                        .append('\n')
                    spec.arguments.forEachIndexed { index, argument ->
                        append("arg[").append(index).append("]=")
                            .append(canonicalScriptValue(argument)).append('\n')
                    }
                }
            }
            return "sha256:" + StableHash.sha256(body)
        }
    }
}
