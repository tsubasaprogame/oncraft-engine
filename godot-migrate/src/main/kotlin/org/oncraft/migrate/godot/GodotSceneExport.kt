package org.oncraft.migrate.godot

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonPropertyOrder
import com.fasterxml.jackson.core.util.DefaultIndenter
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Comparator
import java.util.TreeMap
import java.util.concurrent.TimeUnit

/** Stable scene-export status values used in the manifest and report. */
object SceneExportStatus {
    const val DISABLED: String = "disabled"
    const val SKIPPED: String = "skipped"
    const val SUCCEEDED: String = "succeeded"
    const val PARTIAL: String = "partial"
    const val FAILED: String = "failed"
}

/** Stable warning codes emitted by the optional Godot scene export. */
object SceneExportWarningCodes {
    const val GODOT_NOT_FOUND: String = "GODOT_NOT_FOUND"
    const val GODOT_EXECUTION_FAILED: String = "GODOT_EXECUTION_FAILED"
    const val GODOT_EXIT_NONZERO: String = "GODOT_EXIT_NONZERO"
    const val GODOT_MANIFEST_MISSING: String = "GODOT_MANIFEST_MISSING"
    const val GODOT_MANIFEST_INVALID: String = "GODOT_MANIFEST_INVALID"
    const val SCENE_EXPORT_FAILED: String = "SCENE_EXPORT_FAILED"
    const val GLB_MISSING: String = "GLB_MISSING"
    const val GLB_UNREADABLE: String = "GLB_UNREADABLE"
    const val OUTPUT_WRITE_FAILED: String = "OUTPUT_WRITE_FAILED"
}

@JsonPropertyOrder("code", "file", "message")
data class SceneExportWarning(
    val code: String,
    val file: String? = null,
    val message: String,
)

/** Local transform of an exported Node3D; arrays are [x, y, z] and rotation is in degrees. */
@JsonPropertyOrder("position", "rotation", "scale")
data class SceneExportTransform(
    val position: List<Double> = emptyList(),
    val rotation: List<Double> = emptyList(),
    val scale: List<Double> = emptyList(),
)

@JsonPropertyOrder("path", "name", "type", "transform")
@JsonInclude(JsonInclude.Include.NON_NULL)
data class SceneExportNode(
    val path: String,
    val name: String,
    val type: String,
    val transform: SceneExportTransform? = null,
)

@JsonPropertyOrder(
    "path",
    "type",
    "color",
    "energy",
    "shadow",
    "range",
    "attenuation",
    "angle",
    "angleAttenuation",
    "skyMode",
)
data class SceneExportLight(
    val path: String,
    val type: String,
    val color: List<Double> = emptyList(),
    val energy: Double? = null,
    val shadow: Boolean? = null,
    val range: Double? = null,
    val attenuation: Double? = null,
    val angle: Double? = null,
    val angleAttenuation: Double? = null,
    val skyMode: Int? = null,
)

@JsonPropertyOrder("path", "type", "projection", "fov", "near", "far", "current", "size")
data class SceneExportCamera(
    val path: String,
    val type: String,
    val projection: String? = null,
    val fov: Double? = null,
    val near: Double? = null,
    val far: Double? = null,
    val current: Boolean? = null,
    val size: Double? = null,
)

@JsonPropertyOrder("node", "path", "type")
data class SceneExportScript(
    val node: String,
    val path: String,
    val type: String? = null,
)

@JsonPropertyOrder(
    "node",
    "body",
    "bodyType",
    "shape",
    "supported",
    "disabled",
    "parameters",
    "note",
)
data class SceneExportCollision(
    val node: String,
    val body: String? = null,
    val bodyType: String? = null,
    val shape: String,
    val supported: Boolean = false,
    val disabled: Boolean? = null,
    val parameters: Map<String, Any?> = emptyMap(),
    val note: String? = null,
)

@JsonPropertyOrder("path", "type", "reason")
data class SceneExportUnsupportedNode(
    val path: String,
    val type: String,
    val reason: String,
)

@JsonPropertyOrder("id", "type", "path", "external", "reason")
data class SceneExportUnsupportedResource(
    val id: String,
    val type: String,
    val path: String? = null,
    val external: Boolean,
    val reason: String,
)

@JsonPropertyOrder(
    "name",
    "alphaMode",
    "doubleSided",
    "hasBaseColorFactor",
    "hasBaseColorTexture",
    "hasMetallicRoughnessTexture",
    "hasNormalTexture",
    "hasEmissiveTexture",
    "extensions",
)
data class SceneExportGltfMaterial(
    val name: String? = null,
    val alphaMode: String? = null,
    val doubleSided: Boolean = false,
    val hasBaseColorFactor: Boolean = false,
    val hasBaseColorTexture: Boolean = false,
    val hasMetallicRoughnessTexture: Boolean = false,
    val hasNormalTexture: Boolean = false,
    val hasEmissiveTexture: Boolean = false,
    val extensions: List<String> = emptyList(),
)

@JsonPropertyOrder("name", "mimeType", "embedded", "uri", "bytes")
data class SceneExportGltfImage(
    val name: String? = null,
    val mimeType: String? = null,
    val embedded: Boolean = false,
    val uri: String? = null,
    val bytes: Int? = null,
)

@JsonPropertyOrder("name", "type")
data class SceneExportGltfLight(
    val name: String? = null,
    val type: String? = null,
)

@JsonPropertyOrder(
    "assetVersion",
    "nodeCount",
    "meshCount",
    "cameraCount",
    "materialCount",
    "textureCount",
    "imageCount",
    "lightCount",
    "materials",
    "images",
    "lights",
    "extensionsUsed",
)
data class SceneExportGltfSummary(
    val assetVersion: String? = null,
    val nodeCount: Int = 0,
    val meshCount: Int = 0,
    val cameraCount: Int = 0,
    val materialCount: Int = 0,
    val textureCount: Int = 0,
    val imageCount: Int = 0,
    val lightCount: Int = 0,
    val materials: List<SceneExportGltfMaterial> = emptyList(),
    val images: List<SceneExportGltfImage> = emptyList(),
    val lights: List<SceneExportGltfLight> = emptyList(),
    val extensionsUsed: List<String> = emptyList(),
)

