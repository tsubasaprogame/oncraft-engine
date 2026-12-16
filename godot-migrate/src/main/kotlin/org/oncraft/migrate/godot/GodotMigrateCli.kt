package org.oncraft.migrate.godot

import java.io.IOException
import java.io.PrintStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Atomic text writer shared by the input map and report outputs. */
internal object AtomicTextFile {
    fun write(path: Path, content: String) {
        val absolute = path.toAbsolutePath().normalize()
        absolute.parent?.let { Files.createDirectories(it) }
        val temporary = absolute.resolveSibling(absolute.fileName.toString() + ".tmp")
        try {
            Files.writeString(temporary, content, Charsets.UTF_8)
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
            try {
                Files.deleteIfExists(temporary)
            } catch (_: Exception) {
                // Keep the original failure; temp cleanup is best effort.
            }
            throw error
        }
    }
}

class GodotMigrateCli(
    private val out: PrintStream = System.out,
    private val err: PrintStream = System.err,
    private val processRunner: GodotProcessRunner = DefaultGodotProcessRunner,
) {
    fun run(args: Array<String>): Int {
        val options = try {
            parse(args)
        } catch (error: UsageException) {
            err.println("oncraft-godot-migrate: ${error.message}")
            err.println(USAGE)
            return GodotMigrateExitCode.USAGE
        }
        if (options.help) {
            out.println(USAGE)
            return GodotMigrateExitCode.OK
        }

        val migration = try {
            GodotMigrator.migrate(
                GodotMigrateOptions(
                    projectDirectory = options.project!!,
                    output = options.output,
                    report = options.report,
                    mergeDefault = options.mergeDefault,
                    defaults = options.defaults,
                    defaultContext = options.defaultContext,
                    dryRun = options.dryRun,
                    scenes = options.scenes,
                    godot = options.godot,
                    exportDirectory = options.exportDirectory,
                    analyzeScripts = options.analyzeScripts,
                    gdtoolkitPython = options.gdtoolkitPython,
                    processRunner = processRunner,
                ),
            )
        } catch (error: GodotMigrationException) {
            err.println("oncraft-godot-migrate: ${error.message}")
            return error.exitCode
        }

        val result = migration
        val projectName = result.project.name ?: result.project.source.parent?.fileName?.toString()
            ?: "(unnamed)"
        out.println(
            "oncraft-godot-migrate: project '$projectName' (${result.project.detectedVersion.family}): " +
                "${result.report.input.actionCount} actions, " +
                "${result.report.input.eventCount} events, " +
                "${result.report.scenes.scanned} scenes, " +
                "${result.report.warnings.size} warnings",
        )

        val export = result.report.godotExport
        val exportFailed = export.enabled &&
            (export.status == SceneExportStatus.FAILED || export.status == SceneExportStatus.PARTIAL)
        if (export.enabled) {
            when (export.status) {
                SceneExportStatus.SKIPPED -> out.println(
                    "oncraft-godot-migrate: Godot scene export skipped: " +
                        (export.message ?: "skipped"),
                )

                else -> {
                    out.println(
                        "oncraft-godot-migrate: Godot scene export ${export.status}: " +
                            "${export.scenesExported}/${export.scenesRequested} scenes -> " +
                            "${export.outputDirectory ?: ""}",
                    )
                    export.manifest?.let { manifest ->
                        val directory = export.outputDirectory
                        val manifestLocation = if (directory.isNullOrEmpty()) {
                            manifest
                        } else {
                            "${directory.trimEnd('/')}/$manifest"
                        }
                        out.println("oncraft-godot-migrate: manifest -> $manifestLocation")
                    }
                    if (exportFailed) {
                        val detail = export.message?.let { ": $it" } ?: ""
                        err.println(
                            "oncraft-godot-migrate: Godot scene export ${export.status}$detail",
                        )
                        val shown = export.warnings.take(5)
                        for (warning in shown) {
                            err.println("oncraft-godot-migrate: ${warning.code}: ${warning.message}")
                        }
                        if (export.warnings.size > shown.size) {
                            err.println(
                                "oncraft-godot-migrate: ... and " +
                                    "${export.warnings.size - shown.size} more scene export " +
                                    "warning(s); see the migration report",
                            )
                        }
                    }
                }
            }
        }

        result.report.gdscriptAnalysis?.let { analysis ->
            when (analysis.status) {
                GdscriptAnalysisStatus.SKIPPED -> out.println(
                    "oncraft-godot-migrate: GDScript analysis skipped: " +
                        (analysis.message ?: "skipped"),
                )

                GdscriptAnalysisStatus.UNAVAILABLE -> out.println(
                    "oncraft-godot-migrate: GDScript analysis unavailable: " +
                        (analysis.message ?: "gdtoolkit is not available"),
                )

                GdscriptAnalysisStatus.FAILED -> {
                    out.println(
                        "oncraft-godot-migrate: GDScript analysis failed: " +
                            "${analysis.scriptsFailed}/${analysis.scriptsScanned} scripts failed",
                    )
                    analysis.message?.let { message ->
                        out.println("oncraft-godot-migrate: GDScript analysis note: $message")
                    }
                }

                else -> {
                    out.println(
                        "oncraft-godot-migrate: GDScript analysis ${analysis.status}: " +
                            "${analysis.scriptsAnalyzed}/${analysis.scriptsScanned} scripts, " +
                            "roughly ${analysis.estimatedManualPortHours} h manual port",
                    )
                    analysis.message?.let { message ->
                        out.println("oncraft-godot-migrate: GDScript analysis note: $message")
                    }
                }
            }
        }

        if (options.dryRun) {
            out.println("oncraft-godot-migrate: dry run; no files written")
            return GodotMigrateExitCode.OK
        }

        try {
            val output = options.output
                ?: return GodotMigrateExitCode.USAGE.also {
                    err.println("oncraft-godot-migrate: --out is required unless --dry-run is used")
                }
            AtomicTextFile.write(output, result.configJson)
            out.println(
                "oncraft-godot-migrate: input map -> $output " +
                    "(${result.report.input.actionCount} actions, " +
                    "${result.report.input.bindingCount} bindings)",
            )
            options.report?.let { reportPath ->
                val content = if (reportPath.toString().lowercase().endsWith(".json")) {
                    GodotMigrationReportBuilder.renderJson(result.report)
                } else {
                    GodotMigrationReportBuilder.renderMarkdown(result.report)
                }
                AtomicTextFile.write(reportPath, content)
                out.println("oncraft-godot-migrate: report -> $reportPath")
            }
        } catch (error: IOException) {
            err.println(
                "oncraft-godot-migrate: cannot write output: ${error.message ?: error::class.simpleName}",
            )
            return GodotMigrateExitCode.IO
        }
        if (exportFailed) {
            err.println(
                "oncraft-godot-migrate: Godot scene export did not complete; migration outputs " +
                    "were still written with the .tscn inventory fallback",
            )
            return GodotMigrateExitCode.IO
        }
        return GodotMigrateExitCode.OK
    }

    private fun parse(args: Array<String>): CliOptions {
        val raw = LinkedHashMap<String, String?>()
        var index = 0
        while (index < args.size) {
            val token = args[index]
            if (token == "--help" || token == "-h") {
                raw["help"] = "true"
                index += 1
                continue
            }
            if (!token.startsWith("--") || token == "--") {
                throw UsageException("unexpected argument '$token'")
            }
            val equals = token.indexOf('=')
            val key: String
            if (equals >= 0) {
                key = token.substring(2, equals)
                if (key !in OPTION_NAMES) throw UsageException("unknown option --$key")
                if (key in FLAG_OPTIONS) {
                    val value = token.substring(equals + 1)
                    if (value != "true" && value != "false") {
                        throw UsageException("--$key accepts only true or false")
                    }
                    if (raw.put(key, value) != null) throw UsageException("duplicate option --$key")
                } else {
                    val value = token.substring(equals + 1)
                    if (value.isEmpty()) throw UsageException("missing value for --$key")
                    if (raw.put(key, value) != null) throw UsageException("duplicate option --$key")
                }
                index += 1
                continue
            }
            key = token.substring(2)
            if (key !in OPTION_NAMES) throw UsageException("unknown option --$key")
            if (key in FLAG_OPTIONS) {
                if (raw.put(key, "true") != null) throw UsageException("duplicate option --$key")
                index += 1
                continue
            }
            if (index + 1 >= args.size) throw UsageException("missing value for --$key")
            if (raw.put(key, args[index + 1]) != null) throw UsageException("duplicate option --$key")
            index += 2
        }

        val help = raw["help"] == "true"
        if (help) return CliOptions(help = true)
        val project = raw["project"]?.let(Path::of)
            ?: throw UsageException("--project is required")
        val output = raw["out"]?.let(Path::of)
        val dryRun = raw["dry-run"] == "true"
        if (output == null && !dryRun) {
            throw UsageException("--out is required unless --dry-run is used")
        }
        val defaultContext = raw["default-context"] ?: "gameplay"
        if (defaultContext.isBlank() || defaultContext != defaultContext.trim()) {
            throw UsageException("--default-context must be a non-blank id without whitespace")
        }
        val scenesFlag = raw["scenes"]?.let { it == "true" }
        val noScenes = raw["no-scenes"] == "true"
        if (scenesFlag != null && noScenes) {
            throw UsageException("--scenes and --no-scenes are mutually exclusive")
        }
        val godot = raw["godot"]?.let(Path::of)
        val exportDirectory = raw["export-dir"]?.let(Path::of)
        if (godot == null && exportDirectory != null) {
            throw UsageException("--export-dir requires --godot")
        }
        if (godot != null && !(scenesFlag ?: !noScenes)) {
            throw UsageException("--godot requires the scene inventory; do not combine it with --no-scenes")
        }
        val analyzeScripts = raw["analyze-scripts"] == "true"
        val gdtoolkitPython = raw["gdtoolkit-python"]?.let { value ->
            if (value.isBlank()) {
                throw UsageException("--gdtoolkit-python must not be blank")
            }
            try {
                Path.of(value)
            } catch (_: java.nio.file.InvalidPathException) {
                throw UsageException("--gdtoolkit-python is not a valid path")
            }
        }
        if (gdtoolkitPython != null && !analyzeScripts) {
            throw UsageException("--gdtoolkit-python requires --analyze-scripts")
        }
        return CliOptions(
            help = false,
            project = project,
            output = output,
            report = raw["report"]?.let(Path::of),
            defaults = raw["defaults"]?.let(Path::of),
            mergeDefault = raw["merge-default"] == "true",
            defaultContext = defaultContext,
            dryRun = dryRun,
            scenes = scenesFlag ?: !noScenes,
            godot = godot,
            exportDirectory = exportDirectory,
            analyzeScripts = analyzeScripts,
            gdtoolkitPython = gdtoolkitPython,
        )
    }

    private data class CliOptions(
        val help: Boolean,
        val project: Path? = null,
        val output: Path? = null,
        val report: Path? = null,
        val defaults: Path? = null,
        val mergeDefault: Boolean = false,
        val defaultContext: String = "gameplay",
        val dryRun: Boolean = false,
        val scenes: Boolean = true,
        val godot: Path? = null,
        val exportDirectory: Path? = null,
        val analyzeScripts: Boolean = false,
        val gdtoolkitPython: Path? = null,
    )

    private class UsageException(message: String) : IllegalArgumentException(message)

    companion object {
        private val FLAG_OPTIONS = setOf(
            "help",
            "merge-default",
            "dry-run",
            "scenes",
            "no-scenes",
            "analyze-scripts",
        )
        private val OPTION_NAMES = FLAG_OPTIONS + setOf(
            "project",
            "out",
            "report",
            "defaults",
            "default-context",
            "godot",
            "export-dir",
            "gdtoolkit-python",
        )

        const val USAGE: String = """usage:
  oncraft-godot-migrate --project DIR --out FILE [options]

Parse a Godot 3.x/4.x project.godot and .tscn scene inventory, convert the
[input] actions into oncraft.input-map v1 and optionally write a deterministic
migration report. With --godot, an installed Godot 4.x executable is invoked
headlessly with a bundled GDScript using GLTFDocument to export .tscn scenes
to .glb plus a deterministic manifest (no Godot binary is bundled).

Options:
  --project DIR          Godot project directory containing project.godot (required)
  --out FILE             canonical input map JSON (required unless --dry-run)
  --report FILE          migration report; .json writes JSON, anything else Markdown
  --merge-default        add missing actions from the OnCraft default input map
  --defaults FILE        default map for --merge-default (default: config/input-map.json)
  --default-context ID   context for non-UI actions (default: gameplay)
  --scenes               inventory .tscn scene files (default)
  --no-scenes            skip .tscn parsing entirely (not compatible with --godot)
  --godot EXE            export .tscn scenes via installed Godot 4.x (GLTFDocument)
  --export-dir DIR       .glb + manifest.json output (default: godot-export next to --out)
  --analyze-scripts      analyze .gd scripts via external Python gdtoolkit (analysis only)
  --gdtoolkit-python EXE Python executable with gdtoolkit (default: python; requires --analyze-scripts)
  --dry-run              parse, convert and validate without writing files
  --help, -h             show this help

Scene inventory is bounded to 1000 files; if only the input map matters, use
--no-scenes to avoid reading scene files. Scene export requires an external
Godot 4.x installation; scripts, shaders, animations, UI and collision shapes
are still reported as unconverted. Missing or failing Godot falls back to the
inventory report and exits 4 after writing the input map and report.

GDScript analysis is optional and requires an externally installed Python 3.11+
and gdtoolkit package; nothing is installed or downloaded automatically. It
reports functions, signals, @export/constants, node paths, notable engine APIs,
dynamic constructs and a rough manual-port estimate; it never transpiles
GDScript. If Python or gdtoolkit is unavailable, migration still succeeds and
the report records an explicit unavailable note.

Exit codes: 0 success, 2 usage, 3 parse/validation, 4 IO."""
    }
}
