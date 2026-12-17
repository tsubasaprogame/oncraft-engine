package org.oncraft.render.protocol.v2

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.google.protobuf.Descriptors
import com.google.protobuf.InvalidProtocolBufferException
import com.google.protobuf.Message
import com.google.protobuf.util.JsonFormat
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderServerMessage
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderSnapshotDelta
import org.oncraft.render.schema.v2.RenderContractV2Proto
import org.oncraft.render.schema.v2.RenderEnvelope

/** Schema version emitted by v2 binary writers. */
const val RENDER_BINARY_SCHEMA_VERSION: Int = 2

/** Protocol version advertised in [RenderHello.protocolVersion]. */
const val RENDER_BINARY_PROTOCOL_VERSION: Int = 2

val RENDER_V2_CAPABILITIES: List<String> =
    listOf(
        "binary",
        "snapshot-delta",
        "ack",
        "render-origin",
        "space-unit",
        "model-instances",
        "particle-emitters",
        "rich-text",
    )

/**
 * Client hello carried in a binary [RenderEnvelope]. This is a small transport
 * DTO, not the generated protobuf class, so the bridge does not depend on
 * generated types outside this module.
 */
data class RenderHello(
    val protocolVersion: Int = RENDER_BINARY_PROTOCOL_VERSION,
    val capabilities: List<String> = RENDER_V2_CAPABILITIES,
    val client: String = "",
)

class RenderCodecException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Transitional v1 DTO <-> v2 protobuf mapping.
 *
 * The mapping goes through protobuf canonical JSON (`JsonFormat`). That keeps
 * the v1 Jackson contract as the source of truth for field names and defaults
 * while the binary envelope supplies the actual wire encoding. Unknown JSON
 * fields are ignored, matching `FAIL_ON_UNKNOWN_PROPERTIES = false` in
 * `RenderJson`.
 *
 * Compatibility rules:
 * * a missing/zero `schemaVersion` decodes as [RENDER_BINARY_SCHEMA_VERSION];
 * * a missing `RenderChoice.enabled` decodes as `true` (v1 default);
 * * the per-message `type` discriminator is derived from the envelope variant,
 *   so it cannot drift between the binary oneof and the v1 DTO.
 */
object RenderBinaryCodec {
    private val mapper = jacksonObjectMapper()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    private val parser: JsonFormat.Parser = JsonFormat.parser().ignoringUnknownFields()

    // `includingDefaultValueFields()` would append empty `"skinnedEntities": []`
    // and `"modelInstances": []` channels to every old payload's canonical
    // JSON. Keep the additive repeated fields out of the default-printing set
    // so an absent channel re-encodes exactly like the pre-slice payload; a
    // non-empty list is still printed normally.
    private val printer: JsonFormat.Printer =
        JsonFormat.printer().includingDefaultValueFields(defaultFieldsExceptEmptyAdditiveChannels())

    // ---- Envelope construction -------------------------------------------------

    fun snapshotEnvelope(snapshot: RenderSnapshot): RenderEnvelope =
        RenderEnvelope.newBuilder()
            .setSchemaVersion(RENDER_BINARY_SCHEMA_VERSION)
            .setSnapshot(merge(snapshot, org.oncraft.render.schema.v2.RenderSnapshot.newBuilder()))
            .build()

    fun deltaEnvelope(delta: RenderSnapshotDelta): RenderEnvelope =
        RenderEnvelope.newBuilder()
            .setSchemaVersion(RENDER_BINARY_SCHEMA_VERSION)
            .setDelta(merge(delta, org.oncraft.render.schema.v2.RenderSnapshotDelta.newBuilder()))
            .build()

    fun commandEnvelope(command: RenderCommand): RenderEnvelope =
        RenderEnvelope.newBuilder()
            .setSchemaVersion(RENDER_BINARY_SCHEMA_VERSION)
            .setCommand(merge(command, org.oncraft.render.schema.v2.RenderCommand.newBuilder()))
            .build()

    fun ackEnvelope(ack: CommandAck): RenderEnvelope =
        RenderEnvelope.newBuilder()
            .setSchemaVersion(RENDER_BINARY_SCHEMA_VERSION)
            .setAck(merge(ack, org.oncraft.render.schema.v2.CommandAck.newBuilder()))
            .build()

    fun errorEnvelope(error: RenderProtocolError): RenderEnvelope =
        RenderEnvelope.newBuilder()
            .setSchemaVersion(RENDER_BINARY_SCHEMA_VERSION)
            .setError(merge(error, org.oncraft.render.schema.v2.RenderProtocolError.newBuilder()))
            .build()

    fun helloEnvelope(hello: RenderHello): RenderEnvelope =
        RenderEnvelope.newBuilder()
            .setSchemaVersion(RENDER_BINARY_SCHEMA_VERSION)
            .setHello(
                org.oncraft.render.schema.v2.RenderClientHello.newBuilder()
                    .setProtocolVersion(hello.protocolVersion)
                    .addAllCapabilities(hello.capabilities)
                    .setClient(hello.client),
            )
            .build()

    fun envelope(message: RenderServerMessage): RenderEnvelope = when (message) {
        is RenderSnapshot -> snapshotEnvelope(message)
        is RenderSnapshotDelta -> deltaEnvelope(message)
        is CommandAck -> ackEnvelope(message)
        is RenderProtocolError -> errorEnvelope(message)
    }

    // ---- Envelope decoding -----------------------------------------------------