@JsonPropertyOrder(
    "path",
    "status",
    "glb",
    "error",
    "rootType",
    "nodeCount",
    "nodeTypes",
    "nodes",
    "lights",
    "cameras",
    "scripts",
    "collisionHints",
    "gltf",
    "unsupportedNodes",
    "unsupportedResources",
    "warnings",
)
data class SceneExportScene(
    val path: String,
    val status: String,
    val glb: String? = null,
    val error: String? = null,
    val rootType: String? = null,
    val nodeCount: Int = 0,
    val nodeTypes: List<SceneTypeCount> = emptyList(),
    val nodes: List<SceneExportNode> = emptyList(),
    val lights: List<SceneExportLight> = emptyList(),
    val cameras: List<SceneExportCamera> = emptyList(),
    val scripts: List<SceneExportScript> = emptyList(),
    val collisionHints: List<SceneExportCollision> = emptyList(),
    val gltf: SceneExportGltfSummary? = null,
    val unsupportedNodes: List<SceneExportUnsupportedNode> = emptyList(),
    val unsupportedResources: List<SceneExportUnsupportedResource> = emptyList(),
    val warnings: List<SceneExportWarning> = emptyList(),
)

/** Deterministic exported-scene manifest written to `<out>/manifest.json`. */
@JsonPropertyOrder("format", "version", "godotVersion", "scenes")
data class GodotSceneExportManifest(
    val format: String = FORMAT,
    val version: Int = VERSION,
    val godotVersion: String? = null,
    val scenes: List<SceneExportScene> = emptyList(),
) {
    companion object {
        const val FORMAT: String = "oncraft.godot-scene-export"
        const val VERSION: Int = 1
    }
}

/** Additive report block describing the optional headless Godot scene export. */
@JsonPropertyOrder(
    "enabled",
    "status",
    "message",
    "outputDirectory",
    "godotVersion",
    "manifest",
    "scenesRequested",
    "scenesExported",
    "scenesFailed",
    "totalNodes",
    "totalLights",
    "totalCameras",
    "totalScripts",
    "totalCollisionHints",
    "totalMaterials",
    "totalImages",
    "nodeTypes",
    "scenes",
    "warnings",
)
data class SceneExportReport(
    val enabled: Boolean,
    val status: String,
    val message: String? = null,
    val outputDirectory: String? = null,
    val godotVersion: String? = null,
    val manifest: String? = null,
    val scenesRequested: Int = 0,
    val scenesExported: Int = 0,
    val scenesFailed: Int = 0,
    val totalNodes: Int = 0,
    val totalLights: Int = 0,
    val totalCameras: Int = 0,
    val totalScripts: Int = 0,
    val totalCollisionHints: Int = 0,
    val totalMaterials: Int = 0,
    val totalImages: Int = 0,
    val nodeTypes: List<SceneTypeCount> = emptyList(),
    val scenes: List<SceneExportScene> = emptyList(),
    val warnings: List<SceneExportWarning> = emptyList(),
) {
    companion object {
        fun disabled(): SceneExportReport = SceneExportReport(
            enabled = false,
            status = SceneExportStatus.DISABLED,
        )

        fun skipped(message: String, outputDirectory: String? = null): SceneExportReport =
            SceneExportReport(
                enabled = true,
                status = SceneExportStatus.SKIPPED,
                message = message,
                outputDirectory = outputDirectory,
            )
    }
}

data class SceneExportOutcome(
    val report: SceneExportReport,
    val manifest: GodotSceneExportManifest? = null,
)

/** Injectable process request so tests never need a real Godot installation. */
data class GodotProcessRequest(
    val executable: Path,
    val arguments: List<String>,
    val workingDirectory: Path,
    val timeoutSeconds: Long = DefaultGodotProcessRunner.DEFAULT_TIMEOUT_SECONDS,
)

data class GodotProcessResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
)

fun interface GodotProcessRunner {
    fun run(request: GodotProcessRequest): GodotProcessResult
}

object DefaultGodotProcessRunner : GodotProcessRunner {
    const val DEFAULT_TIMEOUT_SECONDS: Long = 120

    override fun run(request: GodotProcessRequest): GodotProcessResult {
        val outFile = Files.createTempFile("oncraft-godot-", ".out")
        val errFile = Files.createTempFile("oncraft-godot-", ".err")
        try {
            val command = ArrayList<String>()
            command += request.executable.toString()
            command += request.arguments
            val builder = ProcessBuilder(command)
            builder.directory(request.workingDirectory.toFile())
            builder.redirectOutput(outFile.toFile())
            builder.redirectError(errFile.toFile())
            val process = builder.start()
            val finished = process.waitFor(request.timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                process.waitFor(5, TimeUnit.SECONDS)
                val stdout = readTextOrEmpty(outFile)
                val stderr = readTextOrEmpty(errFile)
                val timeoutMessage = "Godot process timed out after ${request.timeoutSeconds}s"
                return GodotProcessResult(
                    exitCode = -1,
                    stdout = stdout,
                    stderr = if (stderr.isBlank()) timeoutMessage else "$stderr\n$timeoutMessage",
                )
            }
            return GodotProcessResult(
                exitCode = process.exitValue(),
                stdout = readTextOrEmpty(outFile),
                stderr = readTextOrEmpty(errFile),
            )
        } finally {
            runCatching { Files.deleteIfExists(outFile) }
            runCatching { Files.deleteIfExists(errFile) }
        }
    }

    private fun readTextOrEmpty(path: Path): String = try {
        if (Files.isRegularFile(path)) Files.readString(path, Charsets.UTF_8) else ""
    } catch (_: Exception) {
        ""
    }
}

