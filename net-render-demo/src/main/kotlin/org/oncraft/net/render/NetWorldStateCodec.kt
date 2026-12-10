package org.oncraft.net.render

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.oncraft.net.Snapshot
import org.oncraft.net.mode.PlayerSnapshot
import org.oncraft.net.mode.WorldSnapshot

/**
 * Reads the canonical `state` string carried by a protocol [Snapshot] back into a
 * [WorldSnapshot].
 *
 * The host writes this JSON with a fixed field order and six decimal places
 * (`{"tick":...,"players":[...],"checksum":"..."}`); the parser only consumes it on the client
 * caller thread. Malformed state fails with [IllegalArgumentException] instead of being silently
 * mapped to zeroes.
 */
object NetWorldStateCodec {
    private val mapper = ObjectMapper()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    fun parse(snapshot: Snapshot): WorldSnapshot {
        val state = snapshot.state
            ?: throw IllegalArgumentException("Network snapshot ${snapshot.tick} has no state")
        val root = mapper.readTree(state)
        if (root == null || !root.isObject) {
            throw IllegalArgumentException("Network snapshot state must be a JSON object")
        }
        val playersNode = root.get("players")
            ?: throw IllegalArgumentException("Network snapshot state has no 'players'")
        if (!playersNode.isArray) {
            throw IllegalArgumentException("Network snapshot state 'players' must be an array")
        }
        val players = playersNode.mapIndexed { index, node -> player(node, index) }
        val tick = root.get("tick")?.takeIf { it.isIntegralNumber }?.longValue() ?: snapshot.tick
        val checksum = root.get("checksum")?.takeIf { it.isTextual }?.textValue() ?: ""
        return WorldSnapshot(
            tick = tick,
            players = players,
            checksum = checksum,
            state = state,
        )
    }

    private fun player(node: JsonNode, index: Int): PlayerSnapshot {
        if (!node.isObject) {
            throw IllegalArgumentException("Network snapshot players[$index] must be an object")
        }
        return PlayerSnapshot(
            playerId = text(node, "id", index),
            x = number(node, "x", index),
            y = number(node, "y", index),
            vx = number(node, "vx", index),
            vy = number(node, "vy", index),
            heading = number(node, "heading", index),
        )
    }

    private fun text(node: JsonNode, field: String, index: Int): String {
        val value = node.get(field)
        if (value == null || !value.isTextual) {
            throw IllegalArgumentException(
                "Network snapshot players[$index].$field must be a string",
            )
        }
        return value.textValue()
    }

    private fun number(node: JsonNode, field: String, index: Int): Double {
        val value = node.get(field)
        if (value == null || !value.isNumber) {
            throw IllegalArgumentException(
                "Network snapshot players[$index].$field must be a number",
            )
        }
        val result = value.doubleValue()
        if (!result.isFinite()) {
            throw IllegalArgumentException(
                "Network snapshot players[$index].$field must be finite",
            )
        }
        return result
    }
}
