package org.oncraft.migrate.godot

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonPropertyOrder
import com.fasterxml.jackson.core.util.DefaultIndenter
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.input.InputMapConfig
import java.nio.file.Files
import java.nio.file.Path

@JsonPropertyOrder("name", "path", "singleton")
data class AutoloadReport(val name: String, val path: String, val singleton: Boolean)

@JsonPropertyOrder("key", "value")
data class SettingReport(val key: String, val value: String)

@JsonPropertyOrder(
    "source",
    "engineVersion",
    "versionEvidence",
    "configVersion",
    "name",
    "version",
    "features",
    "mainScene",
    "icon",
    "autoloads",
    "display",
    "rendering",
)
data class ProjectReport(
    val source: String,
    val engineVersion: String,
    val versionEvidence: List<String>,
    val configVersion: Int?,
    val name: String?,
    val version: String?,
    val features: List<String>,
    val mainScene: String?,
    val icon: String?,
    val autoloads: List<AutoloadReport>,
    val display: List<SettingReport>,
    val rendering: List<SettingReport>,
)

@JsonPropertyOrder("extension", "count")
data class ExtensionCount(val extension: String, val count: Int)

@JsonPropertyOrder("total", "byExtension", "files")
data class SourceFileReport(
    val total: Int,
    val byExtension: List<ExtensionCount>,
    val files: List<String>,
)

@JsonPropertyOrder("id", "context", "eventCount", "bindingCount", "skippedEventCount", "warningCount")
data class ActionReport(
    val id: String,
    val context: String,
    val eventCount: Int,
    val bindingCount: Int,
    val skippedEventCount: Int,
    val warningCount: Int,
)

@JsonPropertyOrder(
    "actionCount",
    "eventCount",
    "bindingCount",
    "skippedEventCount",
    "contexts",
    "actions",
)
data class InputReport(
    val actionCount: Int,
    val eventCount: Int,
    val bindingCount: Int,
    val skippedEventCount: Int,
    val contexts: List<String>,
    val actions: List<ActionReport>,
)

@JsonPropertyOrder("onCraftAction", "intent", "godotActions", "note")
data class SpaceRpgSuggestion(
    val onCraftAction: String,
    val intent: String,
    val godotActions: List<String>,
    val note: String,
)

@JsonPropertyOrder("godot", "onCraft", "note")
data class MappingRecommendation(
    val godot: String,
    val onCraft: String,
    val note: String,
)

