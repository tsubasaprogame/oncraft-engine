package org.oncraft.migrate.godot

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonPropertyOrder
import com.fasterxml.jackson.core.util.DefaultIndenter
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.Comparator
import kotlin.math.ceil
import kotlin.math.max

/** Stable status values for the optional GDScript analysis block. */
object GdscriptAnalysisStatus {
    const val DISABLED: String = "disabled"
    const val SKIPPED: String = "skipped"
    const val SUCCEEDED: String = "succeeded"
    const val PARTIAL: String = "partial"
    const val FAILED: String = "failed"
    const val UNAVAILABLE: String = "unavailable"
}

/** Stable warning codes emitted by optional GDScript analysis. */
object GdscriptAnalysisWarningCodes {
    const val ANALYZER_UNAVAILABLE: String = "GDSCRIPT_ANALYZER_UNAVAILABLE"
    const val PYTHON_NOT_FOUND: String = "GDSCRIPT_PYTHON_NOT_FOUND"
    const val EXECUTION_FAILED: String = "GDSCRIPT_ANALYSIS_EXECUTION_FAILED"
    const val EXIT_NONZERO: String = "GDSCRIPT_ANALYSIS_EXIT_NONZERO"
    const val OUTPUT_MISSING: String = "GDSCRIPT_ANALYSIS_OUTPUT_MISSING"
    const val OUTPUT_INVALID: String = "GDSCRIPT_ANALYSIS_OUTPUT_INVALID"
    const val SCRIPT_LIMIT_REACHED: String = "GDSCRIPT_SCRIPT_LIMIT_REACHED"
    const val SCRIPT_READ_FAILED: String = "GDSCRIPT_SCRIPT_READ_FAILED"
    const val SCRIPT_PARSE_FAILED: String = "GDSCRIPT_SCRIPT_PARSE_FAILED"
    const val SCRIPT_RESULT_MISSING: String = "GDSCRIPT_SCRIPT_RESULT_MISSING"
    const val SCRIPT_UNSAFE_PATH: String = "GDSCRIPT_SCRIPT_UNSAFE_PATH"
}

@JsonPropertyOrder("code", "file", "message")
data class ScriptAnalysisWarning(
    val code: String,
    val file: String? = null,
    val message: String,
)

@JsonPropertyOrder("name", "ownerClass", "static", "parameters", "returnType", "line")
data class ScriptFunction(
    val name: String,
    val ownerClass: String? = null,
    val static: Boolean = false,
    val parameters: List<String> = emptyList(),
    val returnType: String? = null,
    val line: Int = 1,
)

@JsonPropertyOrder("name", "line", "parameters")
data class ScriptSignal(
    val name: String,
    val line: Int = 1,
    val parameters: List<String> = emptyList(),
)

@JsonPropertyOrder("name", "type", "defaultValue", "annotations", "line")
data class ScriptExport(
    val name: String,
    val type: String? = null,
    val defaultValue: String? = null,
    val annotations: List<String> = emptyList(),
    val line: Int = 1,
)

@JsonPropertyOrder("name", "type", "value", "line")
data class ScriptConstant(
    val name: String,
    val type: String? = null,
    val value: String? = null,
    val line: Int = 1,
)

@JsonPropertyOrder("path", "line", "kind")
data class ScriptNodePathReference(
    val path: String,
    val line: Int = 1,
    val kind: String,
)

@JsonPropertyOrder("name", "count", "lines")
data class ScriptApiUsage(
    val name: String,
    val count: Int = 1,
    val lines: List<Int> = emptyList(),
)

@JsonPropertyOrder("kind", "line", "detail")
data class ScriptDynamicConstruct(
    val kind: String,
    val line: Int = 1,
    val detail: String,
)

@JsonPropertyOrder(
    "path",
    "status",
    "error",
    "extends",
    "className",
    "lineCount",
    "codeLineCount",
    "commentLineCount",
    "blankLineCount",
    "functions",
    "signals",
    "exports",
    "constants",
    "nodePaths",
    "engineApis",
    "dynamicConstructs",
    "portComplexity",
    "estimatedManualPortHours",
)
data class ScriptAnalysis(
    val path: String,
    val status: String,
    val error: String? = null,
    val extends: String? = null,
    val className: String? = null,
    val lineCount: Int = 0,
    val codeLineCount: Int = 0,
    val commentLineCount: Int = 0,
    val blankLineCount: Int = 0,
    val functions: List<ScriptFunction> = emptyList(),
    val signals: List<ScriptSignal> = emptyList(),
    val exports: List<ScriptExport> = emptyList(),
    val constants: List<ScriptConstant> = emptyList(),
    val nodePaths: List<ScriptNodePathReference> = emptyList(),
    val engineApis: List<ScriptApiUsage> = emptyList(),
    val dynamicConstructs: List<ScriptDynamicConstruct> = emptyList(),
    val portComplexity: String = "low",
    val estimatedManualPortHours: Double = 0.0,
)

