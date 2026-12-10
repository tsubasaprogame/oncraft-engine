package org.oncraft.script.game

import org.oncraft.net.NetCommand
import org.oncraft.script.lua.ScriptValue

/** One successful script invocation, before its commands are applied. */
data class LuaWorldCallResult(
    val playerId: String,
    val tick: Long,
    val value: ScriptValue,
    val logs: List<String>,
    val commands: List<NetCommand>,
    val instructionsExecuted: Int,
    val scriptVersion: String,
    val configVersion: String,
)

/**
 * One command as it entered the replay log.
 *
 * [producedTick] is the world tick when the script was called. [appliedTick] is the world tick of
 * the step that consumed it. [effectiveAmount] is the clamped value the world integrates.
 */
data class LuaWorldCommandRecord(
    val producedTick: Long,
    val appliedTick: Long,
    val playerId: String,
    val command: NetCommand,
    val effectiveAmount: Double,
    val scriptVersion: String,
    val configVersion: String,
)

/** Commands applied for one player by a single [LuaWorldRunner.step]. */
data class LuaWorldApplied(
    val playerId: String,
    val commands: List<LuaWorldCommandRecord>,
)

/** Deterministic result of one world step. */
data class LuaWorldStepResult(
    val tick: Long,
    val applied: List<LuaWorldApplied>,
    val checksum: String,
    val stateChecksum: String,
    val state: String,
)

/** Checksum pair for one completed tick. */
data class LuaWorldTickSummary(
    val tick: Long,
    val checksum: String,
    val stateChecksum: String,
)

/** Deterministic result of [LuaWorldRunner.run]. */
data class LuaWorldRunResult(
    val ticks: Int,
    val callCount: Int,
    val commandCount: Int,
    val final: LuaWorldStepResult,
    val tickSummaries: List<LuaWorldTickSummary>,
    val commandLog: List<LuaWorldCommandRecord>,
)