@JsonPropertyOrder("path", "glb")
internal data class GodotExportRequestScene(val path: String, val glb: String)

@JsonPropertyOrder("format", "version", "outputDirectory", "manifestPath", "scenes")
internal data class GodotExportRequest(
    val format: String = GodotExportInvocation.REQUEST_FORMAT,
    val version: Int = GodotExportInvocation.REQUEST_VERSION,
    val outputDirectory: String,
    val manifestPath: String,
    val scenes: List<GodotExportRequestScene>,
)

internal object GodotExportInvocation {
    const val SCRIPT_RESOURCE_PATH: String = "/godot/godot_scene_export.gd"
    const val REQUEST_FORMAT: String = "oncraft.godot-export-request"
    const val REQUEST_VERSION: Int = 1

    fun loadScriptResource(): String {
        val stream = GodotExportInvocation::class.java.getResourceAsStream(SCRIPT_RESOURCE_PATH)
            ?: error("Missing bundled Godot export script resource $SCRIPT_RESOURCE_PATH")
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    fun arguments(
        projectDirectory: Path,
        scriptFile: Path,
        requestFile: Path,
    ): List<String> = listOf(
        "--headless",
        "--path",
        projectDirectory.toAbsolutePath().normalize().toString(),
        "--script",
        scriptFile.toAbsolutePath().normalize().toString(),
        "--",
        "--request",
        requestFile.toAbsolutePath().normalize().toString(),
    )

    /** Maps `scenes/foo.tscn` to `scenes/foo.glb`, preserving relative directories. */
    fun glbRelativeFor(scenePath: String): String {
        val normalized = scenePath.replace('\\', '/')
        val stem = if (normalized.lowercase().endsWith(".tscn")) {
            normalized.dropLast(5)
        } else {
            normalized
        }
        return "$stem.glb"
    }
}

internal object GodotExecutableResolver {
    fun resolve(
        raw: Path,
        pathValue: String? = System.getenv("PATH"),
        windows: Boolean = System.getProperty("os.name").lowercase().contains("win"),
    ): Path? {
        val text = raw.toString().trim()
        if (text.isEmpty()) return null
        if (Files.isRegularFile(raw)) return raw.toAbsolutePath().normalize()
        val hasSeparator = text.contains('/') || text.contains('\\') || raw.isAbsolute
        if (hasSeparator) return null
        val pathText = pathValue ?: return null
        val names = LinkedHashSet<String>()
        names += text
        if (windows) {
            names += "$text.exe"
            names += "$text.bat"
            names += "$text.cmd"
        }
        for (entry in pathText.split(File.pathSeparatorChar)) {
            val trimmed = entry.trim()
            if (trimmed.isEmpty()) continue
            val directory = runCatching { Path.of(trimmed) }.getOrNull() ?: continue
            for (name in names) {
                val candidate = directory.resolve(name)
                if (Files.isRegularFile(candidate)) return candidate.toAbsolutePath().normalize()
            }
        }
        return null
    }
}

internal object AtomicBinaryFile {
    fun copy(source: Path, target: Path) {
        val absolute = target.toAbsolutePath().normalize()
        absolute.parent?.let { Files.createDirectories(it) }
        val temporary = absolute.resolveSibling(absolute.fileName.toString() + ".tmp")
        try {
            Files.copy(source, temporary, StandardCopyOption.REPLACE_EXISTING)
            try {
                Files.move(
                    temporary,
                    absolute,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, absolute, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (error: Exception) {
            runCatching { Files.deleteIfExists(temporary) }
            throw error
        }
    }
}

/** Reads the JSON chunk of a binary glTF 2.0 (`.glb`) file to report carried materials/images. */
internal object GltfGlbReader {
    private const val GLB_MAGIC: Int = 0x46546C67
    private const val CHUNK_JSON: Int = 0x4E4F534A

    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())

    fun summarize(bytes: ByteArray): SceneExportGltfSummary? {
        if (bytes.size < 20) return null
        return try {
            val header = ByteBuffer.wrap(bytes, 0, 12).order(ByteOrder.LITTLE_ENDIAN)
            if (header.int != GLB_MAGIC) return null
            val version = header.int
            if (version != 2) return null
            val totalLength = header.int
            if (totalLength < 20 || totalLength > bytes.size) return null

            var offset = 12
            var jsonBytes: ByteArray? = null
            while (offset + 8 <= totalLength) {
                val chunkHeader = ByteBuffer.wrap(bytes, offset, 8).order(ByteOrder.LITTLE_ENDIAN)
                val chunkLength = chunkHeader.int
                val chunkType = chunkHeader.int
                offset += 8
                if (chunkLength < 0 || offset + chunkLength > totalLength) return null
                if (chunkType == CHUNK_JSON && jsonBytes == null) {
                    jsonBytes = bytes.copyOfRange(offset, offset + chunkLength)
                }
                offset += chunkLength
            }

            val jsonText = jsonBytes
                ?.toString(Charsets.UTF_8)
                ?.trimEnd('\u0000', ' ', '\n', '\r', '\t')
                ?: return null
            if (jsonText.isBlank()) return null
            val root = mapper.readTree(jsonText)
            if (root == null || !root.isObject) return null

            val materials = arrayElements(root, "materials").map { node ->
                val pbr = node.get("pbrMetallicRoughness")
                var extensions = emptyList<String>()
                val extensionsNode = node.get("extensions")
                if (extensionsNode != null && extensionsNode.isObject) {
                    val names = ArrayList<String>()
                    val iterator = extensionsNode.fieldNames()
                    while (iterator.hasNext()) names += iterator.next()
                    extensions = names.sorted()
                }
                SceneExportGltfMaterial(
                    name = node.textOrNull("name"),
                    alphaMode = node.textOrNull("alphaMode") ?: "OPAQUE",
                    doubleSided = node.get("doubleSided")?.asBoolean(false) ?: false,
                    hasBaseColorFactor = pbr?.has("baseColorFactor") == true,
                    hasBaseColorTexture = pbr?.has("baseColorTexture") == true,
                    hasMetallicRoughnessTexture = pbr?.has("metallicRoughnessTexture") == true,
                    hasNormalTexture = node.has("normalTexture"),
                    hasEmissiveTexture = node.has("emissiveTexture"),
                    extensions = extensions,
                )
            }

            val bufferViews = root.get("bufferViews")?.takeIf { it.isArray }
            val images = arrayElements(root, "images").map { node ->
                val bufferViewIndex = node.get("bufferView")
                    ?.takeIf { it.isIntegralNumber }
                    ?.asInt()
                val uri = node.textOrNull("uri")
                val embedded = bufferViewIndex != null || (uri?.startsWith("data:") == true)
                val byteLength = bufferViewIndex?.let { index ->
                    if (bufferViews != null && index >= 0 && index < bufferViews.size()) {
                        bufferViews.get(index).get("byteLength")?.takeIf { it.isIntegralNumber }?.asInt()
                    } else {
                        null
                    }
                }
                SceneExportGltfImage(
                    name = node.textOrNull("name"),
                    mimeType = node.textOrNull("mimeType"),
                    embedded = embedded,
                    uri = if (embedded) null else uri,
                    bytes = byteLength,
                )
            }

            val lightsExtension = root.get("extensions")?.get("KHR_lights_punctual")
            val lights = if (lightsExtension == null || !lightsExtension.isObject) {
                emptyList()
            } else {
                arrayElements(lightsExtension, "lights").map { node ->
                    SceneExportGltfLight(
                        name = node.textOrNull("name"),
                        type = node.textOrNull("type"),
                    )
                }
            }
            finishSummary(root, materials, images, lights)
        } catch (_: Exception) {
            null
        }
    }

    private fun finishSummary(
        root: JsonNode,
        materials: List<SceneExportGltfMaterial>,
        images: List<SceneExportGltfImage>,
        lights: List<SceneExportGltfLight>,
    ): SceneExportGltfSummary {
        val extensionsUsed = arrayElements(root, "extensionsUsed")
            .mapNotNull { if (it.isTextual) it.asText() else null }
            .sorted()
        return SceneExportGltfSummary(
            assetVersion = root.get("asset")?.textOrNull("version"),
            nodeCount = arraySize(root, "nodes"),
            meshCount = arraySize(root, "meshes"),
            cameraCount = arraySize(root, "cameras"),
            materialCount = materials.size,
            textureCount = arraySize(root, "textures"),
            imageCount = images.size,
            lightCount = lights.size,
            materials = materials,
            images = images,
            lights = lights,
            extensionsUsed = extensionsUsed,
        )
    }

    private fun arrayElements(root: JsonNode, field: String): List<JsonNode> {
        val node = root.get(field) ?: return emptyList()
        if (!node.isArray) return emptyList()
        val result = ArrayList<JsonNode>(node.size())
        for (element in node) result.add(element)
        return result
    }

    private fun arraySize(root: JsonNode, field: String): Int {
        val node = root.get(field) ?: return 0
        return if (node.isArray) node.size() else 0
    }

    private fun JsonNode.textOrNull(field: String): String? {
        val value = get(field) ?: return null
        return if (value.isTextual) value.asText() else null
    }
}

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class RawExportManifest(
    val format: String? = null,
    val version: Int? = null,
    val godotVersion: String? = null,
    val scenes: List<RawExportScene> = emptyList(),
)

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class RawExportScene(
    val path: String = "",
    val status: String = "",
    val glb: String? = null,
    val error: String? = null,
    val rootType: String? = null,
    val nodes: List<SceneExportNode> = emptyList(),
    val lights: List<SceneExportLight> = emptyList(),
    val cameras: List<SceneExportCamera> = emptyList(),
    val scripts: List<SceneExportScript> = emptyList(),
    val collisionHints: List<SceneExportCollision> = emptyList(),
    val unsupportedNodes: List<SceneExportUnsupportedNode> = emptyList(),
    val warnings: List<SceneExportWarning> = emptyList(),
)

/**
 * Optional Godot 4.x headless scene exporter.
 *
 * The process invocation, bundled GDScript, request JSON and output paths are
 * deterministic. All Godot output is written to a private staging directory
 * first; only validated `.glb` files and the canonical `manifest.json` are
 * copied to the requested output directory. Any Godot failure falls back to a
 * `failed` (or `partial`) report instead of breaking the input-map migration.
 */
object GodotSceneExporter {
    const val MANIFEST_FILE: String = "manifest.json"
    private const val RAW_MANIFEST_FILE: String = "manifest.raw.json"
    private const val REQUEST_FILE: String = "request.json"
    private const val SCRIPT_FILE: String = "godot_scene_export.gd"
    private const val MAX_PROCESS_DETAILS: Int = 400

    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    private val prettyPrinter: DefaultPrettyPrinter = DefaultPrettyPrinter()
        .withArrayIndenter(DefaultIndenter("  ", "\n"))
        .withObjectIndenter(DefaultIndenter("  ", "\n"))

    fun export(
        projectDirectory: Path,
        scenePaths: List<String>,
        executable: Path,
        outputDirectory: Path,
        displayOutputDirectory: String = outputDirectory.toString(),
        runner: GodotProcessRunner = DefaultGodotProcessRunner,
    ): SceneExportOutcome {
        val requested = scenePaths.distinct().sorted()
        if (requested.isEmpty()) {
            return SceneExportOutcome(
                report = SceneExportReport(
                    enabled = true,
                    status = SceneExportStatus.SKIPPED,
                    message = "no .tscn scenes to export",
                    outputDirectory = displayOutputDirectory,
                ),
                manifest = null,
            )
        }
        val parsedByPath = requested.associateWith { parseSceneResources(projectDirectory, it) }
        val resolved = GodotExecutableResolver.resolve(executable)
        if (resolved == null) {
            val message = "Godot executable not found: '$executable'; falling back to the .tscn inventory"
            return failedOutcome(
                requested = requested,
                parsedByPath = parsedByPath,
                displayOutputDirectory = displayOutputDirectory,
                message = message,
                warning = SceneExportWarning(SceneExportWarningCodes.GODOT_NOT_FOUND, null, message),
            )
        }

        val workspace = try {
            Files.createTempDirectory("oncraft-godot-export-")
        } catch (error: Exception) {
            val message = "cannot create temporary export workspace: ${safeMessage(error)}"
            return failedOutcome(
                requested = requested,
                parsedByPath = parsedByPath,
                displayOutputDirectory = displayOutputDirectory,
                message = message,
                warning = SceneExportWarning(SceneExportWarningCodes.GODOT_EXECUTION_FAILED, null, message),
            )
        }

        try {
            val scriptFile = workspace.resolve(SCRIPT_FILE)
            Files.writeString(scriptFile, GodotExportInvocation.loadScriptResource(), Charsets.UTF_8)
            val staging = workspace.resolve("staging")
            Files.createDirectories(staging)

            val requestEntries = ArrayList<GodotExportRequestScene>()
            for (path in requested) {
                val glbRelative = GodotExportInvocation.glbRelativeFor(path)
                val target = staging.resolve(glbRelative).normalize()
                if (!target.startsWith(staging.normalize())) {
                    val message = "unsafe derived GLB path for scene '$path'; falling back to the .tscn inventory"
                    return failedOutcome(
                        requested = requested,
                        parsedByPath = parsedByPath,
                        displayOutputDirectory = displayOutputDirectory,
                        message = message,
                        warning = SceneExportWarning(
                            SceneExportWarningCodes.OUTPUT_WRITE_FAILED,
                            path,
                            message,
                        ),
                    )
                }
                target.parent?.let { Files.createDirectories(it) }
                requestEntries += GodotExportRequestScene(path, glbRelative)
            }

            val request = GodotExportRequest(
                outputDirectory = forwardSlashes(staging.toAbsolutePath().normalize()),
                manifestPath = forwardSlashes(
                    workspace.resolve(RAW_MANIFEST_FILE).toAbsolutePath().normalize(),
                ),
                scenes = requestEntries,
            )
            val requestFile = workspace.resolve(REQUEST_FILE)
            Files.writeString(
                requestFile,
                mapper.writer(prettyPrinter).writeValueAsString(request) + "\n",
                Charsets.UTF_8,
            )
            val arguments = GodotExportInvocation.arguments(
                projectDirectory = projectDirectory,
                scriptFile = scriptFile,
                requestFile = requestFile,
            )
            val normalizedProject = projectDirectory.toAbsolutePath().normalize()
            val processResult = try {
                runner.run(
                    GodotProcessRequest(
                        executable = resolved,
                        arguments = arguments,
                        workingDirectory = normalizedProject,
                    ),
                )
            } catch (error: Exception) {
                val message = "cannot run Godot executable '$executable': " +
                    sanitize(
                        safeMessage(error),
                        workspace to "<work>",
                        normalizedProject to "<project>",
                    )
                return failedOutcome(
                    requested = requested,
                    parsedByPath = parsedByPath,
                    displayOutputDirectory = displayOutputDirectory,
                    message = message,
                    warning = SceneExportWarning(
                        SceneExportWarningCodes.GODOT_EXECUTION_FAILED,
                        null,
                        message,
                    ),
                )
            }

            if (processResult.exitCode != 0) {
                val details = processDetails(processResult, workspace, normalizedProject)
                val base = "Godot scene export exited with code ${processResult.exitCode}"
                val message = if (details.isEmpty()) base else "$base: $details"
                return failedOutcome(
                    requested = requested,
                    parsedByPath = parsedByPath,
                    displayOutputDirectory = displayOutputDirectory,
                    message = message,
                    warning = SceneExportWarning(SceneExportWarningCodes.GODOT_EXIT_NONZERO, null, message),
                )
            }

            val rawManifestFile = workspace.resolve(RAW_MANIFEST_FILE)
            if (!Files.isRegularFile(rawManifestFile)) {
                val message = "Godot did not write the scene export manifest; falling back to the .tscn inventory"
                return failedOutcome(
                    requested = requested,
                    parsedByPath = parsedByPath,
                    displayOutputDirectory = displayOutputDirectory,
                    message = message,
                    warning = SceneExportWarning(
                        SceneExportWarningCodes.GODOT_MANIFEST_MISSING,
                        null,
                        message,
                    ),
                )
            }
            val raw = try {
                mapper.readValue(
                    Files.readString(rawManifestFile, Charsets.UTF_8),
                    RawExportManifest::class.java,
                )
            } catch (error: Exception) {
                val message = "cannot parse Godot scene export manifest: ${safeMessage(error)}"
                return failedOutcome(
                    requested = requested,
                    parsedByPath = parsedByPath,
                    displayOutputDirectory = displayOutputDirectory,
                    message = message,
                    warning = SceneExportWarning(
                        SceneExportWarningCodes.GODOT_MANIFEST_INVALID,
                        null,
                        message,
                    ),
                )
            }
            if (raw.format != GodotSceneExportManifest.FORMAT || raw.version != GodotSceneExportManifest.VERSION) {
                val message = "unsupported Godot scene export manifest format " +
                    "'${raw.format ?: "(none)"}' version ${raw.version ?: "(none)"}; " +
                    "expected ${GodotSceneExportManifest.FORMAT} v${GodotSceneExportManifest.VERSION}"
                return failedOutcome(
                    requested = requested,
                    parsedByPath = parsedByPath,
                    displayOutputDirectory = displayOutputDirectory,
                    message = message,
                    warning = SceneExportWarning(
                        SceneExportWarningCodes.GODOT_MANIFEST_INVALID,
                        null,
                        message,
                    ),
                )
            }

            val rawByPath = HashMap<String, RawExportScene>()
            for (rawScene in raw.scenes) {
                if (rawScene.path.isNotEmpty()) rawByPath[rawScene.path] = rawScene
            }
            val warnings = ArrayList<SceneExportWarning>()
            val scenes = ArrayList<SceneExportScene>()
            for (path in requested) {
                val expectedGlb = GodotExportInvocation.glbRelativeFor(path)
                val parsed = parsedByPath[path]
                val unsupportedResources = unsupportedResources(parsed)
                val rawScene = rawByPath[path]
                if (rawScene == null) {
                    val error = "scene is missing from the Godot export manifest"
                    scenes += failedScene(path, error, unsupportedResources)
                    warnings += SceneExportWarning(SceneExportWarningCodes.SCENE_EXPORT_FAILED, path, error)
                    continue
                }
                if (rawScene.status != "exported") {
                    val error = rawScene.error?.takeIf { it.isNotBlank() }
                        ?: "Godot reported export status '${rawScene.status.ifBlank { "(none)" }}'"
                    scenes += buildScene(
                        path = path,
                        raw = rawScene,
                        status = "failed",
                        glb = null,
                        error = error,
                        gltf = null,
                        unsupportedResources = unsupportedResources,
                    )
                    warnings += SceneExportWarning(SceneExportWarningCodes.SCENE_EXPORT_FAILED, path, error)
                    continue
                }
                val stagedGlb = staging.resolve(expectedGlb).normalize()
                if (!stagedGlb.startsWith(staging.normalize()) || !Files.isRegularFile(stagedGlb)) {
                    val error = "Godot did not write '$expectedGlb'"
                    scenes += buildScene(
                        path = path,
                        raw = rawScene,
                        status = "failed",
                        glb = null,
                        error = error,
                        gltf = null,
                        unsupportedResources = unsupportedResources,
                    )
                    warnings += SceneExportWarning(SceneExportWarningCodes.GLB_MISSING, path, error)
                    continue
                }
                val gltf = try {
                    GltfGlbReader.summarize(Files.readAllBytes(stagedGlb))
                } catch (_: Exception) {
                    null
                }
                if (gltf == null) {
                    val error = "exported glTF file '$expectedGlb' is not a readable GLB"
                    scenes += buildScene(
                        path = path,
                        raw = rawScene,
                        status = "failed",
                        glb = null,
                        error = error,
                        gltf = null,
                        unsupportedResources = unsupportedResources,
                    )
                    warnings += SceneExportWarning(SceneExportWarningCodes.GLB_UNREADABLE, path, error)
                    continue
                }
                scenes += buildScene(
                    path = path,
                    raw = rawScene,
                    status = "exported",
                    glb = expectedGlb,
                    error = null,
                    gltf = gltf,
                    unsupportedResources = unsupportedResources,
                )
            }

            val exported = scenes.count { it.status == "exported" }
            val failed = scenes.size - exported
            val status = when {
                exported == 0 -> SceneExportStatus.FAILED
                failed == 0 -> SceneExportStatus.SUCCEEDED
                else -> SceneExportStatus.PARTIAL
            }
            val godotVersion = raw.godotVersion?.trim()?.takeIf { it.isNotEmpty() }
            val manifest = GodotSceneExportManifest(
                godotVersion = godotVersion,
                scenes = scenes,
            )
            val manifestText = renderManifestJson(manifest)

            val outputWriteError = try {
                val absoluteOutput = outputDirectory.toAbsolutePath().normalize()
                val filesToCopy = sortedSetOf<String>()
                for (scene in scenes) {
                    if (scene.status != "exported") continue
                    val relative = scene.glb ?: continue
                    filesToCopy += relative
                    // Godot can emit sidecar images/PNG files referenced by relative URIs.
                    // Resolve them relative to the GLB directory and copy them alongside so
                    // material dependencies stay intact.
                    val glbParent = relative.substringBeforeLast('/', "")
                    scene.gltf?.images.orEmpty().forEach { image ->
                        val uri = image.uri
                        if (!image.embedded && !uri.isNullOrBlank() &&
                            !uri.startsWith("data:") && !uri.contains("://")
                        ) {
                            val resolved = if (glbParent.isEmpty()) uri else "$glbParent/$uri"
                            filesToCopy += resolved
                        }
                    }
                }
                // Validate every source path before creating or copying any output, so an
                // escaping or missing sidecar fails the export cleanly.
                for (relative in filesToCopy) {
                    validateStagedFile(staging, absoluteOutput, relative)
                }
                Files.createDirectories(absoluteOutput)
                for (relative in filesToCopy) {
                    copyStagedFile(staging, absoluteOutput, relative)
                }
                AtomicTextFile.write(absoluteOutput.resolve(MANIFEST_FILE), manifestText)
                null
            } catch (error: Exception) {
                val message = "cannot write scene export output: " +
                    sanitize(
                        safeMessage(error),
                        workspace to "<work>",
                        outputDirectory to "<output>",
                    )
                message
            }
            if (outputWriteError != null) {
                val allWarnings = (warnings + SceneExportWarning(
                    SceneExportWarningCodes.OUTPUT_WRITE_FAILED,
                    null,
                    outputWriteError,
                ))
                val failedScenes = scenes.map { scene ->
                    if (scene.status == "exported") {
                        scene.copy(status = "failed", glb = null, gltf = null, error = outputWriteError)
                    } else {
                        scene
                    }
                }
                val report = buildReport(
                    status = SceneExportStatus.FAILED,
                    message = outputWriteError,
                    displayOutputDirectory = displayOutputDirectory,
                    godotVersion = godotVersion,
                    manifestFile = null,
                    scenes = failedScenes,
                    warnings = allWarnings,
                )
                return SceneExportOutcome(report, null)
            }

            val message = when (status) {
                SceneExportStatus.SUCCEEDED -> null
                SceneExportStatus.PARTIAL -> "$failed of ${scenes.size} scene(s) failed to export"
                else -> "all ${scenes.size} scene(s) failed to export"
            }
            val report = buildReport(
                status = status,
                message = message,
                displayOutputDirectory = displayOutputDirectory,
                godotVersion = godotVersion,
                manifestFile = MANIFEST_FILE,
                scenes = scenes,
                warnings = warnings,
            )
            return SceneExportOutcome(report, manifest)
        } catch (error: Exception) {
            val message = "scene export failed: ${safeMessage(error)}"
            return failedOutcome(
                requested = requested,
                parsedByPath = parsedByPath,
                displayOutputDirectory = displayOutputDirectory,
                message = message,
                warning = SceneExportWarning(
                    SceneExportWarningCodes.GODOT_EXECUTION_FAILED,
                    null,
                    message,
                ),
            )
        } finally {
            deleteRecursively(workspace)
        }
    }

    internal fun renderManifestJson(manifest: GodotSceneExportManifest): String =
        mapper.writer(prettyPrinter).writeValueAsString(manifest) + "\n"

    private fun validateStagedFile(staging: Path, output: Path, relative: String): Path {
        val normalizedRelative = relative.replace('\\', '/')
        if (normalizedRelative.startsWith("/") || normalizedRelative.contains(':')) {
            throw IOException("unsafe export path '$relative'")
        }
        val relativePath = try {
            Path.of(normalizedRelative)
        } catch (_: Exception) {
            throw IOException("unsafe export path '$relative'")
        }
        if (relativePath.isAbsolute) throw IOException("unsafe export path '$relative'")
        val stagingRoot = staging.toAbsolutePath().normalize()
        val source = stagingRoot.resolve(relativePath).normalize()
        if (!source.startsWith(stagingRoot) || !Files.isRegularFile(source)) {
            throw IOException("missing exported file '$relative'")
        }
        val target = output.resolve(relativePath).normalize()
        if (!target.startsWith(output)) {
            throw IOException("unsafe export path '$relative'")
        }
        return source
    }

    private fun copyStagedFile(staging: Path, output: Path, relative: String) {
        val source = validateStagedFile(staging, output, relative)
        val normalizedRelative = relative.replace('\\', '/')
        val target = output.resolve(Path.of(normalizedRelative)).normalize()
        AtomicBinaryFile.copy(source, target)
    }

    private fun failedOutcome(
        requested: List<String>,
        parsedByPath: Map<String, ParsedScene?>,
        displayOutputDirectory: String,
        message: String,
        warning: SceneExportWarning,
    ): SceneExportOutcome {
        val scenes = requested.map { path ->
            failedScene(path, message, unsupportedResources(parsedByPath[path]))
        }
        val report = SceneExportReport(
            enabled = true,
            status = SceneExportStatus.FAILED,
            message = message,
            outputDirectory = displayOutputDirectory,
            manifest = null,
            scenesRequested = scenes.size,
            scenesExported = 0,
            scenesFailed = scenes.size,
            scenes = scenes,
            warnings = listOf(warning),
        )
        return SceneExportOutcome(report, null)
    }

    private fun failedScene(
        path: String,
        error: String,
        unsupportedResources: List<SceneExportUnsupportedResource>,
    ): SceneExportScene = SceneExportScene(
        path = path,
        status = "failed",
        error = error,
        unsupportedResources = unsupportedResources,
    )

    private fun buildScene(
        path: String,
        raw: RawExportScene,
        status: String,
        glb: String?,
        error: String?,
        gltf: SceneExportGltfSummary?,
        unsupportedResources: List<SceneExportUnsupportedResource>,
    ): SceneExportScene {
        val nodes = raw.nodes.sortedWith(compareBy({ it.path }, { it.name }, { it.type }))
        val typeCounts = LinkedHashMap<String, Int>()
        for (node in nodes) typeCounts.merge(node.type, 1, Int::plus)
        val nodeTypes = typeCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { SceneTypeCount(it.key, it.value) }
        val lights = raw.lights.sortedWith(compareBy({ it.path }, { it.type }))
        val cameras = raw.cameras.sortedWith(compareBy({ it.path }, { it.type }))
        val scripts = raw.scripts.sortedWith(compareBy({ it.node }, { it.path }, { it.type.orEmpty() }))
        val collisionHints = raw.collisionHints
            .map { hint ->
                hint.copy(
                    parameters = normalizeParameters(hint.parameters),
                    note = hint.note?.takeIf { it.isNotBlank() },
                )
            }
            .sortedWith(compareBy({ it.node }, { it.shape }))
        val unsupportedNodes = raw.unsupportedNodes
            .sortedWith(compareBy({ it.path }, { it.type }, { it.reason }))
        val sceneWarnings = raw.warnings.sortedWith(
            compareBy({ it.code }, { it.file.orEmpty() }, { it.message }),
        )
        return SceneExportScene(
            path = path,
            status = status,
            glb = glb,
            error = error,
            rootType = raw.rootType?.takeIf { it.isNotBlank() },
            nodeCount = nodes.size,
            nodeTypes = nodeTypes,
            nodes = nodes,
            lights = lights,
            cameras = cameras,
            scripts = scripts,
            collisionHints = collisionHints,
            gltf = gltf,
            unsupportedNodes = unsupportedNodes,
            unsupportedResources = unsupportedResources,
            warnings = sceneWarnings,
        )
    }

    private fun buildReport(
        status: String,
        message: String?,
        displayOutputDirectory: String,
        godotVersion: String?,
        manifestFile: String?,
        scenes: List<SceneExportScene>,
        warnings: List<SceneExportWarning>,
    ): SceneExportReport {
        val sortedScenes = scenes.sortedBy { it.path }
        val aggregatedTypes = LinkedHashMap<String, Int>()
        for (scene in sortedScenes) {
            for (type in scene.nodeTypes) {
                aggregatedTypes.merge(type.type, type.count, Int::plus)
            }
        }
        val allWarnings = (warnings + sortedScenes.flatMap { it.warnings })
            .distinct()
            .sortedWith(compareBy({ it.code }, { it.file.orEmpty() }, { it.message }))
        return SceneExportReport(
            enabled = true,
            status = status,
            message = message,
            outputDirectory = displayOutputDirectory,
            godotVersion = godotVersion,
            manifest = manifestFile,
            scenesRequested = sortedScenes.size,
            scenesExported = sortedScenes.count { it.status == "exported" },
            scenesFailed = sortedScenes.count { it.status != "exported" },
            totalNodes = sortedScenes.sumOf { it.nodeCount },
            totalLights = sortedScenes.sumOf { it.lights.size },
            totalCameras = sortedScenes.sumOf { it.cameras.size },
            totalScripts = sortedScenes.sumOf { it.scripts.size },
            totalCollisionHints = sortedScenes.sumOf { it.collisionHints.size },
            totalMaterials = sortedScenes.sumOf { it.gltf?.materialCount ?: 0 },
            totalImages = sortedScenes.sumOf { it.gltf?.imageCount ?: 0 },
            nodeTypes = aggregatedTypes.entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .map { SceneTypeCount(it.key, it.value) },
            scenes = sortedScenes,
            warnings = allWarnings,
        )
    }

    private fun parseSceneResources(projectDirectory: Path, relativePath: String): ParsedScene? {
        val file = projectDirectory.resolve(relativePath)
        if (!Files.isRegularFile(file)) return null
        return try {
            GodotSceneParser.parse(Files.readString(file, Charsets.UTF_8), relativePath)
        } catch (_: Exception) {
            null
        }
    }

    private fun unsupportedResources(parsed: ParsedScene?): List<SceneExportUnsupportedResource> {
        if (parsed == null) return emptyList()
        return parsed.resources.mapNotNull { resource ->
            val reason = unsupportedResourceReason(resource.type) ?: return@mapNotNull null
            SceneExportUnsupportedResource(
                id = resource.id,
                type = resource.type,
                path = resource.path,
                external = resource.external,
                reason = reason,
            )
        }
            .distinct()
            .sortedWith(compareBy({ it.path.orEmpty() }, { it.id }, { it.type }, { it.reason }))
    }

    /**
     * Resources Godot's glTF exporter cannot carry are reported explicitly.
     * Mesh/material/texture resources are considered carried candidates only:
     * the GLB summary shows what Godot actually wrote.
     */
    private fun unsupportedResourceReason(type: String): String? = when {
        type == "Script" || type.endsWith("Script") ->
            "Scripts are not converted by glTF export; port GDScript/C# manually"

        type == "Shader" || type == "ShaderInclude" || type == "VisualShader" ||
            type == "ShaderMaterial" ->
            "Custom shaders are not carried by glTF export; port the material manually"

        type.startsWith("Animation") ->
            "Animations are not carried by glTF export; port clips to :animation-core"

        type.startsWith("Audio") ->
            "Audio resources are not carried by glTF export; port to :audio-engine"

        type.contains("Font") ->
            "Fonts are not carried by glTF export; rebuild typography in OnCraft UI"

        type == "Environment" || type == "Sky" ->
            "Environment/sky settings are not carried by glTF export; recreate them in OnCraft"

        type == "PackedScene" ->
            "Instanced scenes are flattened by glTF export; ScenePrefab semantics are not converted"

        type.contains("Shape") || type.startsWith("Collision") ->
            "Collision shapes are not carried by glTF export; see collisionHints for Jolt recreation"

        type.contains("Mesh") || type == "ArrayMesh" -> null

        type == "Material" || type == "BaseMaterial3D" || type == "StandardMaterial3D" ||
            type == "ORMMaterial3D" -> null

        type.contains("Texture") || type == "Image" || type == "CompressedTexture2D" ||
            type == "PortableCompressedTexture2D" -> null

        else -> "Resource type '$type' is not converted by glTF export; no conversion was performed"
    }

    private fun normalizeParameters(parameters: Map<String, Any?>): Map<String, Any?> {
        val sorted = TreeMap<String, Any?>()
        for ((key, value) in parameters) {
            sorted[key] = normalizeValue(value)
        }
        return sorted
    }

    private fun normalizeValue(value: Any?): Any? = when (value) {
        is Map<*, *> -> {
            val sorted = TreeMap<String, Any?>()
            for ((key, nested) in value) {
                if (key != null) sorted[key.toString()] = normalizeValue(nested)
            }
            sorted
        }

        is List<*> -> value.map(::normalizeValue)
        else -> value
    }

    private fun processDetails(
        result: GodotProcessResult,
        workspace: Path,
        projectDirectory: Path,
    ): String {
        val raw = result.stderr.trim().ifEmpty { result.stdout.trim() }
        if (raw.isEmpty()) return ""
        val sanitized = sanitize(
            raw,
            workspace to "<work>",
            projectDirectory.toAbsolutePath().normalize() to "<project>",
        )
            .replace('\r', ' ')
            .replace('\n', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (sanitized.length <= MAX_PROCESS_DETAILS) {
            sanitized
        } else {
            sanitized.take(MAX_PROCESS_DETAILS - 3) + "..."
        }
    }

    private fun sanitize(text: String, vararg replacements: Pair<Path, String>): String {
        var result = text.replace('\\', '/')
        for ((path, label) in replacements) {
            val forward = forwardSlashes(path.toAbsolutePath().normalize())
            if (forward.isNotEmpty()) {
                result = result.replace(forward, label)
            }
        }
        return result
    }

    private fun safeMessage(error: Exception): String =
        error.message?.takeIf { it.isNotBlank() } ?: error::class.simpleName ?: "unknown error"

    private fun forwardSlashes(path: Path): String =
        path.toAbsolutePath().normalize().toString().replace('\\', '/')

    private fun deleteRecursively(path: Path) {
        if (!Files.exists(path)) return
        try {
            Files.walk(path).use { stream ->
                stream.sorted(Comparator.reverseOrder()).forEach { entry ->
                    runCatching { Files.deleteIfExists(entry) }
                }
            }
        } catch (_: Exception) {
            // Best-effort temporary cleanup.
        }
    }
}
