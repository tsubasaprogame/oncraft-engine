package org.oncraft.render.api

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper

object RenderJson {
    private val mapper = jacksonObjectMapper()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    fun encode(value: Any): String = mapper.writeValueAsString(value)

    fun decodeCommand(line: String): RenderCommand {
        val command = mapper.readValue(line, RenderCommand::class.java)
        require(command.type == RenderMessageType.COMMAND) { "Expected COMMAND" }
        return command
    }

    fun decodeServerMessage(line: String): RenderServerMessage {
        val tree = mapper.readTree(line)
            ?: throw IllegalArgumentException("Empty server message")
        val type = tree.get("type")?.asText()
            ?: throw IllegalArgumentException("Missing message type")
        return when (RenderMessageType.valueOf(type)) {
            RenderMessageType.SNAPSHOT -> mapper.treeToValue(tree, RenderSnapshot::class.java)
            RenderMessageType.SNAPSHOT_DELTA -> mapper.treeToValue(tree, RenderSnapshotDelta::class.java)
            RenderMessageType.COMMAND_ACK -> mapper.treeToValue(tree, CommandAck::class.java)
            RenderMessageType.PROTOCOL_ERROR -> mapper.treeToValue(tree, RenderProtocolError::class.java)
            RenderMessageType.COMMAND -> throw IllegalArgumentException("COMMAND is not a server message")
        }
    }
}
