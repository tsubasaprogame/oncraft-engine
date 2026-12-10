package org.oncraft.migrate.godot

import com.fasterxml.jackson.annotation.JsonPropertyOrder
import java.nio.file.Files
import java.nio.file.Path

/** Stable warning codes emitted by the `.tscn` scene inventory. */
object SceneWarningCodes {
    const val MALFORMED_SCENE: String = "MALFORMED_SCENE"
    const val UNRESOLVED_SCENE_REFERENCE: String = "UNRESOLVED_SCENE_REFERENCE"
    const val SCENE_LIMIT_REACHED: String = "SCENE_LIMIT_REACHED"
    const val SCENE_READ_ERROR: String = "SCENE_READ_ERROR"
}

/** A scene warning; [file] is project-relative and uses `/`. */
@JsonPropertyOrder("file", "line", "code", "message")
data class SceneWarning(
    val file: String?,
    val line: Int?,
    val code: String,
    val message: String,
)

@JsonPropertyOrder("name", "count")
data class SceneNameCount(val name: String, val count: Int)

@JsonPropertyOrder("type", "count")
data class SceneTypeCount(val type: String, val count: Int)

@JsonPropertyOrder("format", "count")
data class SceneFormatCount(val format: Int?, val count: Int)

/** `res://` asset references, counted by extension and by normalised type category. */
@JsonPropertyOrder("total", "unique", "byExtension", "byType")
data class SceneAssetReport(
    val total: Int,
    val unique: Int,
    val byExtension: List<SceneNameCount>,
    val byType: List<SceneNameCount>,
)

/** One row of the per-scene table. [nodeTypes] is capped at [SCENE_TYPE_LIMIT]. */
@JsonPropertyOrder(
    "path",
    "format",
    "loadSteps",
    "uid",
    "rootType",
    "rootScene",
    "nodeCount",
    "nodeTypeCount",
    "externalResources",
    "subResources",
    "instancedScenes",
    "scriptCount",
    "nodeTypes",
    "scripts",
)
data class SceneFileReport(
    val path: String,
    val format: Int?,
    val loadSteps: Int?,
    val uid: String?,
    val rootType: String,
    val rootScene: String?,
    val nodeCount: Int,
    val nodeTypeCount: Int,
    val externalResources: Int,
    val subResources: Int,
    val instancedScenes: Int,
    val scriptCount: Int,
    val nodeTypes: List<SceneTypeCount>,
    val scripts: List<String>,
)

/**
 * Deterministic `.tscn` inventory.
 *
 * Lists are ordered: file/path lists ascending, count tables by count
 * descending and then by name/type ascending, formats by format ascending with
 * unknown formats last. The report contains no absolute paths and no
 * timestamps.
 */
@JsonPropertyOrder(
    "enabled",
    "scanned",
    "skipped",
    "totalNodes",
    "totalExternalResources",
    "totalSubResources",
    "instancedScenes",
    "scriptAttachments",
    "formats",
    "nodeTypes",
    "externalResourceTypes",
    "subResourceTypes",
    "roots",
    "assets",
    "attachedScripts",
    "scenes",
    "warnings",
)
data class SceneInventoryReport(
    val enabled: Boolean,
    val scanned: Int,
    val skipped: Int,
    val totalNodes: Int,
    val totalExternalResources: Int,
    val totalSubResources: Int,
    val instancedScenes: Int,
    val scriptAttachments: Int,
    val formats: List<SceneFormatCount>,
    val nodeTypes: List<SceneTypeCount>,
    val externalResourceTypes: List<SceneTypeCount>,
    val subResourceTypes: List<SceneTypeCount>,
    val roots: List<SceneTypeCount>,
    val assets: SceneAssetReport,
    val attachedScripts: List<SceneNameCount>,
    val scenes: List<SceneFileReport>,
    val warnings: List<SceneWarning>,
) {
    companion object {
        fun disabled(): SceneInventoryReport = SceneInventoryReport(
            enabled = false,
            scanned = 0,
            skipped = 0,
            totalNodes = 0,
            totalExternalResources = 0,
            totalSubResources = 0,
            instancedScenes = 0,
            scriptAttachments = 0,
            formats = emptyList(),
            nodeTypes = emptyList(),
            externalResourceTypes = emptyList(),
            subResourceTypes = emptyList(),
            roots = emptyList(),
            assets = SceneAssetReport(0, 0, emptyList(), emptyList()),
            attachedScripts = emptyList(),
            scenes = emptyList(),
            warnings = emptyList(),
        )
    }
}

/**
 * Scans a Godot project for `.tscn` files and aggregates the scene inventory.
 *
 * The scan is bounded: at most [MAX_SCENES] files are parsed (in relative path
 * order) and a [SceneWarningCodes.SCENE_LIMIT_REACHED] warning reports the rest.
 * Per-scene node type lists are capped at [SCENE_TYPE_LIMIT]; totals remain
 * exact for every file that was parsed.
 */
