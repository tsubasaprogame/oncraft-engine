package org.oncraft.race.demo

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import java.nio.file.Files
import java.nio.file.Path

/**
 * Parsed local-only world manifest emitted by the world exporter next to the
 * exported GLB. Coordinates are in the exported model frame (metres, `+Y` up),
 * relative to [origin]; [bounds] describes the exported geometry extents.
 *
 * [file] is the exported GLB filename recorded by the exporter. When the model
 * path is omitted on the command line, `:race-demo` looks for the cooked sibling
 * `<file-stem>.ocpk` next to [sourcePath] first and falls back to [file].
 */
data class RaceWorldManifest(
    val file: String,
    val name: String? = null,
    val origin: RaceManifestPoint? = null,
    val bounds: RaceManifestBounds? = null,
    val center: RaceManifestPoint? = null,
    val radius: Double? = null,
    val classes: List<String> = emptyList(),
    val draws: Int? = null,
    val triangles: Int? = null,
    val vertices: Int? = null,
    val materials: Int? = null,
    val textures: Int? = null,
    val maxTexture: Int? = null,
    val sourcePath: String? = null,
) {
    /** Resolved local runtime model path when [RaceWorldConfig.model] was supplied explicitly. */
    val manifestPath: String?
        get() = sourcePath
}

/**
 * Reads and validates the optional local world manifest JSON used with
 * `--world-manifest`.
 *
 * Required fields:
 * - `file`: non-blank exported model filename;
 * - `origin`: finite three-number array `[x, y, z]`;
 * - `bounds`: object with finite three-number `min` and `max` arrays and
 *   `min[i] <= max[i]` on every axis.
 *
 * Optional fields: `name`, `center`, `radius`, `classes`, `draws`, `triangles`,
 * `vertices`, `materials`, `textures`, `maxTexture`. Unknown fields are ignored.
 * Invalid JSON, missing/unknown bad fields and unreadable paths throw
 * [RaceModelConfigException] so `:race-demo` exits with code 2.
 */
