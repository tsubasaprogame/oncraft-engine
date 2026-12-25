package org.oncraft.migrate.godot

import org.oncraft.input.InputException
import org.oncraft.input.InputMapConfig
import org.oncraft.input.InputMapJson
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/** Exit codes shared by the CLI and the migration core. */
object GodotMigrateExitCode {
    const val OK: Int = 0
    const val USAGE: Int = 2
    const val PARSE: Int = 3
    const val IO: Int = 4
}

/** Failure with a stable process exit code. */
class GodotMigrationException(
    val exitCode: Int,
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

data class GodotMigrateOptions(
    val projectDirectory: Path,
    val output: Path? = null,
    val report: Path? = null,
    val mergeDefault: Boolean = false,
    val defaults: Path? = null,
    val defaultContext: String = "gameplay",
    val dryRun: Boolean = false,
    val scenes: Boolean = true,
    /** Installed Godot 4.x executable (or command name on PATH) for optional `.tscn` export. */
    val godot: Path? = null,
    /** Destination for exported `.glb` files and `manifest.json`. */
    val exportDirectory: Path? = null,
    /** Optional GDScript analysis through external gdtoolkit (analysis only, no transpilation). */
    val analyzeScripts: Boolean = false,
    /** Optional Python executable with gdtoolkit installed; defaults to `python`. */
    val gdtoolkitPython: Path? = null,
    /** Injectable process runner for optional Godot and Python invocations; tests substitute a fake. */
    val processRunner: GodotProcessRunner = DefaultGodotProcessRunner,
)

data class GodotMigrationResult(
    val project: ParsedGodotProject,
    val conversion: GodotInputConversion,
    val config: InputMapConfig,
    val configJson: String,
    val report: GodotMigrationReport,
)

/**
 * Headless migration pipeline: parse → convert → optional default merge →
 * validate → render. Writing is left to the CLI so `--dry-run` is trivial and
 * the core stays testable without touching the filesystem.
 */
object GodotMigrator {
    private val DEFAULT_MAP_RELATIVE = Path.of("config", "input-map.json")
    const val DEFAULT_EXPORT_DIRECTORY: String = "godot-export"

    fun migrate(options: GodotMigrateOptions): GodotMigrationResult {
        val projectDirectory = options.projectDirectory
        if (options.godot != null && !options.scenes) {
            throw GodotMigrationException(
                GodotMigrateExitCode.USAGE,
                "--godot requires the .tscn scene inventory; do not combine it with --no-scenes",
            )
        }
        if (options.godot == null && options.exportDirectory != null) {
            throw GodotMigrationException(
                GodotMigrateExitCode.USAGE,
                "--export-dir requires --godot",
            )
        }
        if (!options.analyzeScripts && options.gdtoolkitPython != null) {
            throw GodotMigrationException(
                GodotMigrateExitCode.USAGE,
                "--gdtoolkit-python requires --analyze-scripts",
            )
        }
        if (!Files.isDirectory(projectDirectory)) {
            throw GodotMigrationException(
                GodotMigrateExitCode.IO,
                "project path is not a directory: '$projectDirectory'",
            )
        }
        val projectFile = projectDirectory.resolve("project.godot")
        if (!Files.isRegularFile(projectFile)) {
            throw GodotMigrationException(
                GodotMigrateExitCode.IO,
                "project.godot not found in '$projectDirectory'",
            )
        }

        val project = try {
            GodotProjectParser.parseFile(projectFile)
        } catch (error: IOException) {
            throw GodotMigrationException(
                GodotMigrateExitCode.IO,
                "cannot read '$projectFile': ${error.message}",
                error,
            )
        }

        val conversion = try {
            GodotInputConverter.convert(project, options.defaultContext)
        } catch (error: IllegalArgumentException) {
            throw GodotMigrationException(
                GodotMigrateExitCode.PARSE,
                "cannot convert input map: ${error.message}",
                error,
            )
        }

        var config = conversion.config
        if (options.mergeDefault) {
            val defaultsPath = resolveDefaultMapPath(options.defaults)
            if (!Files.isRegularFile(defaultsPath)) {
                throw GodotMigrationException(
                    GodotMigrateExitCode.IO,
                    "default input map not found: '$defaultsPath'",
                )
            }
            val defaults = try {
                InputMapJson.read(Files.readString(defaultsPath, Charsets.UTF_8))
            } catch (error: IOException) {
                throw GodotMigrationException(
                    GodotMigrateExitCode.IO,
                    "cannot read default input map '$defaultsPath': ${error.message}",
                    error,
                )
            } catch (error: InputException) {
                throw GodotMigrationException(
                    GodotMigrateExitCode.PARSE,
                    "default input map '$defaultsPath' is invalid: ${error.message}",
                    error,
                )
            }
            config = GodotInputConverter.mergeDefaults(config, defaults)
        }

        val configJson = try {
            config.toJson()
        } catch (error: InputException) {
            throw GodotMigrationException(
                GodotMigrateExitCode.PARSE,
                "generated input map is invalid: ${error.message}",
                error,
            )
        }
        // Independent validation: the generated file must build a runtime InputMap.
        try {
            InputMapConfig.fromJson(configJson).toInputMap()
        } catch (error: InputException) {
            throw GodotMigrationException(
                GodotMigrateExitCode.PARSE,
                "generated input map cannot be loaded: ${error.message}",
                error,
            )
        }

        val inventory = if (options.scenes) {
            GodotSceneInventoryBuilder.build(projectDirectory)
        } else {
            SceneInventoryReport.disabled()
        }
        val godotExport = exportScenesIfRequested(options, inventory, projectDirectory)
        val gdscriptAnalysis = if (options.analyzeScripts) {
            GdscriptAnalyzer.analyze(
                projectDirectory = projectDirectory,
                python = options.gdtoolkitPython,
                runner = options.processRunner,
            )
        } else {
            null
        }
        val report = GodotMigrationReportBuilder.build(
            project = project,
            conversion = conversion,
            config = InputMapConfig.fromJson(configJson),
            projectDirectory = projectDirectory,
            outputPath = options.output,
            includeScenes = options.scenes,
            sceneInventory = inventory,
            godotExport = godotExport,
            gdscriptAnalysis = gdscriptAnalysis,
        )
        return GodotMigrationResult(
            project = project,
            conversion = conversion,
            config = InputMapConfig.fromJson(configJson),
            configJson = configJson,
            report = report,
        )
    }

    /** Default export directory sits next to the generated input map. */
    fun defaultExportDirectory(output: Path?): Path {
        if (output == null) return Path.of(DEFAULT_EXPORT_DIRECTORY)
        val parent = output.parent
        return if (parent != null) parent.resolve(DEFAULT_EXPORT_DIRECTORY) else Path.of(DEFAULT_EXPORT_DIRECTORY)
    }

    private fun exportScenesIfRequested(
        options: GodotMigrateOptions,
        inventory: SceneInventoryReport,
        projectDirectory: Path,
    ): SceneExportReport {
        val executable = options.godot ?: return SceneExportReport.disabled()
        val exportDirectory = options.exportDirectory ?: defaultExportDirectory(options.output)
        val displayDirectory = exportDirectory.toString().replace('\\', '/')
        if (options.dryRun) {
            return SceneExportReport.skipped(
                message = "dry run; no files written",
                outputDirectory = displayDirectory,
            )
        }
        if (inventory.scenes.isEmpty()) {
            return SceneExportReport.skipped(
                message = "no .tscn scenes to export",
                outputDirectory = displayDirectory,
            )
        }
        val outcome = GodotSceneExporter.export(
            projectDirectory = projectDirectory,
            scenePaths = inventory.scenes.map { it.path },
            executable = executable,
            outputDirectory = exportDirectory,
            displayOutputDirectory = displayDirectory,
            runner = options.processRunner,
        )
        writeSceneDocuments(exportDirectory, outcome.manifest, projectDirectory.fileName?.toString() ?: "godot-project")
        return outcome.report
    }

    private fun writeSceneDocuments(exportDirectory: Path, manifest: GodotSceneExportManifest?, projectName: String) {
        val scenes = manifest?.scenes ?: return
        val outDir = exportDirectory.resolve("scene-documents")
        Files.createDirectories(outDir)
        for (scene in scenes) {
            if (scene.status != SceneExportStatus.SUCCEEDED && scene.status != SceneExportStatus.PARTIAL) continue
            val doc = GodotSceneDocumentMapper.map(scene, projectName)
            val name = scene.path.substringAfterLast('/').substringBeforeLast('.').ifBlank { doc.id }
            val file = outDir.resolve("$name.scene.json")
            val mapper = com.fasterxml.jackson.databind.ObjectMapper()
                .registerModule(com.fasterxml.jackson.module.kotlin.KotlinModule.Builder().build())
                .setSerializationInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            Files.writeString(file, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(doc) + "\n", Charsets.UTF_8)
        }
    }

    /**
     * Resolves `config/input-map.json`: explicit path first, then the nearest
     * ancestor of the working directory that contains it.
     */
    fun resolveDefaultMapPath(explicit: Path?, workingDirectory: Path = Path.of(".")): Path {
        if (explicit != null) return explicit.toAbsolutePath().normalize()
        var directory = workingDirectory.toAbsolutePath().normalize()
        while (true) {
            val candidate = directory.resolve(DEFAULT_MAP_RELATIVE)
            if (Files.isRegularFile(candidate)) return candidate
            directory = directory.parent ?: return workingDirectory
                .toAbsolutePath()
                .normalize()
                .resolve(DEFAULT_MAP_RELATIVE)
        }
    }
}
