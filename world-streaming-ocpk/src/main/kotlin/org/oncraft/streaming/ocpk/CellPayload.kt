package org.oncraft.streaming.ocpk

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.asset.pipeline.AssetIdRules
import org.oncraft.streaming.CellCoord
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Base64

/** Constants shared by the OCPK cell-payload v1 format. */
object CellPayloadFormat {
    const val FORMAT: String = "oncraft-cell-payload"
    const val VERSION: Int = 1
}

/**
 * Deterministic JSON v1 payload stored under a `cell/<x>/<z>/lod<lod>` OCPK entry.
 *
 * Required fields are [format], [version], [cellX], [cellZ], [lod] and [assets]. [bytes] is an
 * optional canonical Base64 string for small inline data; [metadata] is an optional string map.
 * The payload intentionally contains no timestamps, hashes or host-specific paths: packing the same
 * logical cells twice must produce the same bytes.
 *
 * Constructing a payload already validates the format/version, non-negative LOD, asset ids and
 * Base64 spelling. The pack adapter additionally calls [requireMatches] so a payload cannot be
 * served for the wrong coordinate or LOD.
 */
data class CellPayload @JsonCreator constructor(
    @JsonProperty("format")
    val format: String = CellPayloadFormat.FORMAT,

    @JsonProperty("version")
    val version: Int = CellPayloadFormat.VERSION,

    @JsonProperty("cellX")
    val cellX: Long = 0L,

    @JsonProperty("cellZ")
    val cellZ: Long = 0L,

    @JsonProperty("lod")
    val lod: Int = 0,

    @JsonProperty("assets")
    val assets: List<String> = emptyList(),

    @JsonProperty("bytes")
    val bytes: String? = null,

    @JsonProperty("metadata")
    val metadata: Map<String, String>? = null,
) {
    init {
        if (format != CellPayloadFormat.FORMAT) {
            throw CellPackFormatException(
                "unsupported cell payload format '$format', expected '${CellPayloadFormat.FORMAT}'",
            )
        }
        if (version != CellPayloadFormat.VERSION) {
            throw CellPackFormatException(
                "unsupported cell payload version $version, expected ${CellPayloadFormat.VERSION}",
            )
        }
        if (lod < 0) throw CellPackFormatException("cell payload LOD must be non-negative: $lod")
        for (asset in assets) {
            if (!AssetIdRules.isValid(asset)) {
                throw CellPackFormatException("invalid asset id in cell payload: '$asset'")
            }
        }
        if (bytes != null) {
            val decoded = try {
                Base64.getDecoder().decode(bytes)
            } catch (error: IllegalArgumentException) {
                throw CellPackFormatException("cell payload bytes must be canonical Base64", error)
            }
            if (Base64.getEncoder().encodeToString(decoded) != bytes) {
                throw CellPackFormatException("cell payload bytes must be canonical Base64")
            }
        }
    }

    /** Fails when this payload was not written for [coord] at [lod]. */
    fun requireMatches(coord: CellCoord, lod: Int) {
        if (format != CellPayloadFormat.FORMAT) {
            throw CellPackFormatException(
                "unsupported cell payload format '$format', expected '${CellPayloadFormat.FORMAT}'",
            )
        }
        if (version != CellPayloadFormat.VERSION) {
            throw CellPackFormatException(
                "unsupported cell payload version $version, expected ${CellPayloadFormat.VERSION}",
            )
        }
        if (cellX != coord.x || cellZ != coord.z) {
            throw CellPackFormatException(
                "cell payload coordinates ($cellX, $cellZ) do not match (${coord.x}, ${coord.z})",
            )
        }
        if (this.lod != lod) {
            throw CellPackFormatException(
                "cell payload LOD ${this.lod} does not match requested LOD $lod",
            )
        }
    }
}

