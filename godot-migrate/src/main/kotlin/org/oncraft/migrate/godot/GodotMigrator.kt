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

    fun migrate(options: GodotMigrateOptions): GodotMigrationResult {
        val projectDirectory = options.projectDirectory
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

        val report = GodotMigrationReportBuilder.build(
            project = project,
            conversion = conversion,
            config = InputMapConfig.fromJson(configJson),
            projectDirectory = projectDirectory,
            outputPath = options.output,
            includeScenes = options.scenes,
        )
        return GodotMigrationResult(
            project = project,
            conversion = conversion,
            config = InputMapConfig.fromJson(configJson),
            configJson = configJson,
            report = report,
        )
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