object GodotSceneInventoryBuilder {
    const val MAX_SCENES: Int = 1000
    const val SCENE_TYPE_LIMIT: Int = 20

    private val SKIPPED_DIRECTORIES = setOf(".godot", ".git", "node_modules", "build")
    private const val INSTANCE_TYPE = "Instance"
    private const val UNKNOWN_TYPE = "(unknown)"
    private const val NO_ROOT_TYPE = "(none)"
    private const val NO_EXTENSION = "(none)"

    fun build(
        projectDirectory: Path,
        enabled: Boolean = true,
        maxScenes: Int = MAX_SCENES,
    ): SceneInventoryReport {
        if (!enabled) return SceneInventoryReport.disabled()

        val allScenes = collectScenes(projectDirectory)
        val parsedScenes = ArrayList<ParsedScene>()
        val warnings = ArrayList<SceneWarning>()
        var skipped = if (allScenes.size > maxScenes) allScenes.size - maxScenes else 0
        if (allScenes.size > maxScenes) {
            warnings += SceneWarning(
                file = null,
                line = null,
                code = SceneWarningCodes.SCENE_LIMIT_REACHED,
                message = "Scene scan limit reached: parsed the first $maxScenes of " +
                    "${allScenes.size} .tscn files in path order; counts cover those " +
                    "$maxScenes files only",
            )
        }

        for (relative in allScenes.take(maxScenes)) {
            val path = projectDirectory.resolve(relative)
            val text = try {
                Files.readString(path, Charsets.UTF_8)
            } catch (error: Exception) {
                skipped += 1
                warnings += SceneWarning(
                    file = relative,
                    line = null,
                    code = SceneWarningCodes.SCENE_READ_ERROR,
                    message = "Cannot read scene: ${error.message ?: error::class.simpleName}",
                )
                continue
            }
            val scene = try {
                GodotSceneParser.parse(text, relative)
            } catch (error: Exception) {
                skipped += 1
                warnings += SceneWarning(
                    file = relative,
                    line = null,
                    code = SceneWarningCodes.MALFORMED_SCENE,
                    message = "Cannot parse scene: ${error.message ?: error::class.simpleName}",
                )
                continue
            }
            parsedScenes += scene
            warnings += scene.warnings
        }

        return aggregate(parsedScenes, skipped, warnings)
    }