/**
 * Canonical Jackson reader/writer for [CellPayload] v1.
 *
 * The writer emits compact JSON in declaration order with sorted metadata keys and omitted null
 * optional fields. The reader requires the v1 required fields with the right JSON types before
 * mapping them, so missing coordinates cannot silently become `0`.
 */
object CellPayloadJson {

    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        .configure(SerializationFeature.INDENT_OUTPUT, false)
        .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
        .setSerializationInclusion(JsonInclude.Include.NON_NULL)

    /** Canonical UTF-8 JSON text. Optional null fields are omitted. */
    fun toJson(payload: CellPayload): String = mapper.writeValueAsString(payload)

    fun toBytes(payload: CellPayload): ByteArray =
        toJson(payload).toByteArray(StandardCharsets.UTF_8)

    fun fromJson(json: String): CellPayload {
        if (json.isBlank()) throw CellPackFormatException("cell payload is empty")
        val node = try {
            mapper.readTree(json)
        } catch (error: JsonProcessingException) {
            throw CellPackFormatException("cell payload is not valid JSON: ${error.originalMessage}", error)
        }
        return fromNode(node)
    }

    fun fromBytes(bytes: ByteArray): CellPayload {
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val json = try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (error: CharacterCodingException) {
            throw CellPackFormatException("cell payload is not valid UTF-8", error)
        }
        return fromJson(json)
    }

    private fun fromNode(node: JsonNode?): CellPayload {
        if (node == null || !node.isObject) {
            throw CellPackFormatException("cell payload must be a JSON object")
        }
        requireText(node, "format")
        requireIntegral(node, "version", mustFitInt = true)
        requireIntegral(node, "cellX")
        requireIntegral(node, "cellZ")
        requireIntegral(node, "lod", mustFitInt = true)
        val assets = node.get("assets")
            ?: throw CellPackFormatException("cell payload is missing required field 'assets'")
        if (!assets.isArray) {
            throw CellPackFormatException("cell payload field 'assets' must be an array")
        }
        assets.forEachIndexed { index, asset ->
            if (!asset.isTextual) {
                throw CellPackFormatException("cell payload assets[$index] must be a string")
            }
        }
        val bytes = node.get("bytes")
        if (bytes != null && !bytes.isNull && !bytes.isTextual) {
            throw CellPackFormatException("cell payload field 'bytes' must be a Base64 string")
        }
        val metadata = node.get("metadata")
        if (metadata != null && !metadata.isNull) {
            if (!metadata.isObject) {
                throw CellPackFormatException("cell payload field 'metadata' must be an object")
            }
            val fields = metadata.fields()
            while (fields.hasNext()) {
                val field = fields.next()
                if (!field.value.isTextual) {
                    throw CellPackFormatException(
                        "cell payload metadata '${field.key}' must be a string",
                    )
                }
            }
        }

        return try {
            mapper.treeToValue(node, CellPayload::class.java)
        } catch (error: Exception) {
            val formatError = error.cause as? CellPackFormatException
            throw formatError ?: CellPackFormatException(
                "invalid cell payload: ${error.message}",
                error,
            )
        }
    }

    private fun requireText(node: JsonNode, name: String) {
        val value = node.get(name)
            ?: throw CellPackFormatException("cell payload is missing required field '$name'")
        if (!value.isTextual) {
            throw CellPackFormatException("cell payload field '$name' must be a string")
        }
    }

    private fun requireIntegral(node: JsonNode, name: String, mustFitInt: Boolean = false) {
        val value = node.get(name)
            ?: throw CellPackFormatException("cell payload is missing required field '$name'")
        if (!value.isIntegralNumber) {
            throw CellPackFormatException("cell payload field '$name' must be an integer")
        }
        if (mustFitInt && !value.canConvertToInt()) {
            throw CellPackFormatException("cell payload field '$name' is out of range")
        }
        if (!mustFitInt && !value.canConvertToLong()) {
            throw CellPackFormatException("cell payload field '$name' is out of range")
        }
    }
}
