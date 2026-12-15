package org.oncraft.migrate.godot

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path

internal val exportTestMapper: ObjectMapper = ObjectMapper()

internal fun runCliWithRunner(runner: GodotProcessRunner, vararg args: String): CliResult {
    val stdout = ByteArrayOutputStream()
    val stderr = ByteArrayOutputStream()
    val exit = GodotMigrateCli(PrintStream(stdout), PrintStream(stderr), runner).run(arrayOf(*args))
    return CliResult(
        exitCode = exit,
        stdout = stdout.toString(Charsets.UTF_8),
        stderr = stderr.toString(Charsets.UTF_8),
    )
}

internal fun fakeGodotExecutable(directory: Path, name: String = "fake-godot.exe"): Path {
    Files.createDirectories(directory)
    val executable = directory.resolve(name)
    Files.writeString(
        executable,
        "placeholder; unit tests inject GodotProcessRunner and never execute this file",
        Charsets.UTF_8,
    )
    return executable
}

internal fun requestFileFrom(request: GodotProcessRequest): Path {
    val index = request.arguments.indexOf("--request")
    require(index >= 0 && index + 1 < request.arguments.size) { "missing --request argument" }
    return Path.of(request.arguments[index + 1])
}

internal fun readExportRequest(request: GodotProcessRequest): JsonNode {
    val requestPath = requestFileFrom(request)
    return exportTestMapper.readTree(Files.readString(requestPath, Charsets.UTF_8))
}

/** Builds a binary glTF 2.0 container with the given JSON chunk and optional BIN chunk. */
internal fun buildGlb(jsonText: String, binary: ByteArray = ByteArray(0)): ByteArray {
    val jsonBytes = jsonText.toByteArray(Charsets.UTF_8)
    val jsonPaddedLength = (jsonBytes.size + 3) / 4 * 4
    val jsonChunk = ByteArray(jsonPaddedLength) { index ->
        if (index < jsonBytes.size) jsonBytes[index] else ' '.code.toByte()
    }
    val binPaddedLength = (binary.size + 3) / 4 * 4
    val hasBin = binary.isNotEmpty()
    val totalLength = 12 + 8 + jsonPaddedLength + if (hasBin) 8 + binPaddedLength else 0
    val buffer = ByteBuffer.allocate(totalLength).order(ByteOrder.LITTLE_ENDIAN)
    buffer.putInt(0x46546C67)
    buffer.putInt(2)
    buffer.putInt(totalLength)
    buffer.putInt(jsonPaddedLength)
    buffer.putInt(0x4E4F534A)
    buffer.put(jsonChunk)
    if (hasBin) {
        buffer.putInt(binPaddedLength)
        buffer.putInt(0x004E4942)
        buffer.put(binary)
        buffer.put(ByteArray(binPaddedLength - binary.size))
    }
    return buffer.array()
}

internal fun minimalGlbJson(
    nodes: Int = 1,
    materials: List<Map<String, Any?>> = emptyList(),
    images: List<Map<String, Any?>> = emptyList(),
    lights: List<Map<String, Any?>> = emptyList(),
    cameras: Int = 0,
    textures: Int = 0,
    bufferViews: List<Map<String, Any?>> = emptyList(),
    extensionsUsed: List<String> = emptyList(),
): String {
    val root = linkedMapOf<String, Any?>(
        "asset" to mapOf("version" to "2.0"),
        "nodes" to (0 until nodes).map { mapOf("name" to "Node$it") },
        "meshes" to listOf(mapOf("name" to "Mesh")),
    )
    if (cameras > 0) {
        root["cameras"] = (0 until cameras).map {
            mapOf("type" to "perspective", "perspective" to mapOf("yfov" to 1.0))
        }
    }
    if (materials.isNotEmpty()) root["materials"] = materials
    if (images.isNotEmpty()) root["images"] = images
    if (textures > 0) {
        root["textures"] = (0 until textures).map { mapOf("source" to it) }
    }
    if (bufferViews.isNotEmpty()) root["bufferViews"] = bufferViews
    if (extensionsUsed.isNotEmpty()) {
        root["extensionsUsed"] = extensionsUsed
    }
    if (lights.isNotEmpty()) {
        root["extensions"] = mapOf(
            "KHR_lights_punctual" to mapOf("lights" to lights),
        )
    }
    return exportTestMapper.writeValueAsString(root)
}

