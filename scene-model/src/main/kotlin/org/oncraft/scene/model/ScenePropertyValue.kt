package org.oncraft.scene.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.JsonNodeFactory
import com.fasterxml.jackson.databind.node.ObjectNode
import org.oncraft.core.asset.AssetRef

/**
 * Explicit type tag of a scene property value.
 *
 * The tag is part of the document so an inspector, a migration or an external
 * tool can understand the value without JVM reflection and without guessing
 * from the shape of [ScenePropertyValue.value].
 */
enum class SceneValueType {
    FLOAT,
    INT,
    BOOL,
    STRING,
    ENUM,
    VECTOR3,
    ASSET,
    ;

    /** Whether [value] carries a well-formed payload for this type. */
    fun accepts(value: ScenePropertyValue): Boolean {
        if (value.type != this) return false
        val node = value.value ?: return false
        return when (this) {
            FLOAT -> node.isNumber && node.asDouble().isFinite()
            INT -> node.isIntegralNumber
            BOOL -> node.isBoolean
            STRING, ENUM -> node.isTextual
            VECTOR3 -> {
                val x = node.get("x") ?: return false
                val y = node.get("y") ?: return false
                val z = node.get("z") ?: return false
                x.isNumber && y.isNumber && z.isNumber &&
                    x.asDouble().isFinite() && y.asDouble().isFinite() && z.asDouble().isFinite()
            }
            ASSET -> node.isObject &&
                (node.get("custom") == null || node.get("custom").isNull || node.get("custom").isTextual) &&
                (node.get("standard") == null || node.get("standard").isNull || node.get("standard").isTextual)
        }
    }
}

/**
 * A typed property value inside a [SceneComponent].
 *
 * The payload is a [JsonNode] so unknown future value shapes can be tolerated,
 * while [type] keeps the common cases strongly described. Use the factory
 * helpers instead of constructing nodes by hand.
 */
data class ScenePropertyValue @JsonCreator constructor(
    @JsonProperty("type") val type: SceneValueType = SceneValueType.STRING,
    @JsonProperty("value") val value: JsonNode? = null,
) {
    @get:JsonIgnore
    val number: Double?
        get() = value?.takeIf { (type == SceneValueType.FLOAT || type == SceneValueType.INT) && it.isNumber }
            ?.asDouble()

    @get:JsonIgnore
    val integer: Int?
        get() = value?.takeIf { type == SceneValueType.INT && it.isIntegralNumber }?.asInt()

    @get:JsonIgnore
    val boolean: Boolean?
        get() = value?.takeIf { type == SceneValueType.BOOL && it.isBoolean }?.asBoolean()

    @get:JsonIgnore
    val text: String?
        get() = value?.takeIf {
            (type == SceneValueType.STRING || type == SceneValueType.ENUM) && it.isTextual
        }?.asText()

    @get:JsonIgnore
    val vector: SceneVector3?
        get() {
            val node = value ?: return null
            if (type != SceneValueType.VECTOR3 || !node.isObject) return null
            val x = node.get("x")?.takeIf { it.isNumber }?.asDouble() ?: return null
            val y = node.get("y")?.takeIf { it.isNumber }?.asDouble() ?: return null
            val z = node.get("z")?.takeIf { it.isNumber }?.asDouble() ?: return null
            return SceneVector3(x, y, z)
        }

    @get:JsonIgnore
    val assetRef: AssetRef?
        get() {
            val node = value ?: return null
            if (type != SceneValueType.ASSET || !node.isObject) return null
            return AssetRef(
                custom = node.get("custom")?.takeUnless { it.isNull }?.asText(),
                standard = node.get("standard")?.takeUnless { it.isNull }?.asText(),
            )
        }

    /** Whether the payload matches the declared [type]. */
    fun isValid(): Boolean = type.accepts(this)

    companion object {
        private val nodes: JsonNodeFactory = JsonNodeFactory.instance

        fun float(value: Double): ScenePropertyValue =
            ScenePropertyValue(SceneValueType.FLOAT, nodes.numberNode(value))

        fun integer(value: Int): ScenePropertyValue =
            ScenePropertyValue(SceneValueType.INT, nodes.numberNode(value))

        fun boolean(value: Boolean): ScenePropertyValue =
            ScenePropertyValue(SceneValueType.BOOL, nodes.booleanNode(value))

        fun string(value: String): ScenePropertyValue =
            ScenePropertyValue(SceneValueType.STRING, nodes.textNode(value))

        fun enumValue(value: String): ScenePropertyValue =
            ScenePropertyValue(SceneValueType.ENUM, nodes.textNode(value))

        fun vector(x: Double, y: Double, z: Double): ScenePropertyValue =
            ScenePropertyValue(SceneValueType.VECTOR3, vectorNode(x, y, z))

        fun vector(value: SceneVector3): ScenePropertyValue =
            vector(value.x, value.y, value.z)

        fun asset(ref: AssetRef): ScenePropertyValue =
            ScenePropertyValue(SceneValueType.ASSET, assetNode(ref))

        private fun vectorNode(x: Double, y: Double, z: Double): ObjectNode =
            nodes.objectNode()
                .put("x", x)
                .put("y", y)
                .put("z", z)

        private fun assetNode(ref: AssetRef): ObjectNode {
            val node = nodes.objectNode()
            if (ref.custom != null) node.put("custom", ref.custom)
            if (ref.standard != null) node.put("standard", ref.standard)
            return node
        }
    }
}
