package org.oncraft.race.demo

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.abs
import kotlin.math.sqrt

/** One point in the imported truck model frame: metres, `+X` right, `+Y` up, `-Z` forward. */
data class RaceManifestPoint(
    val x: Double,
    val y: Double,
    val z: Double,
)

/** Wheel axle described by an exported `wheelModels[]` entry. */
enum class RaceManifestAxle {
    FRONT,
    REAR,
}

/** Wheel side described by an exported `wheelModels[]` entry. */
enum class RaceManifestSide {
    LEFT,
    RIGHT,
}

/** Unit quaternion in `[x, y, z, w]` order, matching the exporter's `wheels[].rotation`. */
data class RaceManifestQuaternion(
    val x: Double,
    val y: Double,
    val z: Double,
    val w: Double,
) {
    companion object {
        val IDENTITY: RaceManifestQuaternion = RaceManifestQuaternion(0.0, 0.0, 0.0, 1.0)
    }
}

/** Axis-aligned bounds of one local model asset in its own model space. */
data class RaceManifestBounds(
    val min: RaceManifestPoint,
    val max: RaceManifestPoint,
) {
    /**
     * Visual wheel-local radius from the vertical bounds (`max(|min.y|, |max.y|)`).
     * The exporter centres wheel models at their axle origin, so the Y extent is the radius.
     */
    val wheelRadius: Double
        get() = maxOf(abs(min.y), abs(max.y))
}

/** One wheel model asset exported by the local manifest. */
data class RaceManifestWheelModel(
    val file: String,
    val axle: RaceManifestAxle,
    val side: RaceManifestSide,
    val bounds: RaceManifestBounds,
)

/** One visual wheel placement from the local manifest, in model-frame metres. */
data class RaceManifestWheel(
    val index: Int,
    val center: RaceManifestPoint,
    val modelFile: String? = null,
    val axle: String? = null,
    val side: String? = null,
    val steered: Boolean = false,
    val rotation: RaceManifestQuaternion = RaceManifestQuaternion.IDENTITY,
)

/**
 * Parsed local-only truck manifest. It maps the exporter's model-frame wheel placements onto
 * the rendered body model so imported wheels stay aligned with that model even when they do not
 * match the physics vehicle's wheel layout.
 *
 * [wheels] carries placements, [wheelModels] maps each `wheelModels[].file` name to its
 * axle/side metadata and model-space bounds, and [sourcePath] is for logging/diagnostics.
 */
data class RaceTruckManifest(
    val wheels: List<RaceManifestWheel>,
    val wheelModels: Map<String, RaceManifestWheelModel> = emptyMap(),
    val sourcePath: String? = null,
) {
    init {
        require(wheels.all { it.index >= 0 }) { "Manifest wheel indices must be non-negative" }
        require(wheels.map { it.index }.toSet().size == wheels.size) {
            "Manifest wheel indices must be unique"
        }
    }

    /** Bounds by `wheelModels[].file`; kept as a convenience view over [wheelModels]. */
    val wheelBounds: Map<String, RaceManifestBounds>
        get() = wheelModels.mapValues { (_, model) -> model.bounds }

    /** Resolved `wheelModels[]` entry for a wheel `model` field (exact filename or basename). */
    fun modelFor(modelFile: String?): RaceManifestWheelModel? = findWheelModel(wheelModels, modelFile)

    /** Bounds for the referenced wheel model, matching either its full path or its filename. */
    fun boundsFor(modelFile: String?): RaceManifestBounds? = modelFor(modelFile)?.bounds
}

/**
 * Reads and validates the optional local truck manifest JSON used with `--truck-manifest`.
 *
 * Requirements:
 * - top-level `wheels` array; each entry needs a finite three-number `center` array;
 *   optional `index` is a unique non-negative integer (defaults to the list position), optional
 *   `steered` is a boolean (defaults to `axle == "front"`), optional `model` must reference a
 *   `wheelModels[]` entry, optional `rotation` is a finite unit quaternion `[x, y, z, w]`
 *   (defaults to `[0, 0, 0, 1]`, tolerance `1e-3`, normalized);
 * - optional `wheelModels` array; each entry requires a non-blank unique `file`, `axle`
 *   (`front`/`rear`), `side` (`left`/`right`) and finite `bounds.min`/`bounds.max` arrays.
 *   Unknown fields are ignored. Invalid JSON, missing/unknown required fields, unknown wheel
 *   model references and unreadable paths throw [RaceModelConfigException] so `:race-demo`
 *   exits with code 2.
 */
object RaceTruckManifestLoader {
    const val QUATERNION_UNIT_TOLERANCE: Double = 1e-3