    fun decodeEnvelope(payload: ByteArray): RenderEnvelope {
        try {
            return RenderEnvelope.parseFrom(payload)
        } catch (error: InvalidProtocolBufferException) {
            throw RenderCodecException("Invalid RenderEnvelope: ${error.message}", error)
        }
    }

    fun decodeEnvelopeFrame(frame: ByteArray): RenderEnvelope {
        val payloadLength = frame.size - RenderBinaryFrame.HEADER_BYTES
        if (payloadLength < 0) {
            throw RenderCodecException("Frame is shorter than its header: ${frame.size} bytes")
        }
        for (index in RenderBinaryFrame.MAGIC.indices) {
            if (index >= frame.size || frame[index] != RenderBinaryFrame.MAGIC[index]) {
                throw RenderCodecException("Frame does not start with the OC2 magic")
            }
        }
        val declared = java.nio.ByteBuffer.wrap(frame, RenderBinaryFrame.MAGIC.size, 4)
            .order(java.nio.ByteOrder.BIG_ENDIAN)
            .int
        if (declared != payloadLength) {
            throw RenderCodecException(
                "Frame length mismatch: declared=$declared actual=$payloadLength",
            )
        }
        return decodeEnvelope(frame.copyOfRange(RenderBinaryFrame.HEADER_BYTES, frame.size))
    }

    /** Decodes a server -> client envelope into the v1 DTO. */
    fun decodeServerMessage(envelope: RenderEnvelope): RenderServerMessage =
        when (envelope.messageCase) {
            RenderEnvelope.MessageCase.SNAPSHOT ->
                fromProto(envelope.snapshot, RenderSnapshot::class.java)
            RenderEnvelope.MessageCase.DELTA ->
                fromProto(envelope.delta, RenderSnapshotDelta::class.java)
            RenderEnvelope.MessageCase.ACK ->
                fromProto(envelope.ack, CommandAck::class.java)
            RenderEnvelope.MessageCase.ERROR ->
                fromProto(envelope.error, RenderProtocolError::class.java)
            RenderEnvelope.MessageCase.COMMAND, RenderEnvelope.MessageCase.HELLO ->
                throw RenderCodecException("Envelope carries ${envelope.messageCase}, not a server message")
            RenderEnvelope.MessageCase.MESSAGE_NOT_SET ->
                throw RenderCodecException("RenderEnvelope has no message")
        }

    /** Decodes a client -> server command envelope. */
    fun decodeCommand(envelope: RenderEnvelope): RenderCommand = when (envelope.messageCase) {
        RenderEnvelope.MessageCase.COMMAND -> fromProto(envelope.command, RenderCommand::class.java)
        RenderEnvelope.MessageCase.HELLO -> throw RenderCodecException("Envelope carries HELLO, not a command")
        RenderEnvelope.MessageCase.MESSAGE_NOT_SET -> throw RenderCodecException("RenderEnvelope has no message")
        else -> throw RenderCodecException("Envelope carries ${envelope.messageCase}, not a command")
    }

    /** Decodes a client hello envelope. */
    fun decodeHello(envelope: RenderEnvelope): RenderHello = when (envelope.messageCase) {
        RenderEnvelope.MessageCase.HELLO -> RenderHello(
            protocolVersion = envelope.hello.protocolVersion
                .takeIf { it != 0 }
                ?: RENDER_BINARY_PROTOCOL_VERSION,
            capabilities = envelope.hello.capabilitiesList.toList(),
            client = envelope.hello.client,
        )
        RenderEnvelope.MessageCase.MESSAGE_NOT_SET -> throw RenderCodecException("RenderEnvelope has no message")
        else -> throw RenderCodecException("Envelope carries ${envelope.messageCase}, not a hello")
    }

    /**
     * Canonical protobuf JSON for a golden fixture. Deterministic for the same
     * envelope (including default-valued scalar fields).
     */
    fun canonicalEnvelopeJson(envelope: RenderEnvelope): String = printer.print(envelope)

    // ---- JSON bridge -----------------------------------------------------------

    private fun defaultFieldsExceptEmptyAdditiveChannels(): Set<Descriptors.FieldDescriptor> {
        val additiveChannels = setOf(
            "oncraft.render.v2.RenderSnapshot.skinned_entities",
            "oncraft.render.v2.RenderSnapshot.model_instances",
            "oncraft.render.v2.RenderSnapshot.particle_emitters",
        )
        val fields = LinkedHashSet<Descriptors.FieldDescriptor>()
        fun collect(descriptor: Descriptors.Descriptor) {
            for (field in descriptor.fields) {
                if (field.fullName !in additiveChannels) {
                    fields += field
                }
            }
            descriptor.nestedTypes.forEach(::collect)
        }
        RenderContractV2Proto.getDescriptor().messageTypes.forEach(::collect)
        return fields
    }

    private fun <B : Message.Builder> merge(value: Any, builder: B): B {
        val json = mapper.writeValueAsString(value)
        parser.merge(json, builder)
        return builder
    }

    private fun <T> fromProto(proto: Message, type: Class<T>): T {
        val tree = mapper.readTree(printer.print(proto)) as ObjectNode
        // The envelope variant is the authoritative discriminator. Removing the
        // field lets the v1 DTO apply its own per-type default.
        tree.remove("type")
        val version = tree.get("schemaVersion")
        if (version == null || version.asInt() == 0) {
            tree.put("schemaVersion", RENDER_BINARY_SCHEMA_VERSION)
        }
        return mapper.treeToValue(tree, type)
    }
}
