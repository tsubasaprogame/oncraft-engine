package org.oncraft.render.lwjgl

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path

data class ModelData(
    val modelId: String,
    val bounds: ModelBounds,
    val primitives: List<PrimitiveData>,
)

data class ModelBounds(val center: List<Float>, val radius: Float)

data class PrimitiveData(
    val vertices: FloatArray,
    val indices: IntArray,
    val material: MaterialData,
)

data class MaterialData(
    val baseColorFactor: List<Float> = listOf(1f, 1f, 1f, 1f),
    val baseColorTexture: String? = null,
    val alphaMode: String = "OPAQUE",
    val alphaCutoff: Float = 0.5f,
)

object ModelAssetLoader {
    private val mapper: ObjectMapper = jacksonObjectMapper()
        .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)

    fun load(modelId: String, resourceRoot: String = "models"): ModelData {
        require(modelId.matches(Regex("[a-z0-9][a-z0-9_-]*"))) { "Invalid model ID" }
        val manifestBytes = readResource(resourceRoot, modelId, "manifest.json")
        val manifest = mapper.readTree(manifestBytes)
        require(manifest.path("formatVersion").asInt(-1) == 1) { "Unsupported model manifest version" }
        require(manifest.path("modelId").asText() == modelId) { "Model ID mismatch" }
        val geometryName = manifest.path("geometry").asText("geometry.bin")
        require(geometryName == "geometry.bin") { "Unexpected geometry resource" }
        val boundsNode = required(manifest, "bounds")
        val center = floatList(boundsNode, "center", 3)
        val radius = boundsNode.path("radius").let { if (it.isNumber) it.floatValue() else Float.NaN }
        require(center.all { it.isFinite() } && radius.isFinite() && radius > 0f) { "Invalid model bounds" }
        val binary = ByteBuffer.wrap(readResource(resourceRoot, modelId, geometryName))
            .order(ByteOrder.LITTLE_ENDIAN)
        require(binary.remaining() >= 8) { "Truncated model header" }
        require(binary.get() == 'O'.code.toByte() && binary.get() == 'C'.code.toByte() &&
            binary.get() == 'M'.code.toByte() && binary.get() == '1'.code.toByte()) { "Missing OCM1 magic" }
        val primitiveCount = binary.int
        val primitiveNodes = manifest.path("primitives")
        require(primitiveCount >= 0 && primitiveNodes.isArray && primitiveNodes.size() == primitiveCount) {
            "Primitive count mismatch"
        }
        val primitives = ArrayList<PrimitiveData>(primitiveCount)
        repeat(primitiveCount) { index ->
            require(binary.remaining() >= 8) { "Truncated primitive header" }
            val vertexCount = binary.int
            val indexCount = binary.int
            require(vertexCount > 0 && indexCount > 0 && indexCount % 3 == 0) { "Invalid primitive counts" }
            require(vertexCount <= binary.remaining() / 32) { "Truncated vertex data" }
            val vertices = FloatArray(vertexCount * 8)
            repeat(vertices.size) { vertices[it] = binary.float }
            require(vertices.all { it.isFinite() }) { "Non-finite vertex data" }
            require(indexCount <= binary.remaining() / 4) { "Truncated index data" }
            val indices = IntArray(indexCount)
            repeat(indexCount) { offset ->
                val value = binary.int
                require(value in 0 until vertexCount) { "Vertex index out of range" }
                indices[offset] = value
            }
            primitives += PrimitiveData(vertices, indices, material(required(primitiveNodes[index], "material")))
        }
        require(!binary.hasRemaining()) { "Trailing model data" }
        return ModelData(modelId, ModelBounds(center, radius), primitives.toList())
    }

    private fun material(node: JsonNode): MaterialData {
        val factor = if (node.has("baseColorFactor")) floatList(node, "baseColorFactor", 4)
        else listOf(1f, 1f, 1f, 1f)
        require(factor.all { it.isFinite() }) { "Invalid base color factor" }
        val alphaCutoff = node.path("alphaCutoff").let { if (it.isNumber) it.floatValue() else 0.5f }
        require(alphaCutoff.isFinite()) { "Invalid alpha cutoff" }
        val texture = node.path("baseColorTexture").takeIf { it.isTextual }?.asText()
        require(texture == null || texture.matches(Regex("basecolor-[0-9]+\\.(png|jpg)"))) {
            "Unexpected base color resource"
        }
        return MaterialData(factor, texture, node.path("alphaMode").asText("OPAQUE"), alphaCutoff)
    }

    private fun required(node: JsonNode, name: String): JsonNode =
        node.path(name).takeIf { !it.isMissingNode && !it.isNull } ?: throw IllegalArgumentException("Missing $name")

    private fun floatList(node: JsonNode, name: String, size: Int): List<Float> {
        val values = required(node, name)
        require(values.isArray && values.size() == size) { "Invalid $name" }
        return values.map { it.let { if (it.isNumber) it.floatValue() else Float.NaN } }
    }

    private fun readResource(root: String, modelId: String, name: String): ByteArray {
        val path = Path.of(root)
        if (path.isAbsolute || Files.exists(path)) {
            return Files.readAllBytes(path.resolve(modelId).resolve(name))
        }
        val resource = "$root/$modelId/$name"
        val stream: InputStream = Thread.currentThread().contextClassLoader.getResourceAsStream(resource)
            ?: ModelAssetLoader::class.java.classLoader.getResourceAsStream(resource)
            ?: throw IllegalArgumentException("Missing model resource: $resource")
        return stream.use { it.readBytes() }
    }
}