/**
 * Additive report block describing optional GDScript analysis with external
 * `gdtoolkit`. It is an inventory for a manual port, not a transpiler.
 */
@JsonPropertyOrder(
    "enabled",
    "status",
    "message",
    "analyzer",
    "analyzerVersion",
    "scriptsScanned",
    "scriptsAnalyzed",
    "scriptsFailed",
    "scriptsSkipped",
    "totalLines",
    "totalCodeLines",
    "totalFunctions",
    "totalSignals",
    "totalExports",
    "totalConstants",
    "totalNodePaths",
    "totalDynamicConstructs",
    "estimatedManualPortHours",
    "scripts",
    "warnings",
)
data class GdscriptAnalysisReport(
    val enabled: Boolean = true,
    val status: String,
    val message: String? = null,
    val analyzer: String = "gdtoolkit.parser",
    val analyzerVersion: String? = null,
    val scriptsScanned: Int = 0,
    val scriptsAnalyzed: Int = 0,
    val scriptsFailed: Int = 0,
    val scriptsSkipped: Int = 0,
    val totalLines: Int = 0,
    val totalCodeLines: Int = 0,
    val totalFunctions: Int = 0,
    val totalSignals: Int = 0,
    val totalExports: Int = 0,
    val totalConstants: Int = 0,
    val totalNodePaths: Int = 0,
    val totalDynamicConstructs: Int = 0,
    val estimatedManualPortHours: Double = 0.0,
    val scripts: List<ScriptAnalysis> = emptyList(),
    val warnings: List<ScriptAnalysisWarning> = emptyList(),
) {
    companion object {
        const val FORMAT: String = "oncraft.gdscript-analysis"
        const val VERSION: Int = 1

        fun disabled(): GdscriptAnalysisReport = GdscriptAnalysisReport(
            enabled = false,
            status = GdscriptAnalysisStatus.DISABLED,
        )
    }
}

@JsonPropertyOrder("format", "version", "projectDirectory", "scripts")
internal data class GdscriptAnalysisRequest(
    val format: String = GdscriptAnalysisInvocation.REQUEST_FORMAT,
    val version: Int = GdscriptAnalysisInvocation.REQUEST_VERSION,
    val projectDirectory: String,
    val scripts: List<String>,
)