object RaceWorldManifestLoader {
    private val mapper: ObjectMapper = ObjectMapper()
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)

    fun read(path: String): RaceWorldManifest {
        val trimmedPath = path.trim()
        if (trimmedPath.isEmpty()) {
            throw RaceModelConfigException("world manifest path is empty")
        }
        val content = try {
            Files.readString(Path.of(trimmedPath))
        } catch (error: Exception) {
            throw RaceModelConfigException(
                "cannot read world manifest '$trimmedPath': ${error.message ?: error.javaClass.simpleName}",
            )
        }
        return parse(content, sourcePath = trimmedPath)
    }

    /**
     * Resolves the local runtime model path for a loaded [manifest] when no
     * explicit model path was supplied: looks for the cooked sibling
     * `<file-stem>.ocpk` next to the manifest first, then falls back to the
     * manifest's own [RaceWorldManifest.file] next to the manifest.
     *
     * Throws [RaceModelConfigException] if the manifest has no source path or
     * neither candidate exists.
     */
    fun resolveModelPath(manifest: RaceWorldManifest): String {
        val source = manifest.sourcePath?.trim()
        if (source.isNullOrEmpty()) {
            throw RaceModelConfigException(
                "world manifest has no source path; supply the world model path explicitly",
            )
        }
        val manifestFile = Path.of(source)
        val parent = manifestFile.toAbsolutePath().parent ?: Path.of(".").toAbsolutePath()
        val fileName = Path.of(manifest.file).fileName?.toString() ?: manifest.file
        val dot = fileName.lastIndexOf('.')
        val stem = if (dot > 0) fileName.substring(0, dot) else fileName
        val cooked = parent.resolve("$stem.ocpk").normalize()
        if (Files.isRegularFile(cooked)) {
            return cooked.toString()
        }
        val fallback = parent.resolve(manifest.file).normalize()
        if (Files.isRegularFile(fallback)) {
            return fallback.toString()
        }
        throw RaceModelConfigException(
            "world model for manifest '$source' not found: expected '$cooked' or '$fallback'",
        )
    }

    fun parse(json: String, sourcePath: String? = null): RaceWorldManifest {
        val where = sourcePath?.let { " '$it'" } ?: ""
        val root = try {
            mapper.readTree(json)
        } catch (error: Exception) {
            invalid(where, error.message ?: error.javaClass.simpleName)
        }
        if (root == null || root.isMissingNode || !root.isObject) {
            invalid(where, "root must be a JSON object")
        }

        val file = requiredString(root.get("file"), "file", where)
        val name = optionalNonBlankString(root.get("name"), "name", where)
        val originNode = root.get("origin")
        if (originNode == null || originNode.isNull) {
            invalid(where, "`origin` is required")
        }
        val origin = parsePoint(originNode, "origin", where)
        val boundsNode = root.get("bounds")
        if (boundsNode == null || boundsNode.isNull) {
            invalid(where, "`bounds` is required")
        }
        val bounds = parseBounds(boundsNode, "bounds", where)
        validateBounds(bounds, "bounds", where)

        val center = root.get("center")?.takeUnless { it.isNull }?.let { node ->
            parsePoint(node, "center", where)
        }
        val radius = optionalFiniteNumber(root.get("radius"), "radius", where)?.also { value ->
            if (value <= 0.0) {
                invalid(where, "`radius` must be positive")
            }
        }
        val classes = parseClasses(root.get("classes"), where)
        return RaceWorldManifest(
            file = file,
            name = name,
            origin = origin,
            bounds = bounds,
            center = center,
            radius = radius,
            classes = classes,
            draws = optionalNonNegativeInt(root.get("draws"), "draws", where),
            triangles = optionalNonNegativeInt(root.get("triangles"), "triangles", where),
            vertices = optionalNonNegativeInt(root.get("vertices"), "vertices", where),
            materials = optionalNonNegativeInt(root.get("materials"), "materials", where),
            textures = optionalNonNegativeInt(root.get("textures"), "textures", where),
            maxTexture = optionalNonNegativeInt(root.get("maxTexture"), "maxTexture", where),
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

    private fun validateBounds(bounds: RaceManifestBounds, context: String, where: String) {
        if (bounds.min.x > bounds.max.x || bounds.min.y > bounds.max.y || bounds.min.z > bounds.max.z) {
            invalid(where, "$context.min must not exceed $context.max on any axis")
        }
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

    private fun parseClasses(node: JsonNode?, where: String): List<String> {
        if (node == null || node.isNull) {
            return emptyList()
        }
        if (!node.isArray) {
            invalid(where, "`classes` must be an array of strings")
        }
        val classes = ArrayList<String>(node.size())
        node.forEachIndexed { index, item ->
            classes += requiredString(item, "classes[$index]", where)
        }
        return classes
    }

    private fun optionalFiniteNumber(node: JsonNode?, context: String, where: String): Double? {
        if (node == null || node.isNull) {
            return null
        }
        return parseFiniteNumber(node, context, where)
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

    private fun optionalNonNegativeInt(node: JsonNode?, context: String, where: String): Int? {
        if (node == null || node.isNull) {
            return null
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
            invalid(where, "`$context` is required")
        }
        if (!node.isTextual) {
            invalid(where, "`$context` must be a string")
        }
        val value = node.asText().trim()
        if (value.isEmpty()) {
            invalid(where, "`$context` must not be blank")
        }
        return value
    }

    private fun optionalNonBlankString(node: JsonNode?, context: String, where: String): String? {
        if (node == null || node.isNull) {
            return null
        }
        return requiredString(node, context, where)
    }

    private fun invalid(where: String, detail: String): Nothing =
        throw RaceModelConfigException("invalid world manifest$where: $detail")
}
