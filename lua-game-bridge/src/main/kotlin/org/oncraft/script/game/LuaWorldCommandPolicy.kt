package org.oncraft.script.game

import org.oncraft.core.errors.Result
import org.oncraft.net.NetCommand
import org.oncraft.script.lua.ScriptCommand

/**
 * The complete bridge allowlist: exactly `thrust`, `turn` and `brake`.
 *
 * A script command is accepted only when its type is in [ALLOWED_TYPES] and its payload is exactly
 * one `amount` entry holding a finite numeric string. Nothing else crosses into `NetworkWorld`.
 * Amount ranges are clamped by [org.oncraft.net.mode.NetworkWorld.applyCommands]; [clampedAmount]
 * mirrors that rule for diagnostics and command-log records without changing the applied value.
 */
object LuaWorldCommandPolicy {

    const val AMOUNT_KEY: String = "amount"

    val ALLOWED_TYPES: Set<String> = linkedSetOf("thrust", "turn", "brake")

    private val ALLOWED_PAYLOAD_KEYS: Set<String> = setOf(AMOUNT_KEY)

    /**
     * Validates one script command and converts it to a `NetCommand`.
     *
     * Rejects unknown types, missing/extra payload keys, non-numeric amounts and non-finite
     * amounts (`NaN`, `Infinity`). The returned command carries a canonical finite amount string;
     * `NetworkWorld` remains the owner of range clamping.
     */
    fun toNetCommand(command: ScriptCommand): Result<NetCommand> {
        if (command.type !in ALLOWED_TYPES) {
            return bridgeFailure(
                LuaWorldErrorCode.UNKNOWN_COMMAND,
                "script command '${command.type}' is not in the bridge allowlist " +
                    ALLOWED_TYPES.joinToString(prefix = "[", postfix = "]"),
            )
        }
        if (command.payload.keys != ALLOWED_PAYLOAD_KEYS) {
            return bridgeFailure(
                LuaWorldErrorCode.INVALID_COMMAND_PAYLOAD,
                "script command '${command.type}' payload must contain exactly '$AMOUNT_KEY'",
            )
        }
        val text = command.payload.getValue(AMOUNT_KEY)
        val amount = text.toDoubleOrNull()
            ?: return bridgeFailure(
                LuaWorldErrorCode.INVALID_COMMAND_PAYLOAD,
                "script command '${command.type}' amount must be a number, got '$text'",
            )
        if (!amount.isFinite()) {
            return bridgeFailure(
                LuaWorldErrorCode.INVALID_COMMAND_PAYLOAD,
                "script command '${command.type}' amount must be finite, got '$text'",
            )
        }
        return Result.Success(
            NetCommand(command.type, sortedMapOf(AMOUNT_KEY to canonicalAmount(amount))),
        )
    }

    /** The range clamp that `NetworkWorld.applyCommands` applies to [type]. */
    fun clampedAmount(type: String, amount: Double): Double = when (type) {
        "thrust", "turn" -> amount.coerceIn(-1.0, 1.0)
        "brake" -> amount.coerceIn(0.0, 1.0)
        else -> amount
    }

    /** Stable decimal text for a validated amount, independent of locale. */
    fun canonicalAmount(amount: Double): String =
        if (amount == 0.0 || amount == -0.0) "0" else amount.toString()
}