    private val mapper: ObjectMapper = ObjectMapper()
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)

    fun read(path: String): RaceTruckManifest {
        val trimmedPath = path.trim()
        if (trimmedPath.isEmpty()) {
            throw RaceModelConfigException("truck manifest path is empty")
        }
        val content = try {
            Files.readString(Path.of(trimmedPath))
        } catch (error: Exception) {
            throw RaceModelConfigException(
                "cannot read truck manifest '$trimmedPath': ${error.message ?: error.javaClass.simpleName}",
            )
        }
        return parse(content, sourcePath = trimmedPath)
    }

    fun parse(json: String, sourcePath: String? = null): RaceTruckManifest {
        val where = sourcePath?.let { " '$it'" } ?: ""
        val root = try {
            mapper.readTree(json)
        } catch (error: Exception) {
            invalid(where, error.message ?: error.javaClass.simpleName)
        }
        if (root == null || root.isMissingNode || !root.isObject) {
            invalid(where, "root must be a JSON object")
        }

        val wheelModels = LinkedHashMap<String, RaceManifestWheelModel>()
        val wheelModelsNode = root.get("wheelModels")
        if (wheelModelsNode != null && !wheelModelsNode.isNull) {
            if (!wheelModelsNode.isArray) {
                invalid(where, "`wheelModels` must be an array")
            }
            wheelModelsNode.forEachIndexed { index, node ->
                if (node == null || !node.isObject) {
                    invalid(where, "wheelModels[$index] must be an object")
                }
                val context = "wheelModels[$index]"
                val file = requiredString(node.get("file"), "$context.file", where)
                val axle = parseAxle(node.get("axle"), "$context.axle", where)
                val side = parseSide(node.get("side"), "$context.side", where)
                val boundsNode = node.get("bounds")
                if (boundsNode == null || boundsNode.isNull) {
                    invalid(where, "$context.bounds is required")
                }
                val bounds = parseBounds(boundsNode, "$context.bounds", where)
                if (wheelModels.containsKey(file)) {
                    invalid(where, "duplicate wheelModels file '$file'")
                }
                wheelModels[file] = RaceManifestWheelModel(
                    file = file,
                    axle = axle,
                    side = side,
                    bounds = bounds,
                )
            }
        }

        val wheelsNode = root.get("wheels")
        if (wheelsNode == null || wheelsNode.isNull || !wheelsNode.isArray) {
            invalid(where, "`wheels` must be an array")
        }
        val seenIndices = HashSet<Int>()
        val wheels = ArrayList<RaceManifestWheel>(wheelsNode.size())
        wheelsNode.forEachIndexed { listIndex, node ->
            if (node == null || !node.isObject) {
                invalid(where, "wheels[$listIndex] must be an object")
            }
            val context = "wheels[$listIndex]"
            val index = parseWheelIndex(node.get("index"), listIndex, "$context.index", where)
            if (!seenIndices.add(index)) {
                invalid(where, "duplicate wheel index $index")
            }
            val centerNode = node.get("center")
            if (centerNode == null || centerNode.isNull) {
                invalid(where, "$context.center is required")
            }
            val center = parsePoint(centerNode, "$context.center", where)
            val axle = optionalString(node.get("axle"), "$context.axle", where)
            val steeredNode = node.get("steered")
            val steered = when {
                steeredNode == null || steeredNode.isNull ->
                    axle?.equals("front", ignoreCase = true) == true
                steeredNode.isBoolean -> steeredNode.booleanValue()
                else -> invalid(where, "$context.steered must be a boolean")
            }
            val side = optionalString(node.get("side"), "$context.side", where)
            val modelFile = optionalNonBlankString(node.get("model"), "$context.model", where)
            if (modelFile != null && findWheelModel(wheelModels, modelFile) == null) {
                invalid(
                    where,
                    "$context.model '$modelFile' does not match any wheelModels[].file",
                )
            }
            val rotation = parseQuaternion(node.get("rotation"), "$context.rotation", where)
            wheels += RaceManifestWheel(
                index = index,
                center = center,
                modelFile = modelFile,
                axle = axle,
                side = side,
                steered = steered,
                rotation = rotation,
            )
        }

        return RaceTruckManifest(
            wheels = wheels,
            wheelModels = wheelModels,
            sourcePath = sourcePath,
        )
    }

    private fun parseBounds(node: JsonNode, context: String, where: String): RaceManifestBounds {
        if (!node.isObject) {
            invalid(where, "$context must be an object")
        }
        val minNode = node.get("min")
        if (minNode == null || minNode.isNull) {
            invalid(where, "$context.min is required")
        }
        val maxNode = node.get("max")
        if (maxNode == null || maxNode.isNull) {
            invalid(where, "$context.max is required")
        }
        return RaceManifestBounds(
            min = parsePoint(minNode, "$context.min", where),
            max = parsePoint(maxNode, "$context.max", where),
        )
    }

    private fun parsePoint(node: JsonNode, context: String, where: String): RaceManifestPoint {
        if (!node.isArray || node.size() != 3) {
            invalid(where, "$context must be an array of 3 numbers")
        }
        val values = DoubleArray(3) { index ->
            parseFiniteNumber(node.get(index), "$context[$index]", where)
        }
        return RaceManifestPoint(values[0], values[1], values[2])
    }

    private fun parseQuaternion(node: JsonNode?, context: String, where: String): RaceManifestQuaternion {
        if (node == null || node.isNull) {
            return RaceManifestQuaternion.IDENTITY
        }
        if (!node.isArray || node.size() != 4) {
            invalid(where, "$context must be an array of 4 numbers [x, y, z, w]")
        }
        val values = DoubleArray(4) { index ->
            parseFiniteNumber(node.get(index), "$context[$index]", where)
        }
        val normSquared = values.sumOf { it * it }
        val norm = sqrt(normSquared)
        if (!norm.isFinite() || norm <= 0.0 || abs(norm - 1.0) > QUATERNION_UNIT_TOLERANCE) {
            invalid(where, "$context must be a unit quaternion [x, y, z, w] (norm=$norm)")
        }
        return RaceManifestQuaternion(
            x = values[0] / norm,
            y = values[1] / norm,
            z = values[2] / norm,
            w = values[3] / norm,
        )
    }

    private fun parseFiniteNumber(node: JsonNode?, context: String, where: String): Double {
        if (node == null || !node.isNumber) {
            invalid(where, "$context must be a number")
        }
        val value = node.asDouble()
        if (!value.isFinite()) {
            invalid(where, "$context must be finite")
        }
        return value
    }

    private fun parseAxle(node: JsonNode?, context: String, where: String): RaceManifestAxle =
        when (requiredString(node, context, where).lowercase()) {
            "front" -> RaceManifestAxle.FRONT
            "rear" -> RaceManifestAxle.REAR
            else -> invalid(where, "$context must be \"front\" or \"rear\"")
        }

    private fun parseSide(node: JsonNode?, context: String, where: String): RaceManifestSide =
        when (requiredString(node, context, where).lowercase()) {
            "left" -> RaceManifestSide.LEFT
            "right" -> RaceManifestSide.RIGHT
            else -> invalid(where, "$context must be \"left\" or \"right\"")
        }

    private fun parseWheelIndex(
        node: JsonNode?,
        defaultIndex: Int,
        context: String,
        where: String,
    ): Int {
        if (node == null || node.isNull) {
            return defaultIndex
        }
        if (!node.isIntegralNumber || !node.canConvertToInt()) {
            invalid(where, "$context must be a non-negative integer")
        }
        val value = node.intValue()
        if (value < 0) {
            invalid(where, "$context must be a non-negative integer")
        }
        return value
    }

    private fun requiredString(node: JsonNode?, context: String, where: String): String {
        if (node == null || node.isNull) {
            invalid(where, "$context is required")
        }
        if (!node.isTextual) {
            invalid(where, "$context must be a string")
        }
        val value = node.asText().trim()
        if (value.isEmpty()) {
            invalid(where, "$context must not be blank")
        }
        return value
    }

    private fun optionalNonBlankString(node: JsonNode?, context: String, where: String): String? {
        if (node == null || node.isNull) {
            return null
        }
        return requiredString(node, context, where)
    }

    private fun optionalString(node: JsonNode?, context: String, where: String): String? {
        if (node == null || node.isNull) {
            return null
        }
        if (!node.isTextual) {
            invalid(where, "$context must be a string")
        }
        return node.asText().trim().takeIf { it.isNotEmpty() }
    }

    private fun invalid(where: String, detail: String): Nothing =
        throw RaceModelConfigException("invalid truck manifest$where: $detail")
}

private fun findWheelModel(
    wheelModels: Map<String, RaceManifestWheelModel>,
    modelFile: String?,
): RaceManifestWheelModel? {
    if (modelFile.isNullOrBlank()) {
        return null
    }
    wheelModels[modelFile]?.let { return it }
    val fileName = baseName(modelFile)
    wheelModels[fileName]?.let { return it }
    return wheelModels.entries
        .firstOrNull { (file, _) -> baseName(file) == fileName }
        ?.value
}

private fun baseName(path: String): String = path.substringAfterLast('/').substringAfterLast('\\')
