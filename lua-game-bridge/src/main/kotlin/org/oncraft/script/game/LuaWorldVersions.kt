package org.oncraft.script.game

import org.oncraft.script.lua.ScriptValue
import java.security.MessageDigest

/**
 * Stable version strings that a caller records alongside the world seed and tick so a command log
 * can be replayed against the exact same content and harness configuration.
 *
 * [scriptVersion] hashes the script name and source of every controlled player (sorted by id).
 * [configVersion] hashes the effective sandbox limits, forced command allowlist, per-player seed,
 * cadence, entry point and call arguments. Neither hash reads a clock, locale or RNG.
 */
data class LuaWorldVersions(
    val bridgeVersion: String,
    val snapshotSchemaVersion: String,
    val commandSchemaVersion: String,
    val scriptVersion: String,
    val configVersion: String,
    val scriptVersions: Map<String, String>,
)

/** Constant schema tags for the bridge contract. */
object LuaWorldBridgeVersion {
    const val BRIDGE: String = "lua-game-bridge/1"
    const val SNAPSHOT_SCHEMA: String = "lua-world-snapshot/v1"
    const val COMMAND_SCHEMA: String = "lua-world-command/v1"
}

internal object StableHash {
    fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (byte in digest) {
                val value = byte.toInt() and 0xFF
                append(HEX[value ushr 4])
                append(HEX[value and 0x0F])
            }
        }
    }

    private const val HEX = "0123456789abcdef"
}

/** Canonical, type-tagged text for hashing script arguments. */
internal fun canonicalScriptValue(value: ScriptValue): String = when (value) {
    ScriptValue.Nil -> "nil;"
    is ScriptValue.Bool -> "bool:${value.value};"
    is ScriptValue.Integer -> "int:${value.value};"
    is ScriptValue.Decimal -> "dec:${value.value};"
    is ScriptValue.Text -> "text:${value.value.length}:${value.value};"
    is ScriptValue.ListValue ->
        "list:[" + value.values.joinToString(separator = "") { canonicalScriptValue(it) } + "];"
    is ScriptValue.MapValue ->
        "map:{" + value.values.toSortedMap().entries.joinToString(separator = "") { entry ->
            "text:${entry.key.length}:${entry.key}=" + canonicalScriptValue(entry.value)
        } + "};"
}