internal fun minimalGlb(): ByteArray = buildGlb(minimalGlbJson())

internal class RecordingGodotRunner(
    private val handler: (GodotProcessRequest) -> GodotProcessResult,
) : GodotProcessRunner {
    val requests: MutableList<GodotProcessRequest> = ArrayList()
    var invocationCount: Int = 0
        private set

    override fun run(request: GodotProcessRequest): GodotProcessResult {
        invocationCount += 1
        requests += request
        return handler(request)
    }
}

internal class FakeExportedScene(
    val status: String = "exported",
    val error: String? = null,
    val rootType: String? = "Node3D",
    val nodes: List<Map<String, Any?>> = listOf(
        mapOf("path" to ".", "name" to "Root", "type" to "Node3D"),
    ),
    val lights: List<Map<String, Any?>> = emptyList(),
    val cameras: List<Map<String, Any?>> = emptyList(),
    val scripts: List<Map<String, Any?>> = emptyList(),
    val collisionHints: List<Map<String, Any?>> = emptyList(),
    val unsupportedNodes: List<Map<String, Any?>> = emptyList(),
    val warnings: List<Map<String, Any?>> = emptyList(),
    val writeGlb: Boolean = status == "exported",
    val glbBytes: ByteArray? = null,
    val sidecars: Map<String, ByteArray> = emptyMap(),
)

/**
 * Simulates the bundled GDScript process: reads the request JSON, writes a
 * `.glb` per requested scene, optional sidecars, and the raw manifest.
 */
internal fun exportingGodotRunner(
    godotVersion: String = "4.2.stable.official.abc",
    exitCode: Int = 0,
    stdout: String = "",
    stderr: String = "",
    afterManifest: ((GodotProcessRequest) -> Unit)? = null,
    scenes: (String) -> FakeExportedScene = { FakeExportedScene() },
): RecordingGodotRunner = RecordingGodotRunner { request ->
    val requestJson = readExportRequest(request)
    val outputDirectory = Path.of(requestJson["outputDirectory"].asText())
    val manifestPath = Path.of(requestJson["manifestPath"].asText())
    val manifestScenes = ArrayList<Map<String, Any?>>()
    for (entry in requestJson["scenes"]) {
        val scenePath = entry["path"].asText()
        val glbRelative = entry["glb"].asText()
        val fake = scenes(scenePath)
        if (fake.writeGlb) {
            val glbPath = outputDirectory.resolve(glbRelative)
            Files.createDirectories(glbPath.parent)
            Files.write(glbPath, fake.glbBytes ?: minimalGlb())
        }
        for ((sidecarRelative, bytes) in fake.sidecars) {
            val sidecarPath = outputDirectory.resolve(sidecarRelative)
            Files.createDirectories(sidecarPath.parent)
            Files.write(sidecarPath, bytes)
        }
        manifestScenes += linkedMapOf(
            "path" to scenePath,
            "status" to fake.status,
            "glb" to if (fake.status == "exported") glbRelative else null,
            "error" to fake.error,
            "rootType" to fake.rootType,
            "nodes" to fake.nodes,
            "lights" to fake.lights,
            "cameras" to fake.cameras,
            "scripts" to fake.scripts,
            "collisionHints" to fake.collisionHints,
            "unsupportedNodes" to fake.unsupportedNodes,
            "warnings" to fake.warnings,
        )
    }
    val manifest = linkedMapOf(
        "format" to GodotSceneExportManifest.FORMAT,
        "version" to GodotSceneExportManifest.VERSION,
        "godotVersion" to godotVersion,
        "scenes" to manifestScenes,
    )
    manifestPath.parent?.let { Files.createDirectories(it) }
    Files.writeString(
        manifestPath,
        exportTestMapper.writeValueAsString(manifest) + "\n",
        Charsets.UTF_8,
    )
    afterManifest?.invoke(request)
    GodotProcessResult(exitCode = exitCode, stdout = stdout, stderr = stderr)
}
