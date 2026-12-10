package org.oncraft.script.game

import org.junit.jupiter.api.Test
import org.oncraft.core.errors.Result
import org.oncraft.net.NetCommand
import org.oncraft.script.lua.ScriptCommand
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuaWorldCommandPolicyTest {

    @Test
    fun `allowlist is exactly thrust turn and brake`() {
        assertEquals(setOf("thrust", "turn", "brake"), LuaWorldCommandPolicy.ALLOWED_TYPES)
    }

    @Test
    fun `valid commands convert to canonical net commands`() {
        assertEquals(
            Result.Success(NetCommand("thrust", mapOf("amount" to "0.5"))),
            LuaWorldCommandPolicy.toNetCommand(
                ScriptCommand("thrust", mapOf("amount" to "0.5")),
            ),
        )
        assertEquals(
            Result.Success(NetCommand("turn", mapOf("amount" to "-1.0"))),
            LuaWorldCommandPolicy.toNetCommand(
                ScriptCommand("turn", mapOf("amount" to "-1.0")),
            ),
        )
        assertEquals(
            Result.Success(NetCommand("brake", mapOf("amount" to "0"))),
            LuaWorldCommandPolicy.toNetCommand(
                ScriptCommand("brake", mapOf("amount" to "-0.0")),
            ),
        )
    }

    @Test
    fun `unknown command is rejected`() {
        assertEquals(
            LuaWorldErrorCode.UNKNOWN_COMMAND,
            failureCode(
                LuaWorldCommandPolicy.toNetCommand(
                    ScriptCommand("teleport", mapOf("amount" to "1")),
                ),
            ),
        )
    }

    @Test
    fun `missing extra and blank payloads are rejected`() {
        val invalid = listOf(
            ScriptCommand("thrust"),
            ScriptCommand("thrust", mapOf("amount" to "")),
            ScriptCommand("thrust", mapOf("amount" to "1", "extra" to "x")),
            ScriptCommand("thrust", mapOf("amount" to " ", "x" to "1")),
        )
        invalid.forEach { command ->
            assertEquals(
                LuaWorldErrorCode.INVALID_COMMAND_PAYLOAD,
                failureCode(LuaWorldCommandPolicy.toNetCommand(command)),
                "command should be rejected: $command",
            )
        }
    }

    @Test
    fun `non-numeric and non-finite payloads are rejected`() {
        listOf("fast", "NaN", "Infinity", "-Infinity", "1e9999").forEach { text ->
            assertEquals(
                LuaWorldErrorCode.INVALID_COMMAND_PAYLOAD,
                failureCode(
                    LuaWorldCommandPolicy.toNetCommand(
                        ScriptCommand("thrust", mapOf("amount" to text)),
                    ),
                ),
                "amount '$text' should be rejected",
            )
        }
    }

    @Test
    fun `clampedAmount mirrors NetworkWorld ranges`() {
        assertEquals(1.0, LuaWorldCommandPolicy.clampedAmount("thrust", 5.0))
        assertEquals(-1.0, LuaWorldCommandPolicy.clampedAmount("thrust", -5.0))
        assertEquals(0.5, LuaWorldCommandPolicy.clampedAmount("turn", 0.5))
        assertEquals(1.0, LuaWorldCommandPolicy.clampedAmount("brake", 5.0))
        assertEquals(0.0, LuaWorldCommandPolicy.clampedAmount("brake", -5.0))
        assertEquals(0.0, LuaWorldCommandPolicy.clampedAmount("brake", 0.0))
    }

    @Test
    fun `payload is copied into a sorted map`() {
        val converted = LuaWorldCommandPolicy.toNetCommand(
            ScriptCommand("thrust", mapOf("amount" to "0400")),
        ).getOrThrow()

        assertEquals(mapOf("amount" to "400.0"), converted.payload)
        assertTrue(converted.payload.keys.toList() == listOf("amount"))
    }
}