    private fun aggregate(
        parsedScenes: List<ParsedScene>,
        skipped: Int,
        warnings: List<SceneWarning>,
    ): SceneInventoryReport {
        val nodeTypeCounts = LinkedHashMap<String, Int>()
        val externalTypeCounts = LinkedHashMap<String, Int>()
        val subTypeCounts = LinkedHashMap<String, Int>()
        val rootCounts = LinkedHashMap<String, Int>()
        val formatCounts = LinkedHashMap<Int?, Int>()
        val extensionCounts = LinkedHashMap<String, Int>()
        val assetTypeCounts = LinkedHashMap<String, Int>()
        val attachedScriptCounts = LinkedHashMap<String, Int>()
        val uniqueAssets = LinkedHashSet<String>()
        val sceneReports = ArrayList<SceneFileReport>()

        var totalNodes = 0
        var totalExternal = 0
        var totalSub = 0
        var totalInstanced = 0
        var totalScriptAttachments = 0
        var assetReferences = 0

        for (scene in parsedScenes) {
            val externalById = scene.resources.filter { it.external }.associateBy { it.id }
            val externalResources = scene.resources.filter { it.external }
            val subResources = scene.resources.filterNot { it.external }
            val instanced = scene.nodes.count { it.instanceExtId != null }

            totalNodes += scene.nodes.size
            totalExternal += externalResources.size
            totalSub += subResources.size
            totalInstanced += instanced
            totalScriptAttachments += scene.attachedScripts.size
            formatCounts.merge(scene.format, 1, Int::plus)

            val sceneTypeCounts = LinkedHashMap<String, Int>()
            for (node in scene.nodes) {
                val type = nodeType(node)
                sceneTypeCounts.merge(type, 1, Int::plus)
                nodeTypeCounts.merge(type, 1, Int::plus)
            }
            for (resource in externalResources) {
                externalTypeCounts.merge(resource.type, 1, Int::plus)
                val asset = resource.path ?: continue
                assetReferences += 1
                uniqueAssets += asset
                extensionCounts.merge(extensionOf(asset), 1, Int::plus)
                assetTypeCounts.merge(assetCategory(resource.type), 1, Int::plus)
            }
            for (resource in subResources) {
                subTypeCounts.merge(resource.type, 1, Int::plus)
            }
            for (script in scene.attachedScripts) {
                attachedScriptCounts.merge(script, 1, Int::plus)
            }

            val rootNode = scene.nodes.firstOrNull { it.parent == null } ?: scene.nodes.firstOrNull()
            val rootType = if (rootNode == null) {
                NO_ROOT_TYPE
            } else {
                rootNode.type ?: if (rootNode.instanceExtId != null) INSTANCE_TYPE else UNKNOWN_TYPE
            }
            rootCounts.merge(rootType, 1, Int::plus)
            val rootScene = rootNode?.instanceExtId?.let { externalById[it]?.path }

            sceneReports += SceneFileReport(
                path = scene.path,
                format = scene.format,
                loadSteps = scene.loadSteps,
                uid = scene.uid,
                rootType = rootType,
                rootScene = rootScene,
                nodeCount = scene.nodes.size,
                nodeTypeCount = sceneTypeCounts.size,
                externalResources = externalResources.size,
                subResources = subResources.size,
                instancedScenes = instanced,
                scriptCount = scene.attachedScripts.size,
                nodeTypes = ranked(sceneTypeCounts).take(SCENE_TYPE_LIMIT),
                scripts = scene.attachedScripts.distinct().sorted(),
            )
        }

        return SceneInventoryReport(
            enabled = true,
            scanned = parsedScenes.size,
            skipped = skipped,
            totalNodes = totalNodes,
            totalExternalResources = totalExternal,
            totalSubResources = totalSub,
            instancedScenes = totalInstanced,
            scriptAttachments = totalScriptAttachments,
            formats = formatCounts.entries
                .sortedWith(compareBy({ it.key ?: Int.MAX_VALUE }, { it.key ?: Int.MAX_VALUE }))
                .map { SceneFormatCount(it.key, it.value) },
            nodeTypes = ranked(nodeTypeCounts),
            externalResourceTypes = ranked(externalTypeCounts),
            subResourceTypes = ranked(subTypeCounts),
            roots = ranked(rootCounts),
            assets = SceneAssetReport(
                total = assetReferences,
                unique = uniqueAssets.size,
                byExtension = ranked(extensionCounts).map { SceneNameCount(it.type, it.count) },
                byType = ranked(assetTypeCounts).map { SceneNameCount(it.type, it.count) },
            ),
            attachedScripts = attachedScriptCounts.entries
                .sortedBy { it.key }
                .map { SceneNameCount(it.key, it.value) },
            scenes = sceneReports.sortedBy { it.path },
            warnings = warnings.sortedWith(
                compareBy(
                    { it.file.orEmpty() },
                    { it.line ?: Int.MAX_VALUE },
                    { it.code },
                    { it.message },
                ),
            ),
        )
    }

    private fun collectScenes(projectDirectory: Path): List<String> {
        if (!Files.isDirectory(projectDirectory)) return emptyList()
        val files = ArrayList<String>()
        runCatching {
            Files.walk(projectDirectory).use { stream ->
                stream.forEach { path ->
                    if (!Files.isRegularFile(path)) return@forEach
                    if (!path.fileName.toString().lowercase().endsWith(".tscn")) return@forEach
                    val relative = projectDirectory.relativize(path)
                    if (relative.any { it.toString() in SKIPPED_DIRECTORIES }) return@forEach
                    files += relative.joinToString("/") { it.toString() }
                }
            }
        }
        return files.distinct().sorted()
    }

    private fun nodeType(node: SceneNode): String = when {
        node.type != null -> node.type
        node.instanceExtId != null -> INSTANCE_TYPE
        else -> UNKNOWN_TYPE
    }

    private fun ranked(counts: Map<String, Int>): List<SceneTypeCount> =
        counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { SceneTypeCount(it.key, it.value) }

    private fun extensionOf(path: String): String {
        val name = path.substringAfterLast('/')
        val dot = name.lastIndexOf('.')
        return if (dot <= 0) NO_EXTENSION else name.substring(dot).lowercase()
    }

    /**
     * Collapses Godot resource classes into portable categories. Unknown
     * classes stay as `other` instead of being silently dropped.
     */
    private fun assetCategory(type: String): String = when {
        type == "PackedScene" -> "scene"
        type == "Mesh" || type.endsWith("Mesh") -> "mesh"
        type.contains("Material") -> "material"
        type.contains("Texture") || type == "Image" -> "texture"
        type == "Script" || type.endsWith("Script") -> "script"
        type.contains("AudioStream") || type.startsWith("Audio") -> "audio"
        type.startsWith("Animation") -> "animation"
        type.contains("Font") -> "font"
        type == "Shader" -> "shader"
        type == "Environment" -> "environment"
        else -> "other"
    }
}