@JsonIgnoreProperties(ignoreUnknown = true)
private data class RawAnalysisResult(
    val format: String? = null,
    val version: Int? = null,
    val status: String? = null,
    val analyzerVersion: String? = null,
    val error: String? = null,
    val scripts: List<RawScriptResult>? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
private data class RawScriptResult(
    val path: String? = null,
    val status: String? = null,
    val errorKind: String? = null,
    val error: String? = null,
    val extends: String? = null,
    val className: String? = null,
    val lineCount: Int? = null,
    val codeLineCount: Int? = null,
    val commentLineCount: Int? = null,
    val blankLineCount: Int? = null,
    val functions: List<ScriptFunction>? = null,
    val signals: List<ScriptSignal>? = null,
    val exports: List<ScriptExport>? = null,
    val constants: List<ScriptConstant>? = null,
    val nodePaths: List<ScriptNodePathReference>? = null,
    val engineApis: List<ScriptApiUsage>? = null,
    val dynamicConstructs: List<ScriptDynamicConstruct>? = null,
)

internal object GdscriptAnalysisInvocation {
    const val SCRIPT_RESOURCE_PATH: String = "/godot/gdscript_analyze.py"
    const val REQUEST_FORMAT: String = "oncraft.gdscript-analysis-request"
    const val REQUEST_VERSION: Int = 1
    const val PROBE_CODE: String = "import gdtoolkit.parser"
    const val WORKSPACE_PREFIX: String = "oncraft-gdscript-analysis-"

    fun loadScriptResource(): String {
        val stream = GdscriptAnalysisInvocation::class.java.getResourceAsStream(SCRIPT_RESOURCE_PATH)
            ?: error("Missing bundled GDScript analysis resource $SCRIPT_RESOURCE_PATH")
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    fun probeArguments(): List<String> = listOf("-c", PROBE_CODE)

    fun arguments(
        scriptFile: Path,
        requestFile: Path,
        resultFile: Path,
    ): List<String> = listOf(
        scriptFile.toAbsolutePath().normalize().toString(),
        "--request",
        requestFile.toAbsolutePath().normalize().toString(),
        "--output",
        resultFile.toAbsolutePath().normalize().toString(),
    )
}

/** Path-safety helpers for project-relative `.gd` paths. */
internal object GdscriptScriptPaths {
    /** Accepts only normalized forward-slash relative paths without `.`/`..` parts. */
    fun normalizeRelative(relative: String): String? {
        val text = relative.replace('\\', '/')
        if (text.isEmpty() || text.startsWith("/")) return null
        if (text.length >= 2 && text[1] == ':') return null
        val parts = text.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." }) return null
        return parts.joinToString("/")
    }
}

internal object GdscriptScriptInventory {
    private val SKIPPED_DIRECTORIES = setOf(".godot", ".git", "node_modules", "build")

    fun collect(projectDirectory: Path): List<String> {
        if (!Files.isDirectory(projectDirectory)) return emptyList()
        val root = projectDirectory.toAbsolutePath().normalize()
        val scripts = ArrayList<String>()
        runCatching {
            Files.walk(root).use { stream ->
                stream.forEach { path ->
                    if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return@forEach
                    if (Files.isSymbolicLink(path)) return@forEach
                    val relative = root.relativize(path)
                    if (relative.any { it.toString() in SKIPPED_DIRECTORIES }) return@forEach
                    if (!path.fileName.toString().lowercase().endsWith(".gd")) return@forEach
                    val normalized = GdscriptScriptPaths.normalizeRelative(
                        relative.joinToString("/") { it.toString() },
                    )
                    if (normalized != null) scripts += normalized
                }
            }
        }
        return scripts.distinct().sorted()
    }
}

/**
 * Optional GDScript analysis through externally installed `gdtoolkit`.
 *
 * No Python package or binary is bundled or installed. Unit tests inject a
 * [GodotProcessRunner] and never need Python in CI. Missing Python/gdtoolkit
 * or analyzer failures degrade to an explicit report status and warnings; the
 * input-map migration still succeeds. The analyzer never transpiles scripts.
 */
object GdscriptAnalyzer {
    const val MAX_SCRIPTS: Int = 1000
    const val PROBE_TIMEOUT_SECONDS: Long = 60
    const val ANALYSIS_TIMEOUT_SECONDS: Long = DefaultGodotProcessRunner.DEFAULT_TIMEOUT_SECONDS
    private const val MAX_PROCESS_DETAILS: Int = 400
    private const val MAX_FIELD_LENGTH: Int = 200

    private val INSTALL_HINT: String =
        "install Python 3.11+ and gdtoolkit separately; this tool never installs or downloads it"

    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())

    private val prettyPrinter: DefaultPrettyPrinter = DefaultPrettyPrinter()
        .withArrayIndenter(DefaultIndenter("  ", "\n"))
        .withObjectIndenter(DefaultIndenter("  ", "\n"))

    fun analyze(
        projectDirectory: Path,
        python: Path? = null,
        runner: GodotProcessRunner = DefaultGodotProcessRunner,
        maxScripts: Int = MAX_SCRIPTS,
    ): GdscriptAnalysisReport {
        val scripts = GdscriptScriptInventory.collect(projectDirectory)
        if (scripts.isEmpty()) {
            return GdscriptAnalysisReport(
                status = GdscriptAnalysisStatus.SKIPPED,
                message = "no .gd scripts found",
            )
        }
        val limit = maxScripts.coerceAtLeast(0)
        val considered = scripts.take(limit)
        val skippedByLimit = scripts.size - considered.size
        val limitWarnings = ArrayList<ScriptAnalysisWarning>()
        if (skippedByLimit > 0) {
            limitWarnings += ScriptAnalysisWarning(
                code = GdscriptAnalysisWarningCodes.SCRIPT_LIMIT_REACHED,
                file = null,
                message = "GDScript analysis limit reached: selected the first $limit of " +
                    "${scripts.size} .gd files in path order; $skippedByLimit file(s) were skipped",
            )
        }
        if (considered.isEmpty()) {
            return GdscriptAnalysisReport(
                status = GdscriptAnalysisStatus.SKIPPED,
                message = "no .gd scripts selected for analysis",
                scriptsScanned = scripts.size,
                scriptsSkipped = skippedByLimit,
                warnings = limitWarnings.sortedWith(warningComparator()),
            )
        }
        val pythonRaw = python ?: Path.of("python")
        val normalizedProject = projectDirectory.toAbsolutePath().normalize()
        val replacements = mutableListOf(normalizedProject to "<project>")

        val resolved = GodotExecutableResolver.resolve(pythonRaw)
        if (resolved == null) {
            val message = "Python executable not found: '$pythonRaw'; $INSTALL_HINT"
            return baseFailure(
                status = GdscriptAnalysisStatus.UNAVAILABLE,
                message = message,
                scanned = scripts.size,
                skipped = scripts.size,
                warnings = listOf(
                    ScriptAnalysisWarning(
                        GdscriptAnalysisWarningCodes.PYTHON_NOT_FOUND,
                        null,
                        message,
                    ),
                ),
            )
        }

        val probeRequest = GodotProcessRequest(
            executable = resolved,
            arguments = GdscriptAnalysisInvocation.probeArguments(),
            workingDirectory = normalizedProject,
            timeoutSeconds = PROBE_TIMEOUT_SECONDS,
        )
        val probe = try {
            runner.run(probeRequest)
        } catch (error: Exception) {
            val message = "cannot run Python executable '$pythonRaw': " +
                sanitize(cleanErrorMessage(error), replacements)
            return baseFailure(
                status = GdscriptAnalysisStatus.FAILED,
                message = message,
                scanned = scripts.size,
                skipped = scripts.size,
                warnings = listOf(
                    ScriptAnalysisWarning(
                        GdscriptAnalysisWarningCodes.EXECUTION_FAILED,
                        null,
                        message,
                    ),
                ),
            )
        }
        if (probe.exitCode != 0) {
            val details = processDetails(probe, replacements)
            val base = "gdtoolkit.parser is not available for '$pythonRaw' " +
                "(gdtoolkit is an optional external Python package); $INSTALL_HINT"
            val message = if (details.isEmpty()) base else "$base: $details"
            return baseFailure(
                status = GdscriptAnalysisStatus.UNAVAILABLE,
                message = message,
                scanned = scripts.size,
                skipped = scripts.size,
                warnings = listOf(
                    ScriptAnalysisWarning(
                        GdscriptAnalysisWarningCodes.ANALYZER_UNAVAILABLE,
                        null,
                        message,
                    ),
                ),
            )
        }

        val warnings = ArrayList<ScriptAnalysisWarning>()
        warnings += limitWarnings

        val workspace = try {
            Files.createTempDirectory(GdscriptAnalysisInvocation.WORKSPACE_PREFIX)
        } catch (error: Exception) {
            val message = "cannot create temporary GDScript analysis workspace: " +
                cleanErrorMessage(error)
            return baseFailure(
                status = GdscriptAnalysisStatus.FAILED,
                message = message,
                scanned = scripts.size,
                skipped = scripts.size,
                warnings = listOf(
                    ScriptAnalysisWarning(
                        GdscriptAnalysisWarningCodes.EXECUTION_FAILED,
                        null,
                        message,
                    ),
                ),
            )
        }
        replacements.add(0, workspace to "<work>")

        try {
            val scriptFile = workspace.resolve("gdscript_analyze.py")
            Files.writeString(
                scriptFile,
                GdscriptAnalysisInvocation.loadScriptResource(),
                Charsets.UTF_8,
            )
            val requestFile = workspace.resolve("request.json")
            val request = GdscriptAnalysisRequest(
                projectDirectory = forwardSlashes(normalizedProject),
                scripts = considered,
            )
            Files.writeString(
                requestFile,
                mapper.writer(prettyPrinter).writeValueAsString(request) + "\n",
                Charsets.UTF_8,
            )
            val resultFile = workspace.resolve("result.json")
            val processResult = try {
                runner.run(
                    GodotProcessRequest(
                        executable = resolved,
                        arguments = GdscriptAnalysisInvocation.arguments(
                            scriptFile = scriptFile,
                            requestFile = requestFile,
                            resultFile = resultFile,
                        ),
                        workingDirectory = normalizedProject,
                        timeoutSeconds = ANALYSIS_TIMEOUT_SECONDS,
                    ),
                )
            } catch (error: Exception) {
                val message = sanitize(
                    "cannot run GDScript analyzer: ${cleanErrorMessage(error)}",
                    replacements,
                )
                return baseFailure(
                    status = GdscriptAnalysisStatus.FAILED,
                    message = message,
                    scanned = scripts.size,
                    skipped = scripts.size,
                    warnings = listOf(
                        ScriptAnalysisWarning(
                            GdscriptAnalysisWarningCodes.EXECUTION_FAILED,
                            null,
                            message,
                        ),
                    ),
                )
            }

            if (processResult.exitCode != 0) {
                val details = processDetails(processResult, replacements)
                val base = "GDScript analyzer exited with code ${processResult.exitCode}"
                val message = if (details.isEmpty()) base else "$base: $details"
                return baseFailure(
                    status = GdscriptAnalysisStatus.FAILED,
                    message = message,
                    scanned = scripts.size,
                    skipped = scripts.size,
                    warnings = listOf(
                        ScriptAnalysisWarning(
                            GdscriptAnalysisWarningCodes.EXIT_NONZERO,
                            null,
                            message,
                        ),
                    ),
                )
            }

            if (!Files.isRegularFile(resultFile)) {
                val message = "GDScript analyzer did not write its result JSON"
                return baseFailure(
                    status = GdscriptAnalysisStatus.FAILED,
                    message = message,
                    scanned = scripts.size,
                    skipped = scripts.size,
                    warnings = listOf(
                        ScriptAnalysisWarning(
                            GdscriptAnalysisWarningCodes.OUTPUT_MISSING,
                            null,
                            message,
                        ),
                    ),
                )
            }
            val resultText = try {
                Files.readString(resultFile, Charsets.UTF_8)
            } catch (error: Exception) {
                val message = "cannot read GDScript analyzer result: " +
                    sanitize(cleanErrorMessage(error), replacements)
                return baseFailure(
                    status = GdscriptAnalysisStatus.FAILED,
                    message = message,
                    scanned = scripts.size,
                    skipped = scripts.size,
                    warnings = listOf(
                        ScriptAnalysisWarning(
                            GdscriptAnalysisWarningCodes.OUTPUT_INVALID,
                            null,
                            message,
                        ),
                    ),
                )
            }
            val raw = try {
                mapper.readValue(resultText, RawAnalysisResult::class.java)
            } catch (error: Exception) {
                val message = "cannot parse GDScript analyzer result: " +
                    sanitize(cleanErrorMessage(error), replacements)
                return baseFailure(
                    status = GdscriptAnalysisStatus.FAILED,
                    message = message,
                    scanned = scripts.size,
                    skipped = scripts.size,
                    warnings = listOf(
                        ScriptAnalysisWarning(
                            GdscriptAnalysisWarningCodes.OUTPUT_INVALID,
                            null,
                            message,
                        ),
                    ),
                )
            }
            if (raw.format != GdscriptAnalysisReport.FORMAT ||
                raw.version != GdscriptAnalysisReport.VERSION
            ) {
                val message = "unsupported GDScript analyzer result format " +
                    "'${raw.format ?: "(none)"}' version ${raw.version ?: "(none)"}; " +
                    "expected ${GdscriptAnalysisReport.FORMAT} v${GdscriptAnalysisReport.VERSION}"
                return baseFailure(
                    status = GdscriptAnalysisStatus.FAILED,
                    message = message,
                    scanned = scripts.size,
                    skipped = scripts.size,
                    warnings = listOf(
                        ScriptAnalysisWarning(
                            GdscriptAnalysisWarningCodes.OUTPUT_INVALID,
                            null,
                            message,
                        ),
                    ),
                )
            }
            if (raw.status == "unavailable") {
                val detail = raw.error?.let { sanitize(it, replacements) }
                val base = "gdtoolkit.parser is not available for '$pythonRaw' " +
                    "(gdtoolkit is an optional external Python package); $INSTALL_HINT"
                val message = if (detail.isNullOrEmpty()) base else "$base: $detail"
                return baseFailure(
                    status = GdscriptAnalysisStatus.UNAVAILABLE,
                    message = message,
                    scanned = scripts.size,
                    skipped = scripts.size,
                    warnings = listOf(
                        ScriptAnalysisWarning(
                            GdscriptAnalysisWarningCodes.ANALYZER_UNAVAILABLE,
                            null,
                            message,
                        ),
                    ),
                )
            }
            if (raw.status != "ok") {
                val detail = raw.error?.let { sanitize(it, replacements) }
                val base = "GDScript analyzer failed"
                val message = if (detail.isNullOrEmpty()) base else "$base: $detail"
                return baseFailure(
                    status = GdscriptAnalysisStatus.FAILED,
                    message = message,
                    scanned = scripts.size,
                    skipped = scripts.size,
                    warnings = listOf(
                        ScriptAnalysisWarning(
                            GdscriptAnalysisWarningCodes.EXECUTION_FAILED,
                            null,
                            message,
                        ),
                    ),
                )
            }

            val requested = considered.toSet()
            val rawByPath = LinkedHashMap<String, RawScriptResult>()
            for (entry in raw.scripts.orEmpty()) {
                val rawPath = entry.path.orEmpty()
                val normalizedPath = GdscriptScriptPaths.normalizeRelative(rawPath)
                if (normalizedPath == null || normalizedPath !in requested) {
                    val file = rawPath.take(MAX_FIELD_LENGTH)
                    warnings += ScriptAnalysisWarning(
                        GdscriptAnalysisWarningCodes.SCRIPT_UNSAFE_PATH,
                        file.ifEmpty { null },
                        "analyzer returned an unexpected or unsafe script path; entry ignored",
                    )
                    continue
                }
                if (rawByPath.putIfAbsent(normalizedPath, entry) != null) {
                    warnings += ScriptAnalysisWarning(
                        GdscriptAnalysisWarningCodes.OUTPUT_INVALID,
                        normalizedPath,
                        "duplicate script analysis entry ignored",
                    )
                }
            }

            val scriptReports = ArrayList<ScriptAnalysis>()
            var analyzed = 0
            var failed = 0
            for (path in considered) {
                val entry = rawByPath[path]
                if (entry == null) {
                    val error = "script is missing from the analyzer output"
                    scriptReports += failedScript(path, error)
                    warnings += ScriptAnalysisWarning(
                        GdscriptAnalysisWarningCodes.SCRIPT_RESULT_MISSING,
                        path,
                        error,
                    )
                    failed += 1
                    continue
                }
                if (entry.status != "analyzed") {
                    val error = sanitize(
                        entry.error?.takeIf { it.isNotBlank() }
                            ?: "analyzer reported status '${entry.status ?: "(none)"}'",
                        replacements,
                        maxLength = MAX_PROCESS_DETAILS,
                    )
                    val code = when (entry.errorKind) {
                        "read" -> GdscriptAnalysisWarningCodes.SCRIPT_READ_FAILED
                        "path" -> GdscriptAnalysisWarningCodes.SCRIPT_UNSAFE_PATH
                        else -> GdscriptAnalysisWarningCodes.SCRIPT_PARSE_FAILED
                    }
                    scriptReports += failedScript(path, error)
                    warnings += ScriptAnalysisWarning(code, path, error)
                    failed += 1
                    continue
                }
                scriptReports += normalizeScript(path, entry)
                analyzed += 1
            }

            val status = when {
                failed > 0 && analyzed == 0 -> GdscriptAnalysisStatus.FAILED
                failed > 0 || skippedByLimit > 0 -> GdscriptAnalysisStatus.PARTIAL
                else -> GdscriptAnalysisStatus.SUCCEEDED
            }
            val message = when (status) {
                GdscriptAnalysisStatus.PARTIAL ->
                    "analyzed $analyzed of ${considered.size} .gd scripts" +
                        if (skippedByLimit > 0) "; $skippedByLimit file(s) skipped by limit" else ""

                GdscriptAnalysisStatus.FAILED -> "no GDScript files were analyzed successfully"
                else -> null
            }
            val totals = scriptReports.filter { it.status == "analyzed" }
            return GdscriptAnalysisReport(
                status = status,
                message = message,
                analyzerVersion = raw.analyzerVersion?.let { cleanText(it, 80) },
                scriptsScanned = scripts.size,
                scriptsAnalyzed = analyzed,
                scriptsFailed = failed,
                scriptsSkipped = skippedByLimit,
                totalLines = totals.sumOf { it.lineCount },
                totalCodeLines = totals.sumOf { it.codeLineCount },
                totalFunctions = totals.sumOf { it.functions.size },
                totalSignals = totals.sumOf { it.signals.size },
                totalExports = totals.sumOf { it.exports.size },
                totalConstants = totals.sumOf { it.constants.size },
                totalNodePaths = totals.sumOf { it.nodePaths.size },
                totalDynamicConstructs = totals.sumOf { it.dynamicConstructs.size },
                estimatedManualPortHours = totals.sumOf { it.estimatedManualPortHours },
                scripts = scriptReports,
                warnings = warnings.sortedWith(warningComparator()),
            )
        } finally {
            deleteRecursively(workspace)
        }
    }

    private fun normalizeScript(path: String, raw: RawScriptResult): ScriptAnalysis {
        val functions = raw.functions.orEmpty().map { function ->
            ScriptFunction(
                name = cleanText(function.name) ?: "",
                ownerClass = cleanText(function.ownerClass),
                static = function.static,
                parameters = function.parameters.mapNotNull { cleanText(it) },
                returnType = cleanText(function.returnType),
                line = function.line.coerceAtLeast(1),
            )
        }.sortedWith(
            compareBy({ it.ownerClass.orEmpty() }, { it.line }, { it.name }, { it.parameters.joinToString(",") }),
        )
        val signals = raw.signals.orEmpty().map { signal ->
            ScriptSignal(
                name = cleanText(signal.name) ?: "",
                line = signal.line.coerceAtLeast(1),
                parameters = signal.parameters.mapNotNull { cleanText(it) },
            )
        }.sortedWith(compareBy({ it.line }, { it.name }))
        val exports = raw.exports.orEmpty().map { export ->
            ScriptExport(
                name = cleanText(export.name) ?: "",
                type = cleanText(export.type),
                defaultValue = cleanLiteral(export.defaultValue),
                annotations = export.annotations.mapNotNull { cleanText(it) }.distinct().sorted(),
                line = export.line.coerceAtLeast(1),
            )
        }.sortedWith(compareBy({ it.line }, { it.name }))
        val constants = raw.constants.orEmpty().map { constant ->
            ScriptConstant(
                name = cleanText(constant.name) ?: "",
                type = cleanText(constant.type),
                value = cleanLiteral(constant.value),
                line = constant.line.coerceAtLeast(1),
            )
        }.sortedWith(compareBy({ it.line }, { it.name }))
        val nodePaths = raw.nodePaths.orEmpty().map { reference ->
            ScriptNodePathReference(
                path = cleanText(reference.path.replace('\\', '/')) ?: "",
                line = reference.line.coerceAtLeast(1),
                kind = cleanText(reference.kind) ?: "",
            )
        }.filter { it.path.isNotEmpty() }
            .sortedWith(compareBy({ it.line }, { it.kind }, { it.path }))
            .distinct()
        val engineApis = raw.engineApis.orEmpty().map { api ->
            ScriptApiUsage(
                name = cleanText(api.name) ?: "",
                count = api.count.coerceAtLeast(1),
                lines = api.lines.map { it.coerceAtLeast(1) }.distinct().sorted(),
            )
        }.filter { it.name.isNotEmpty() }
            .sortedBy { it.name }
            .distinct()
        val dynamicConstructs = raw.dynamicConstructs.orEmpty().map { construct ->
            ScriptDynamicConstruct(
                kind = cleanText(construct.kind) ?: "",
                line = construct.line.coerceAtLeast(1),
                detail = cleanText(construct.detail) ?: "",
            )
        }.filter { it.kind.isNotEmpty() }
            .sortedWith(compareBy({ it.line }, { it.kind }, { it.detail }))
            .distinct()

        val lineCount = raw.lineCount?.coerceAtLeast(0) ?: 0
        val codeLineCount = (raw.codeLineCount?.coerceAtLeast(0) ?: 0).coerceAtMost(lineCount)
        val commentLineCount = (raw.commentLineCount?.coerceAtLeast(0) ?: 0)
            .coerceAtMost(lineCount - codeLineCount)
        val blankLineCount = (raw.blankLineCount?.coerceAtLeast(0) ?: 0)
            .coerceAtMost(lineCount - codeLineCount - commentLineCount)
        val apiCount = engineApis.sumOf { it.count }
        val rawScore = lineCount / 10.0 +
            functions.size * 1.5 +
            signals.size * 0.5 +
            exports.size * 0.25 +
            constants.size * 0.1 +
            nodePaths.size * 0.25 +
            dynamicConstructs.size * 1.0 +
            apiCount * 0.1
        val halfHours = max(1, ceil(rawScore * 2.0).toInt())
        val hours = halfHours / 2.0
        val complexity = when {
            hours <= 4.0 -> "low"
            hours <= 16.0 -> "medium"
            else -> "high"
        }
        return ScriptAnalysis(
            path = path,
            status = "analyzed",
            extends = cleanText(raw.extends),
            className = cleanText(raw.className),
            lineCount = lineCount,
            codeLineCount = codeLineCount,
            commentLineCount = commentLineCount,
            blankLineCount = blankLineCount,
            functions = functions,
            signals = signals,
            exports = exports,
            constants = constants,
            nodePaths = nodePaths,
            engineApis = engineApis,
            dynamicConstructs = dynamicConstructs,
            portComplexity = complexity,
            estimatedManualPortHours = hours,
        )
    }

    private fun failedScript(path: String, error: String): ScriptAnalysis = ScriptAnalysis(
        path = path,
        status = "failed",
        error = error,
    )

    private fun baseFailure(
        status: String,
        message: String,
        scanned: Int,
        skipped: Int,
        warnings: List<ScriptAnalysisWarning>,
    ): GdscriptAnalysisReport = GdscriptAnalysisReport(
        status = status,
        message = message,
        scriptsScanned = scanned,
        scriptsFailed = if (status == GdscriptAnalysisStatus.FAILED) skipped else 0,
        scriptsSkipped = if (status == GdscriptAnalysisStatus.UNAVAILABLE) skipped else 0,
        warnings = warnings,
    )

    private fun processDetails(
        result: GodotProcessResult,
        replacements: List<Pair<Path, String>>,
    ): String {
        val combined = listOf(result.stderr.trim(), result.stdout.trim())
            .filter { it.isNotEmpty() }
            .joinToString(" ")
        return sanitize(combined, replacements, maxLength = MAX_PROCESS_DETAILS)
    }

    private fun sanitize(
        text: String,
        replacements: List<Pair<Path, String>>,
        maxLength: Int = MAX_FIELD_LENGTH,
    ): String {
        var sanitized = text
        for ((path, placeholder) in replacements) {
            val raw = path.toString()
            val forward = raw.replace('\\', '/')
            if (raw.isNotEmpty()) sanitized = sanitized.replace(raw, placeholder)
            if (forward.isNotEmpty()) sanitized = sanitized.replace(forward, placeholder)
        }
        sanitized = sanitized.replace(Regex("\\s+"), " ").trim()
        if (sanitized.length > maxLength) {
            sanitized = sanitized.take(maxLength - 3) + "..."
        }
        return sanitized
    }

    private fun cleanErrorMessage(error: Exception): String =
        (error.message?.takeIf { it.isNotBlank() } ?: error::class.simpleName ?: "error")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun cleanText(value: String?, maxLength: Int = MAX_FIELD_LENGTH): String? {
        if (value == null) return null
        val text = value.replace(Regex("\\s+"), " ").trim()
        if (text.isEmpty()) return null
        return if (text.length > maxLength) text.take(maxLength - 3) + "..." else text
    }

    private fun cleanLiteral(value: String?): String? {
        if (value == null) return null
        val text = value.trim()
        if (text.isEmpty()) return null
        return if (text.length > MAX_PROCESS_DETAILS) text.take(MAX_PROCESS_DETAILS - 3) + "..." else text
    }

    private fun warningComparator(): Comparator<ScriptAnalysisWarning> =
        compareBy({ it.file.orEmpty() }, { it.code }, { it.message })

    private fun forwardSlashes(path: Path): String = path.toString().replace('\\', '/')

    private fun deleteRecursively(directory: Path) {
        if (!Files.exists(directory)) return
        runCatching {
            Files.walk(directory).use { stream ->
                stream.sorted(Comparator.reverseOrder()).forEach { path ->
                    runCatching { Files.deleteIfExists(path) }
                }
            }
        }
    }
}