@JsonPropertyOrder(
    "format",
    "version",
    "project",
    "input",
    "sourceFiles",
    "scenes",
    "godotExport",
    "gdscriptAnalysis",
    "spaceRpgSuggestions",
    "warnings",
    "mappingRecommendations",
    "nextSteps",
)
data class GodotMigrationReport(
    val format: String = FORMAT,
    val version: Int = VERSION,
    val project: ProjectReport,
    val input: InputReport,
    val sourceFiles: SourceFileReport,
    val scenes: SceneInventoryReport,
    val godotExport: SceneExportReport = SceneExportReport.disabled(),
    /** Present only when `--analyze-scripts` was requested, preserving old report bytes otherwise. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val gdscriptAnalysis: GdscriptAnalysisReport? = null,
    val spaceRpgSuggestions: List<SpaceRpgSuggestion>,
    val warnings: List<MigrationWarning>,
    val mappingRecommendations: List<MappingRecommendation>,
    val nextSteps: List<String>,
) {
    companion object {
        const val FORMAT: String = "oncraft.godot-migration-report"
        const val VERSION: Int = 1
    }
}

/**
 * Builds the deterministic migration report and renders it as JSON or Markdown.
 *
 * The report has no timestamp, no absolute project paths unless the caller
 * passed them and no hash-ordered collections, so identical inputs produce
 * identical bytes.
 */
object GodotMigrationReportBuilder {
    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())

    private val prettyPrinter: DefaultPrettyPrinter = DefaultPrettyPrinter()
        .withArrayIndenter(DefaultIndenter("  ", "\n"))
        .withObjectIndenter(DefaultIndenter("  ", "\n"))

    private val SOURCE_EXTENSIONS = setOf(
        ".tscn", ".gd", ".tres", ".import", ".glb", ".gltf",
        ".png", ".jpg", ".jpeg", ".webp", ".svg", ".bmp", ".tga", ".exr", ".hdr", ".ktx",
        ".ogg", ".wav", ".mp3", ".flac",
    )

    private val SKIPPED_DIRECTORIES = setOf(".godot", ".git", "node_modules", "build")

    private const val MAX_MARKDOWN_TABLE_ROWS = 25
    private const val MAX_MARKDOWN_SCENE_ROWS = 50
    private const val MAX_MARKDOWN_SCENE_TYPES = 3

    private val MAPPING_RECOMMENDATIONS = listOf(
        MappingRecommendation(
            godot = ".tscn scenes",
            onCraft = ":scene-model documents or :ecs-core prefabs",
            note = "Inventory only, then manual port: MeshInstance3D -> glTF/OCPK, " +
                "AnimationPlayer -> :animation-core, Control -> Compose, " +
                "instanced scenes -> ScenePrefab.",
        ),
        MappingRecommendation(
            godot = ".gd GDScript",
            onCraft = "Kotlin systems or :lua-scripting",
            note = "Manual rewrite; there is no GDScript VM or automatic transpiler.",
        ),
        MappingRecommendation(
            godot = "signals",
            onCraft = ":event event bus",
            note = "Translate signal connections into typed events and subscriptions.",
        ),
        MappingRecommendation(
            godot = ".tres/.res resources",
            onCraft = "JSON content or OCPK assets",
            note = "Resource data is authored as JSON; binary assets are cooked with :asset-pipeline.",
        ),
        MappingRecommendation(
            godot = "AnimationPlayer/AnimationTree",
            onCraft = ":animation-core with :animation-format",
            note = "Clips are re-authored in the versioned skeleton/clip format.",
        ),
        MappingRecommendation(
            godot = "physics bodies and areas",
            onCraft = ":physics-jolt (3D) or :physics (2D)",
            note = "Collision shapes, layers and joints are recreated in the Jolt bridge.",
        ),
        MappingRecommendation(
            godot = "Control/CanvasLayer UI",
            onCraft = "Compose Desktop UI or the ui-web HUD",
            note = "Screens are rebuilt from OnCraft state; no Godot theme importer exists.",
        ),
    )

    fun build(
        project: ParsedGodotProject,
        conversion: GodotInputConversion,
        config: InputMapConfig,
        projectDirectory: Path,
        outputPath: Path? = null,
        includeScenes: Boolean = true,
        sceneInventory: SceneInventoryReport? = null,
        godotExport: SceneExportReport = SceneExportReport.disabled(),
        gdscriptAnalysis: GdscriptAnalysisReport? = null,
    ): GodotMigrationReport {
        val sources = scanSources(projectDirectory)
        val scenes = sceneInventory
            ?: GodotSceneInventoryBuilder.build(projectDirectory, enabled = includeScenes)
        val canonical = config.canonicalized()
        val contexts = canonical.contexts.map { it.id }
        val convertedByName = conversion.actions.associateBy { it.name }
        val actionReports = canonical.actions.map { action ->
            val converted = convertedByName[action.id]
            val context = converted?.context
                ?: action.bindings.firstOrNull()?.context
                ?: contexts.firstOrNull().orEmpty()
            ActionReport(
                id = action.id,
                context = context,
                eventCount = converted?.eventCount ?: 0,
                bindingCount = action.bindings.size,
                skippedEventCount = converted?.skippedEventCount ?: 0,
                warningCount = converted?.warningCount ?: 0,
            )
        }
        val suggestions = spaceRpgSuggestions(conversion.actions.map { it.name })
        val nextSteps = nextSteps(conversion, outputPath, godotExport, gdscriptAnalysis)

        return GodotMigrationReport(
            project = ProjectReport(
                source = project.source.fileName?.toString() ?: "project.godot",
                engineVersion = project.detectedVersion.family,
                versionEvidence = project.detectedVersion.evidence,
                configVersion = project.configVersion,
                name = project.name,
                version = project.version,
                features = project.features,
                mainScene = project.mainScene,
                icon = project.icon,
                autoloads = project.autoloads.map { AutoloadReport(it.name, it.path, it.singleton) },
                display = project.display.map { SettingReport(it.key, it.value) },
                rendering = project.rendering.map { SettingReport(it.key, it.value) },
            ),
            input = InputReport(
                actionCount = canonical.actions.size,
                eventCount = conversion.eventCount,
                bindingCount = canonical.actions.sumOf { it.bindings.size },
                skippedEventCount = conversion.skippedEventCount,
                contexts = contexts,
                actions = actionReports,
            ),
            sourceFiles = sources,
            scenes = scenes,
            godotExport = godotExport,
            gdscriptAnalysis = gdscriptAnalysis,
            spaceRpgSuggestions = suggestions,
            warnings = conversion.warnings.sortedWith(
                compareBy({ it.code }, { it.action.orEmpty() }, { it.line ?: 0 }, { it.message }),
            ),
            mappingRecommendations = MAPPING_RECOMMENDATIONS,
            nextSteps = nextSteps,
        )
    }

    /** Deterministic, pretty-printed JSON with a trailing newline. */
    fun renderJson(report: GodotMigrationReport): String =
        mapper.writer(prettyPrinter).writeValueAsString(report) + "\n"

    /** Deterministic Markdown rendering. */
    fun renderMarkdown(report: GodotMigrationReport): String {
        val text = StringBuilder()
        text.line("# Godot → OnCraft migration report")
        text.line()
        text.line("## Project")
        text.line()
        text.line("| Field | Value |")
        text.line("|---|---|")
        text.line("| Source | ${cell(report.project.source)} |")
        text.line("| Detected engine | ${cell(report.project.engineVersion)} |")
        text.line(
            "| Detection evidence | ${cell(report.project.versionEvidence.joinToString(", "))} |",
        )
        text.line("| config_version | ${cell(report.project.configVersion?.toString() ?: "")} |")
        text.line("| Name | ${cell(report.project.name ?: "")} |")
        text.line("| Version | ${cell(report.project.version ?: "")} |")
        text.line("| Features | ${cell(report.project.features.joinToString(", "))} |")
        text.line("| Main scene | ${cell(report.project.mainScene ?: "")} |")
        text.line("| Icon | ${cell(report.project.icon ?: "")} |")
        text.line()

        if (report.project.autoloads.isNotEmpty()) {
            text.line("### Autoloads")
            text.line()
            text.line("| Name | Path | Singleton |")
            text.line("|---|---|---|")
            for (autoload in report.project.autoloads) {
                text.line(
                    "| ${cell(autoload.name)} | ${cell(autoload.path)} | " +
                        "${if (autoload.singleton) "yes" else "no"} |",
                )
            }
            text.line()
        }
        if (report.project.display.isNotEmpty()) {
            text.line("### Display settings")
            text.line()
            text.line("| Key | Value |")
            text.line("|---|---|")
            for (setting in report.project.display) {
                text.line("| ${cell(setting.key)} | ${cell(setting.value)} |")
            }
            text.line()
        }
        if (report.project.rendering.isNotEmpty()) {
            text.line("### Rendering settings")
            text.line()
            text.line("| Key | Value |")
            text.line("|---|---|")
            for (setting in report.project.rendering) {
                text.line("| ${cell(setting.key)} | ${cell(setting.value)} |")
            }
            text.line()
        }

        text.line("## Input map")
        text.line()
        text.line("| Metric | Value |")
        text.line("|---|---|")
        text.line("| Actions | ${report.input.actionCount} |")
        text.line("| Parsed events | ${report.input.eventCount} |")
        text.line("| Converted bindings | ${report.input.bindingCount} |")
        text.line("| Skipped events | ${report.input.skippedEventCount} |")
        text.line("| Contexts | ${cell(report.input.contexts.joinToString(", "))} |")
        text.line()
        if (report.input.actions.isNotEmpty()) {
            text.line("| Action | Context | Events | Bindings | Skipped | Warnings |")
            text.line("|---|---|---|---|---|---|")
            for (action in report.input.actions) {
                text.line(
                    "| ${cell(action.id)} | ${cell(action.context)} | ${action.eventCount} | " +
                        "${action.bindingCount} | ${action.skippedEventCount} | " +
                        "${action.warningCount} |",
                )
            }
            text.line()
        }

        text.line("## Warnings")
        text.line()
        if (report.warnings.isEmpty()) {
            text.line("No warnings.")
        } else {
            text.line("| Code | Action | Line | Message |")
            text.line("|---|---|---|---|")
            for (warning in report.warnings) {
                text.line(
                    "| ${cell(warning.code)} | ${cell(warning.action ?: "")} | " +
                        "${warning.line ?: ""} | ${cell(warning.message)} |",
                )
            }
        }
        text.line()

        text.line("## Source files scanned")
        text.line()
        text.line("| Extension | Count |")
        text.line("|---|---|")
        for (extension in report.sourceFiles.byExtension) {
            text.line("| ${cell(extension.extension)} | ${extension.count} |")
        }
        text.line("| **Total** | **${report.sourceFiles.total}** |")
        text.line()
        if (report.sourceFiles.files.isNotEmpty()) {
            text.line("### Files")
            text.line()
            for (file in report.sourceFiles.files) {
                text.line("- `${file}`")
            }
            text.line()
        }

        text.line("## Scenes")
        text.line()
        if (!report.scenes.enabled) {
            text.line("Scene inventory disabled (`--no-scenes`).")
            text.line()
        } else if (report.scenes.scanned == 0) {
            text.line("No `.tscn` scenes found.")
            text.line()
        } else {
            text.line("| Metric | Value |")
            text.line("|---|---|")
            text.line("| Scenes scanned | ${report.scenes.scanned} |")
            text.line("| Scenes skipped | ${report.scenes.skipped} |")
            text.line("| Nodes | ${report.scenes.totalNodes} |")
            text.line("| External resources | ${report.scenes.totalExternalResources} |")
            text.line("| Sub resources | ${report.scenes.totalSubResources} |")
            text.line("| Instanced scenes | ${report.scenes.instancedScenes} |")
            text.line("| Script attachments | ${report.scenes.scriptAttachments} |")
            text.line(
                "| `res://` asset references | ${report.scenes.assets.total} " +
                    "(${report.scenes.assets.unique} unique) |",
            )
            text.line()
            if (report.scenes.skipped > 0) {
                text.line(
                    "> ${report.scenes.skipped} scene file(s) were not parsed " +
                        "(scan cap or read error). See scene warnings.",
                )
                text.line()
            }

            text.countTable(
                title = "Formats",
                firstHeader = "Format",
                secondHeader = "Scenes",
                rows = report.scenes.formats.map {
                    (it.format?.toString() ?: "unknown") to it.count
                },
                noun = "formats",
            )
            text.countTable(
                title = "Root node types",
                firstHeader = "Root type",
                secondHeader = "Scenes",
                rows = report.scenes.roots.map { it.type to it.count },
                noun = "root types",
            )
            text.countTable(
                title = "Node types",
                firstHeader = "Node type",
                secondHeader = "Nodes",
                rows = report.scenes.nodeTypes.map { it.type to it.count },
                noun = "node types",
            )
            text.countTable(
                title = "External resource types",
                firstHeader = "External resource type",
                secondHeader = "References",
                rows = report.scenes.externalResourceTypes.map { it.type to it.count },
                noun = "resource types",
            )
            text.countTable(
                title = "Sub resource types",
                firstHeader = "Sub resource type",
                secondHeader = "Resources",
                rows = report.scenes.subResourceTypes.map { it.type to it.count },
                noun = "resource types",
            )
            text.countTable(
                title = "Asset extensions",
                firstHeader = "Asset extension",
                secondHeader = "References",
                rows = report.scenes.assets.byExtension.map { it.name to it.count },
                noun = "extensions",
            )
            text.countTable(
                title = "Asset categories",
                firstHeader = "Asset category",
                secondHeader = "References",
                rows = report.scenes.assets.byType.map { it.name to it.count },
                noun = "categories",
            )
            if (report.scenes.attachedScripts.isNotEmpty()) {
                text.countTable(
                    title = "Attached scripts",
                    firstHeader = "Attached script",
                    secondHeader = "Nodes",
                    rows = report.scenes.attachedScripts.map { it.name to it.count },
                    noun = "scripts",
                )
            }

            text.line("### Scene files")
            text.line()
            text.line("| Scene | Format | Root | Nodes | Instanced | Scripts | Top node types |")
            text.line("|---|---|---|---|---|---|---|")
            val shownScenes = report.scenes.scenes.take(MAX_MARKDOWN_SCENE_ROWS)
            for (scene in shownScenes) {
                val topTypes = scene.nodeTypes.take(MAX_MARKDOWN_SCENE_TYPES).joinToString(", ") {
                    "${it.type} ${it.count}"
                }
                text.line(
                    "| `${cell(scene.path)}` | ${scene.format ?: "unknown"} | " +
                        "${cell(scene.rootType)} | ${scene.nodeCount} | ${scene.instancedScenes} | " +
                        "${scene.scriptCount} | ${cell(topTypes)} |",
                )
            }
            text.line()
            if (report.scenes.scenes.size > shownScenes.size) {
                text.line(
                    "Showing ${shownScenes.size} of ${report.scenes.scenes.size} scenes; " +
                        "the JSON report lists every scanned scene.",
                )
                text.line()
            }
            if (report.scenes.warnings.isNotEmpty()) {
                text.line("### Scene warnings")
                text.line()
                text.line("| File | Line | Code | Message |")
                text.line("|---|---|---|---|")
                for (warning in report.scenes.warnings) {
                    text.line(
                        "| ${cell(warning.file ?: "")} | ${warning.line ?: ""} | " +
                            "${cell(warning.code)} | ${cell(warning.message)} |",
                    )
                }
                text.line()
            }
        }

        text.godotExportSection(report.godotExport)
        report.gdscriptAnalysis?.let { text.gdscriptAnalysisSection(it) }

        text.line("## Space RPG action suggestions")
        text.line()
        text.line("| OnCraft action | Intent | Matched Godot actions | Note |")
        text.line("|---|---|---|---|")
        for (suggestion in report.spaceRpgSuggestions) {
            text.line(
                "| `${suggestion.onCraftAction}` | ${cell(suggestion.intent)} | " +
                    "${cell(suggestion.godotActions.joinToString(", "))} | " +
                    "${cell(suggestion.note)} |",
            )
        }
        text.line()

        text.line("## Mapping recommendations")
        text.line()
        text.line("| Godot | OnCraft | Note |")
        text.line("|---|---|---|")
        for (recommendation in report.mappingRecommendations) {
            text.line(
                "| ${cell(recommendation.godot)} | ${cell(recommendation.onCraft)} | " +
                    "${cell(recommendation.note)} |",
            )
        }
        text.line()

        text.line("## Next steps")
        text.line()
        for ((index, step) in report.nextSteps.withIndex()) {
            text.line("${index + 1}. $step")
        }
        text.line()
        return text.toString()
    }

    private fun scanSources(projectDirectory: Path): SourceFileReport {
        if (!Files.isDirectory(projectDirectory)) {
            return SourceFileReport(0, emptyList(), emptyList())
        }
        val files = ArrayList<String>()
        runCatching {
            Files.walk(projectDirectory).use { stream ->
                stream.forEach { path ->
                    if (!Files.isRegularFile(path)) return@forEach
                    val relative = projectDirectory.relativize(path)
                    if (relative.any { it.toString() in SKIPPED_DIRECTORIES }) return@forEach
                    val fileName = path.fileName.toString()
                    val dot = fileName.lastIndexOf('.')
                    if (dot < 0) return@forEach
                    val extension = fileName.substring(dot).lowercase()
                    if (extension !in SOURCE_EXTENSIONS) return@forEach
                    files += relative.joinToString("/") { it.toString() }
                }
            }
        }
        val sorted = files.distinct().sorted()
        val byExtension = sorted
            .groupingBy { file ->
                val name = file.substringAfterLast('/')
                val dot = name.lastIndexOf('.')
                if (dot < 0) "" else name.substring(dot).lowercase()
            }
            .eachCount()
            .toSortedMap()
            .map { (extension, count) -> ExtensionCount(extension, count) }
        return SourceFileReport(sorted.size, byExtension, sorted)
    }

    private fun spaceRpgSuggestions(actionNames: List<String>): List<SpaceRpgSuggestion> {
        val tokenSets = actionNames.associateWith(::tokens)
        fun matched(vararg alternatives: Set<String>): List<String> =
            actionNames.filter { action ->
                val tokens = tokenSets.getValue(action)
                alternatives.any { keyword -> tokens.containsAll(keyword) }
            }.sorted()

        return listOf(
            SpaceRpgSuggestion(
                onCraftAction = "thrust_forward",
                intent = "Main forward thrust",
                godotActions = matched(
                    setOf("thrust"), setOf("forward"), setOf("accelerate"), setOf("boost"),
                ),
                note = "Keyboard W/Up plus left-stick Y or left trigger; keep the analog binding.",
            ),
            SpaceRpgSuggestion(
                onCraftAction = "thrust_backward",
                intent = "Reverse thrust / brake",
                godotActions = matched(
                    setOf("backward"), setOf("reverse"), setOf("decelerate"), setOf("brake"),
                    setOf("retro"),
                ),
                note = "Keyboard S/Down plus the opposite stick Y direction.",
            ),
            SpaceRpgSuggestion(
                onCraftAction = "yaw_left",
                intent = "Yaw left",
                godotActions = matched(
                    setOf("yaw", "left"), setOf("turn", "left"), setOf("steer", "left"),
                    setOf("rotate", "left"),
                ),
                note = "Prefer right-stick X or A/D; use the same axis for yaw_right inverted.",
            ),
            SpaceRpgSuggestion(
                onCraftAction = "yaw_right",
                intent = "Yaw right",
                godotActions = matched(
                    setOf("yaw", "right"), setOf("turn", "right"), setOf("steer", "right"),
                    setOf("rotate", "right"),
                ),
                note = "Mirror yaw_left on the same stick axis.",
            ),
            SpaceRpgSuggestion(
                onCraftAction = "pitch_up",
                intent = "Pitch up",
                godotActions = matched(
                    setOf("pitch", "up"), setOf("look", "up"), setOf("nose", "up"),
                ),
                note = "Right-stick Y (negative) with invert=true on the OnCraft binding.",
            ),
            SpaceRpgSuggestion(
                onCraftAction = "pitch_down",
                intent = "Pitch down",
                godotActions = matched(
                    setOf("pitch", "down"), setOf("look", "down"), setOf("nose", "down"),
                ),
                note = "Right-stick Y (positive); mirror pitch_up.",
            ),
            SpaceRpgSuggestion(
                onCraftAction = "roll_left",
                intent = "Roll left",
                godotActions = matched(
                    setOf("roll", "left"), setOf("barrel", "left"),
                ),
                note = "Keyboard Q or shoulder button; also support roll_right inverted.",
            ),
            SpaceRpgSuggestion(
                onCraftAction = "roll_right",
                intent = "Roll right",
                godotActions = matched(
                    setOf("roll", "right"), setOf("barrel", "right"),
                ),
                note = "Keyboard E or shoulder button; mirror roll_left.",
            ),
            SpaceRpgSuggestion(
                onCraftAction = "fire_primary",
                intent = "Fire primary weapon",
                godotActions = matched(
                    setOf("fire"), setOf("shoot"), setOf("attack"), setOf("weapon"),
                ),
                note = "Mouse left / gamepad South; keep it a button, not an axis.",
            ),
            SpaceRpgSuggestion(
                onCraftAction = "target",
                intent = "Target / cycle target",
                godotActions = matched(
                    setOf("target"), setOf("lock"), setOf("cycle", "target"),
                ),
                note = "Gamepad East/Back or Tab; a separate target_next action is easy to add.",
            ),
            SpaceRpgSuggestion(
                onCraftAction = "dock_land",
                intent = "Dock or land",
                godotActions = matched(
                    setOf("dock"), setOf("land"), setOf("landing"), setOf("docking"),
                ),
                note = "Gamepad North; gate it by proximity in gameplay code, not in the input map.",
            ),
            SpaceRpgSuggestion(
                onCraftAction = "map",
                intent = "Galaxy/system map",
                godotActions = matched(
                    setOf("map"), setOf("starmap"), setOf("galaxy", "map"),
                ),
                note = "Keyboard M / gamepad Back; open the map in the menu context.",
            ),
            SpaceRpgSuggestion(
                onCraftAction = "pause",
                intent = "Pause / menu",
                godotActions = matched(
                    setOf("pause"), setOf("cancel"), setOf("ui", "cancel"),
                ),
                note = "Escape / Start; the converter already places ui_* and pause in menu.",
            ),
        )
    }

    private fun nextSteps(
        conversion: GodotInputConversion,
        outputPath: Path?,
        godotExport: SceneExportReport,
        gdscriptAnalysis: GdscriptAnalysisReport?,
    ): List<String> {
        val steps = ArrayList<String>()
        if (outputPath != null) {
            steps += "Review the generated map at '$outputPath'; the CLI validated it before writing."
        } else {
            steps += "Write the converted map with --out and run it through InputMapConfig.fromJson."
        }
        steps += "Replace Input.is_action_pressed/is_action_just_pressed calls with InputActions " +
            "action state inside the OnCraft tick."
        steps += "Port .tscn scenes manually: use the scene inventory to rank scenes, then map " +
            "MeshInstance3D to glTF/OCPK, AnimationPlayer to :animation-core, Control to " +
            "Compose and instanced scenes to ScenePrefab. Automatic conversion is not implemented."
        if (godotExport.enabled) {
            val location = godotExport.outputDirectory?.let { " in '$it'" }.orEmpty()
            if (godotExport.scenesExported > 0) {
                steps += "Review exported glTF scenes$location (status ${godotExport.status}); " +
                    "scripts, shaders, animations, UI and collision hints still require manual porting."
            } else {
                steps += "Godot scene export status is ${godotExport.status}$location; the .tscn " +
                    "inventory remains the fallback and no scene conversion was completed."
            }
        }
        if (gdscriptAnalysis != null) {
            when {
                gdscriptAnalysis.scriptsAnalyzed > 0 -> {
                    steps += "Review the GDScript analysis inventory " +
                        "(${gdscriptAnalysis.scriptsAnalyzed} script(s), " +
                        "${gdscriptAnalysis.totalFunctions} function(s), " +
                        "${gdscriptAnalysis.totalDynamicConstructs} dynamic construct(s), " +
                        "roughly ${formatHours(gdscriptAnalysis.estimatedManualPortHours)} h manual " +
                        "port); this is analysis only, not transpilation."
                }

                gdscriptAnalysis.status == GdscriptAnalysisStatus.UNAVAILABLE -> {
                    steps += "GDScript analysis is unavailable: " +
                        (gdscriptAnalysis.message ?: "gdtoolkit was not found") +
                        "; port scripts manually or install gdtoolkit externally and rerun."
                }

                gdscriptAnalysis.status == GdscriptAnalysisStatus.FAILED -> {
                    steps += "GDScript analysis failed for all scripts; see the report warnings " +
                        "and port scripts manually."
                }
            }
        }
        steps += "Port GDScript to Kotlin systems or :lua-scripting and translate signals to :event."
        steps += "Move .tres resources to JSON/OCPK, AnimationPlayer clips to :animation-core, " +
            "physics bodies to :physics-jolt and Control UI to Compose/HUD."
        if (conversion.warnings.isNotEmpty()) {
            steps += "Review ${conversion.warnings.size} warning(s); skipped controls must be " +
                "rebound manually instead of guessed."
        }
        steps += "Read docs/GODOT-MIGRATION-TOOL.md for supported events, mapping tables and " +
            "known limitations."
        return steps
    }

    private fun tokens(name: String): Set<String> =
        name.replace(Regex("([a-z0-9])([A-Z])"), "$1_$2")
            .lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotEmpty() }
            .toSet()

    private fun cell(value: String): String =
        value.replace("\r\n", " ").replace('\n', ' ').replace("|", "\\|")

    private fun StringBuilder.countTable(
        title: String,
        firstHeader: String,
        secondHeader: String,
        rows: List<Pair<String, Int>>,
        noun: String,
    ) {
        if (rows.isEmpty()) return
        line("### $title")
        line()
        line("| $firstHeader | $secondHeader |")
        line("|---|---|")
        for ((name, count) in rows.take(MAX_MARKDOWN_TABLE_ROWS)) {
            line("| ${cell(name)} | $count |")
        }
        line()
        if (rows.size > MAX_MARKDOWN_TABLE_ROWS) {
            line("Showing $MAX_MARKDOWN_TABLE_ROWS of ${rows.size} $noun.")
            line()
        }
    }

    private fun StringBuilder.godotExportSection(export: SceneExportReport) {
        line("## Godot scene export")
        line()
        if (!export.enabled) {
            line("Godot scene export disabled (`--godot` was not used).")
            line()
            return
        }
        line("| Metric | Value |")
        line("|---|---|")
        line("| Status | ${cell(export.status)} |")
        export.message?.let { line("| Message | ${cell(it)} |") }
        line("| Output directory | ${cell(export.outputDirectory ?: "")} |")
        line("| Manifest | ${cell(export.manifest ?: "")} |")
        line("| Godot version | ${cell(export.godotVersion ?: "")} |")
        line("| Scenes requested | ${export.scenesRequested} |")
        line("| Scenes exported | ${export.scenesExported} |")
        line("| Scenes failed | ${export.scenesFailed} |")
        line("| Nodes | ${export.totalNodes} |")
        line("| Lights | ${export.totalLights} |")
        line("| Cameras | ${export.totalCameras} |")
        line("| Script attachments (not converted) | ${export.totalScripts} |")
        line("| Collision hints | ${export.totalCollisionHints} |")
        line("| glTF materials | ${export.totalMaterials} |")
        line("| glTF images | ${export.totalImages} |")
        line()

        countTable(
            title = "Exported node types",
            firstHeader = "Node type",
            secondHeader = "Nodes",
            rows = export.nodeTypes.map { it.type to it.count },
            noun = "node types",
        )

        if (export.scenes.isNotEmpty()) {
            line("### Exported scenes")
            line()
            line(
                "| Scene | Status | GLB | Nodes | Lights | Cameras | Scripts | " +
                    "Collision hints | Materials | Images | Warnings |",
            )
            line("|---|---|---|---|---|---|---|---|---|---|---|")
            val shown = export.scenes.take(MAX_MARKDOWN_SCENE_ROWS)
            for (scene in shown) {
                line(
                    "| `${cell(scene.path)}` | ${cell(scene.status)} | " +
                        "${cell(scene.glb ?: "")} | ${scene.nodeCount} | ${scene.lights.size} | " +
                        "${scene.cameras.size} | ${scene.scripts.size} | ${scene.collisionHints.size} | " +
                        "${scene.gltf?.materialCount ?: 0} | ${scene.gltf?.imageCount ?: 0} | " +
                        "${scene.warnings.size + scene.unsupportedResources.size} |",
                )
            }
            line()
            if (export.scenes.size > shown.size) {
                line(
                    "Showing ${shown.size} of ${export.scenes.size} exported scenes; " +
                        "the JSON report lists every scene.",
                )
                line()
            }
        }

        detailTable(
            title = "Scene export failures",
            headers = listOf("Scene", "Status", "Error"),
            rows = export.scenes
                .filter { it.status != "exported" }
                .map { listOf(it.path, it.status, it.error ?: "") },
            noun = "failed scenes",
        )

        detailTable(
            title = "glTF materials",
            headers = listOf(
                "Scene",
                "Material",
                "Alpha mode",
                "Double sided",
                "Base color texture",
                "Metallic roughness texture",
                "Normal texture",
                "Emissive texture",
                "Extensions",
            ),
            rows = export.scenes.flatMap { scene ->
                scene.gltf?.materials.orEmpty().map { material ->
                    listOf(
                        scene.path,
                        material.name ?: "",
                        material.alphaMode ?: "",
                        material.doubleSided.toString(),
                        material.hasBaseColorTexture.toString(),
                        material.hasMetallicRoughnessTexture.toString(),
                        material.hasNormalTexture.toString(),
                        material.hasEmissiveTexture.toString(),
                        material.extensions.joinToString(", "),
                    )
                }
            },
            noun = "materials",
        )

        detailTable(
            title = "glTF images",
            headers = listOf("Scene", "Image", "MIME type", "Embedded", "URI", "Bytes"),
            rows = export.scenes.flatMap { scene ->
                scene.gltf?.images.orEmpty().map { image ->
                    listOf(
                        scene.path,
                        image.name ?: "",
                        image.mimeType ?: "",
                        image.embedded.toString(),
                        image.uri ?: "",
                        image.bytes?.toString() ?: "",
                    )
                }
            },
            noun = "images",
        )

        detailTable(
            title = "Script attachments (not converted; port manually)",
            headers = listOf("Scene", "Node", "Script", "Type"),
            rows = export.scenes.flatMap { scene ->
                scene.scripts.map { script ->
                    listOf(scene.path, script.node, script.path, script.type ?: "")
                }
            },
            noun = "script attachments",
        )

        detailTable(
            title = "Exported lights",
            headers = listOf("Scene", "Node", "Type", "Color", "Energy", "Shadow", "Range", "Angle"),
            rows = export.scenes.flatMap { scene ->
                scene.lights.map { light ->
                    listOf(
                        scene.path,
                        light.path,
                        light.type,
                        light.color.joinToString(", ") { formatNumber(it) },
                        formatNumber(light.energy),
                        light.shadow?.toString() ?: "",
                        formatNumber(light.range),
                        formatNumber(light.angle),
                    )
                }
            },
            noun = "lights",
        )

        detailTable(
            title = "Exported cameras",
            headers = listOf(
                "Scene",
                "Node",
                "Type",
                "Projection",
                "FOV",
                "Near",
                "Far",
                "Current",
                "Size",
            ),
            rows = export.scenes.flatMap { scene ->
                scene.cameras.map { camera ->
                    listOf(
                        scene.path,
                        camera.path,
                        camera.type,
                        camera.projection ?: "",
                        formatNumber(camera.fov),
                        formatNumber(camera.near),
                        formatNumber(camera.far),
                        camera.current?.toString() ?: "",
                        formatNumber(camera.size),
                    )
                }
            },
            noun = "cameras",
        )

        detailTable(
            title = "Collision hints (recreate manually in Jolt)",
            headers = listOf(
                "Scene",
                "Node",
                "Body",
                "Body type",
                "Shape",
                "Supported",
                "Disabled",
                "Parameters",
                "Note",
            ),
            rows = export.scenes.flatMap { scene ->
                scene.collisionHints.map { hint ->
                    listOf(
                        scene.path,
                        hint.node,
                        hint.body ?: "",
                        hint.bodyType ?: "",
                        hint.shape,
                        hint.supported.toString(),
                        hint.disabled?.toString() ?: "",
                        hint.parameters.entries.joinToString(", ", "{", "}") { (key, value) ->
                            "$key=${formatParameterValue(value)}"
                        },
                        hint.note ?: "",
                    )
                }
            },
            noun = "collision hints",
        )

        detailTable(
            title = "Unconverted resources",
            headers = listOf("Scene", "Resource id", "Type", "Path", "External", "Reason"),
            rows = export.scenes.flatMap { scene ->
                scene.unsupportedResources.map { resource ->
                    listOf(
                        scene.path,
                        resource.id,
                        resource.type,
                        resource.path ?: "",
                        resource.external.toString(),
                        resource.reason,
                    )
                }
            },
            noun = "unconverted resources",
        )

        detailTable(
            title = "Unsupported scene nodes",
            headers = listOf("Scene", "Node path", "Type", "Reason"),
            rows = export.scenes.flatMap { scene ->
                scene.unsupportedNodes.map { node ->
                    listOf(scene.path, node.path, node.type, node.reason)
                }
            },
            noun = "nodes",
        )

        detailTable(
            title = "Scene export warnings",
            headers = listOf("Code", "File", "Message"),
            rows = export.warnings.map { warning ->
                listOf(warning.code, warning.file ?: "", warning.message)
            },
            noun = "warnings",
        )
    }

    private fun StringBuilder.gdscriptAnalysisSection(analysis: GdscriptAnalysisReport) {
        line("## GDScript analysis")
        line()
        if (!analysis.enabled) {
            line("GDScript analysis disabled (`--analyze-scripts` was not used).")
            line()
            return
        }
        line("| Metric | Value |")
        line("|---|---|")
        line("| Status | ${cell(analysis.status)} |")
        analysis.message?.let { line("| Message | ${cell(it)} |") }
        line("| Analyzer | ${cell(analysis.analyzer)} |")
        analysis.analyzerVersion?.let { line("| Analyzer version | ${cell(it)} |") }
        line("| Scripts scanned | ${analysis.scriptsScanned} |")
        line("| Scripts analyzed | ${analysis.scriptsAnalyzed} |")
        line("| Scripts failed | ${analysis.scriptsFailed} |")
        line("| Scripts skipped | ${analysis.scriptsSkipped} |")
        line("| Lines / code lines | ${analysis.totalLines} / ${analysis.totalCodeLines} |")
        line("| Functions | ${analysis.totalFunctions} |")
        line("| Signals | ${analysis.totalSignals} |")
        line("| @export members | ${analysis.totalExports} |")
        line("| Constants | ${analysis.totalConstants} |")
        line("| Node path references | ${analysis.totalNodePaths} |")
        line("| Dynamic constructs | ${analysis.totalDynamicConstructs} |")
        line(
            "| Rough manual port estimate | " +
                "${formatHours(analysis.estimatedManualPortHours)} h (heuristic, not a schedule) |",
        )
        line()
        line(
            "Analysis only: scripts are not transpiled to Kotlin or Lua; " +
                "dynamic/unusual GDScript requires manual porting.",
        )
        line()

        if (analysis.scripts.isNotEmpty()) {
            line("### Analyzed scripts")
            line()
            line(
                "| Script | Status | Extends | Class | Lines | Code | Functions | Signals | " +
                    "Exports | Constants | Node paths | Dynamic | Estimate h | Complexity |",
            )
            line("|---|---|---|---|---|---|---|---|---|---|---|---|---|---|")
            val shown = analysis.scripts.take(MAX_MARKDOWN_SCENE_ROWS)
            for (script in shown) {
                line(
                    "| `${cell(script.path)}` | ${cell(script.status)} | " +
                        "${cell(script.extends ?: "")} | ${cell(script.className ?: "")} | " +
                        "${script.lineCount} | ${script.codeLineCount} | " +
                        "${script.functions.size} | ${script.signals.size} | " +
                        "${script.exports.size} | ${script.constants.size} | " +
                        "${script.nodePaths.size} | ${script.dynamicConstructs.size} | " +
                        "${formatHours(script.estimatedManualPortHours)} | " +
                        "${cell(script.portComplexity)} |",
                )
            }
            line()
            if (analysis.scripts.size > shown.size) {
                line(
                    "Showing ${shown.size} of ${analysis.scripts.size} scripts; " +
                        "the JSON report lists every script.",
                )
                line()
            }
        }

        detailTable(
            title = "Extracted constants (simple literals only)",
            headers = listOf("Script", "Constant", "Type", "Value", "Line"),
            rows = analysis.scripts.flatMap { script ->
                script.constants.filter { it.value != null }.map { constant ->
                    listOf(
                        script.path,
                        constant.name,
                        constant.type ?: "",
                        constant.value ?: "",
                        constant.line.toString(),
                    )
                }
            },
            noun = "constants",
        )

        detailTable(
            title = "Exported members and simple defaults",
            headers = listOf("Script", "Member", "Type", "Annotations", "Default value", "Line"),
            rows = analysis.scripts.flatMap { script ->
                script.exports.map { export ->
                    listOf(
                        script.path,
                        export.name,
                        export.type ?: "",
                        export.annotations.joinToString(", "),
                        export.defaultValue ?: "",
                        export.line.toString(),
                    )
                }
            },
            noun = "exports",
        )

        detailTable(
            title = "Node path references",
            headers = listOf("Script", "Line", "Kind", "Path"),
            rows = analysis.scripts.flatMap { script ->
                script.nodePaths.map { reference ->
                    listOf(
                        script.path,
                        reference.line.toString(),
                        reference.kind,
                        reference.path,
                    )
                }
            },
            noun = "node path references",
        )

        detailTable(
            title = "Engine API usage",
            headers = listOf("Script", "API", "Count", "Lines"),
            rows = analysis.scripts.flatMap { script ->
                script.engineApis.map { api ->
                    listOf(
                        script.path,
                        api.name,
                        api.count.toString(),
                        api.lines.joinToString(", "),
                    )
                }
            },
            noun = "API usages",
        )

        detailTable(
            title = "Dynamic / unsupported constructs (manual port)",
            headers = listOf("Script", "Line", "Kind", "Detail"),
            rows = analysis.scripts.flatMap { script ->
                script.dynamicConstructs.map { construct ->
                    listOf(
                        script.path,
                        construct.line.toString(),
                        construct.kind,
                        construct.detail,
                    )
                }
            },
            noun = "dynamic constructs",
        )

        detailTable(
            title = "Script analysis errors",
            headers = listOf("Script", "Error"),
            rows = analysis.scripts.filter { it.status == "failed" }.map { script ->
                listOf(script.path, script.error ?: "")
            },
            noun = "errors",
        )

        detailTable(
            title = "GDScript analysis warnings",
            headers = listOf("Code", "File", "Message"),
            rows = analysis.warnings.map { warning ->
                listOf(warning.code, warning.file ?: "", warning.message)
            },
            noun = "warnings",
        )
    }

    private fun StringBuilder.detailTable(
        title: String,
        headers: List<String>,
        rows: List<List<String>>,
        noun: String,
    ) {
        if (rows.isEmpty()) return
        line("### $title")
        line()
        line("| ${headers.joinToString(" | ")} |")
        line("|${headers.joinToString("|") { "---" }}|")
        for (row in rows.take(MAX_MARKDOWN_TABLE_ROWS)) {
            line("| ${row.joinToString(" | ") { cell(it) }} |")
        }
        line()
        if (rows.size > MAX_MARKDOWN_TABLE_ROWS) {
            line("Showing $MAX_MARKDOWN_TABLE_ROWS of ${rows.size} $noun; the JSON report lists all.")
            line()
        }
    }

    private fun formatHours(value: Double): String {
        if (value.isNaN() || value.isInfinite()) return value.toString()
        val rounded = Math.round(value * 10.0) / 10.0
        return if (rounded == Math.floor(rounded)) rounded.toInt().toString() else rounded.toString()
    }

    private fun formatNumber(value: Double?): String {
        if (value == null) return ""
        if (value.isNaN()) return "NaN"
        if (value == Double.POSITIVE_INFINITY) return "Infinity"
        if (value == Double.NEGATIVE_INFINITY) return "-Infinity"
        return value.toString()
    }

    private fun formatParameterValue(value: Any?): String = when (value) {
        null -> "null"
        is Map<*, *> -> value.entries.joinToString(", ", "{", "}") { (key, nested) ->
            "$key=${formatParameterValue(nested)}"
        }

        is List<*> -> value.joinToString(", ", "[", "]") { formatParameterValue(it) }
        is Double -> formatNumber(value)
        else -> value.toString()
    }

    private fun StringBuilder.line(text: String = ""): StringBuilder =
        append(text).append('\n')
}
