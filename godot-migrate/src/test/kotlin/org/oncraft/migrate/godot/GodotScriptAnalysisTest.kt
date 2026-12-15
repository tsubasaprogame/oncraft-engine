package org.oncraft.migrate.godot

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GodotScriptAnalysisTest {

    @TempDir
    lateinit var temporary: Path

    private val mapper = ObjectMapper()

    @Test
    fun `analysis helper resource and invocation contract are bundled`() {
        val helper = GdscriptAnalysisInvocation.loadScriptResource()
        assertTrue(helper.contains("from gdtoolkit.parser import parser"))
        assertTrue(helper.contains("--request"))
        assertTrue(helper.contains("--output"))
        assertTrue(helper.contains("oncraft.gdscript-analysis"))
        assertTrue(helper.contains("RESULT_VERSION = 1"))
        assertFalse(helper.contains("kotlinc"))
        assertFalse(helper.contains("pip install"))
        assertEquals(
            listOf("-c", "import gdtoolkit.parser"),
            GdscriptAnalysisInvocation.probeArguments(),
        )
        val script = temporary.resolve("helper.py")
        val request = temporary.resolve("request.json")
        val output = temporary.resolve("result.json")
        assertEquals(
            listOf(
                script.toAbsolutePath().normalize().toString(),
                "--request",
                request.toAbsolutePath().normalize().toString(),
                "--output",
                output.toAbsolutePath().normalize().toString(),
            ),
            GdscriptAnalysisInvocation.arguments(script, request, output),
        )
        assertEquals("scripts/player.gd", GdscriptScriptPaths.normalizeRelative("scripts\\player.gd"))
        assertEquals(null, GdscriptScriptPaths.normalizeRelative("../escape.gd"))
        assertEquals(null, GdscriptScriptPaths.normalizeRelative("/absolute.gd"))
        assertEquals(null, GdscriptScriptPaths.normalizeRelative("C:/absolute.gd"))
        assertEquals(null, GdscriptScriptPaths.normalizeRelative("scripts/./player.gd"))
    }

    @Test
    fun `project without scripts is skipped without invoking python`() {
        val project = temporary.resolve("project")
        writeFixtureProject(project)
        val runner = RecordingGodotRunner { error("analyzer must not run when no .gd files exist") }
        val report = temporary.resolve("out/report.json")
        val result = runCliWithRunner(
            runner,
            "--project", project.toString(),
            "--out", temporary.resolve("out/input-map.json").toString(),
            "--report", report.toString(),
            "--analyze-scripts",
        )
        assertEquals(0, result.exitCode, result.stderr)
        assertEquals(0, runner.invocationCount)
        assertTrue(result.stdout.contains("GDScript analysis skipped: no .gd scripts found"))

        val tree = mapper.readTree(Files.readString(report, Charsets.UTF_8))
        val analysis = assertNotNull(tree["gdscriptAnalysis"])
        assertTrue(analysis["enabled"].asBoolean())
        assertEquals(GdscriptAnalysisStatus.SKIPPED, analysis["status"].asText())
        assertEquals("no .gd scripts found", analysis["message"].asText())
        assertEquals(0, analysis["scriptsScanned"].asInt())
        assertEquals(0, analysis["scripts"].size())
        assertEquals(0, analysis["warnings"].size())
    }

    @Test
    fun `missing python executable and missing gdtoolkit degrade gracefully`() {
        val project = scriptFixtureProject()
        val missingPython = temporary.resolve("tools/does-not-exist-python.exe")
        val unusedRunner = RecordingGodotRunner { error("runner must not be called for a missing executable") }
        val missingReport = temporary.resolve("missing/report.json")
        val missing = runCliWithRunner(
            unusedRunner,
            "--project", project.toString(),
            "--out", temporary.resolve("missing/input-map.json").toString(),
            "--report", missingReport.toString(),
            "--analyze-scripts",
            "--gdtoolkit-python", missingPython.toString(),
        )
        assertEquals(0, missing.exitCode, missing.stderr)
        assertEquals(0, unusedRunner.invocationCount)
        assertTrue(missing.stdout.contains("GDScript analysis unavailable"))
        val missingTree = mapper.readTree(Files.readString(missingReport, Charsets.UTF_8))
        val missingAnalysis = missingTree["gdscriptAnalysis"]
        assertEquals(GdscriptAnalysisStatus.UNAVAILABLE, missingAnalysis["status"].asText())
        assertEquals(2, missingAnalysis["scriptsScanned"].asInt())
        assertEquals(0, missingAnalysis["scriptsAnalyzed"].asInt())
        assertEquals(2, missingAnalysis["scriptsSkipped"].asInt())
        assertEquals(
            GdscriptAnalysisWarningCodes.PYTHON_NOT_FOUND,
            missingAnalysis["warnings"][0]["code"].asText(),
        )
        assertTrue(missingAnalysis["message"].asText().contains("Python executable not found"))
        assertTrue(Files.isRegularFile(temporary.resolve("missing/input-map.json")))

        val python = fakeGodotExecutable(temporary.resolve("tools"), "fake-python.exe")
        val probeOnlyRunner = RecordingGodotRunner { request ->
            assertEquals(GdscriptAnalysisInvocation.probeArguments(), request.arguments)
            GodotProcessResult(
                exitCode = 1,
                stdout = "",
                stderr = "ModuleNotFoundError: No module named 'gdtoolkit'",
            )
        }
        val probeReport = temporary.resolve("probe/report.json")
        val unavailable = runCliWithRunner(
            probeOnlyRunner,
            "--project", project.toString(),
            "--out", temporary.resolve("probe/input-map.json").toString(),
            "--report", probeReport.toString(),
            "--analyze-scripts",
            "--gdtoolkit-python", python.toString(),
        )
        assertEquals(0, unavailable.exitCode, unavailable.stderr)
        assertEquals(1, probeOnlyRunner.invocationCount)
        assertTrue(unavailable.stdout.contains("GDScript analysis unavailable"))
        assertTrue(unavailable.stdout.contains("gdtoolkit.parser is not available"))
        val unavailableTree = mapper.readTree(Files.readString(probeReport, Charsets.UTF_8))
        val unavailableAnalysis = unavailableTree["gdscriptAnalysis"]
        assertEquals(GdscriptAnalysisStatus.UNAVAILABLE, unavailableAnalysis["status"].asText())
        assertEquals(
            GdscriptAnalysisWarningCodes.ANALYZER_UNAVAILABLE,
            unavailableAnalysis["warnings"][0]["code"].asText(),
        )
        val message = unavailableAnalysis["message"].asText()
        assertTrue(message.contains("gdtoolkit is an optional external Python package"))
        assertTrue(message.contains("never installs or downloads it"))
        assertTrue(message.contains("ModuleNotFoundError"))
        assertFalse(Files.readString(probeReport, Charsets.UTF_8).contains(project.toAbsolutePath().toString()))
        val markdown = temporary.resolve("probe/report.md")
        val markdownResult = runCliWithRunner(
            probeOnlyRunner,
            "--project", project.toString(),
            "--out", temporary.resolve("probe/input-map-2.json").toString(),
            "--report", markdown.toString(),
            "--analyze-scripts",
            "--gdtoolkit-python", python.toString(),
        )
        assertEquals(0, markdownResult.exitCode, markdownResult.stderr)
        val markdownText = Files.readString(markdown, Charsets.UTF_8)
        assertTrue(markdownText.contains("## GDScript analysis"))
        assertTrue(markdownText.contains("| Status | unavailable |"))
        assertTrue(markdownText.contains("not transpiled to Kotlin or Lua"))
        assertTrue(markdownText.contains("GDSCRIPT_ANALYZER_UNAVAILABLE"))
    }

    @Test
    fun `analyzes fixture scripts through fake gdtoolkit and produces deterministic reports`() {
        val project = scriptFixtureProject()
        val python = fakeGodotExecutable(temporary.resolve("tools"), "fake-python.exe")
        val workspaceCapture = ArrayList<Path>()
        val requestCapture = ArrayList<JsonNode>()
        val runnerForward = fixtureAnalysisRunner(
            workspaceCapture = workspaceCapture,
            requestCapture = requestCapture,
            reverse = false,
        )
        val output = temporary.resolve("out/input-map.json")
        val reportJson = temporary.resolve("out/report.json")
        val reportMarkdown = temporary.resolve("out/report.md")

        val first = runCliWithRunner(
            runnerForward,
            "--project", project.toString(),
            "--out", output.toString(),
            "--report", reportJson.toString(),
            "--analyze-scripts",
            "--gdtoolkit-python", python.toString(),
        )
        assertEquals(0, first.exitCode, first.stderr)
        assertEquals(2, runnerForward.invocationCount)
        assertTrue(first.stdout.contains("GDScript analysis succeeded: 2/2 scripts"))
        assertTrue(first.stdout.contains("roughly 18.5 h manual port"))
        assertFalse(first.stdout.contains(project.toAbsolutePath().toString()), first.stdout)
        val request = requestCapture.single()
        assertEquals(1, request["version"].asInt())
        assertEquals(GdscriptAnalysisInvocation.REQUEST_FORMAT, request["format"].asText())
        assertEquals(
            listOf("scripts/hud.gd", "scripts/player.gd"),
            request["scripts"].map { it.asText() },
        )
        assertEquals(1, workspaceCapture.size)
        assertTrue(workspaceCapture.all { !Files.exists(it) })

        val tree = mapper.readTree(Files.readString(reportJson, Charsets.UTF_8))
        assertEquals(
            listOf(
                "format", "version", "project", "input", "sourceFiles", "scenes", "godotExport",
                "gdscriptAnalysis", "spaceRpgSuggestions", "warnings", "mappingRecommendations",
                "nextSteps",
            ),
            tree.fieldNames().asSequence().toList(),
        )
        val analysis = assertNotNull(tree["gdscriptAnalysis"])
        assertTrue(analysis["enabled"].asBoolean())
        assertEquals(GdscriptAnalysisStatus.SUCCEEDED, analysis["status"].asText())
        assertEquals("gdtoolkit.parser", analysis["analyzer"].asText())
        assertEquals("4.2.0", analysis["analyzerVersion"].asText())
        assertEquals(2, analysis["scriptsScanned"].asInt())
        assertEquals(2, analysis["scriptsAnalyzed"].asInt())
        assertEquals(0, analysis["scriptsFailed"].asInt())
        assertEquals(0, analysis["scriptsSkipped"].asInt())
        assertEquals(46, analysis["totalLines"].asInt())
        assertEquals(34, analysis["totalCodeLines"].asInt())
        assertEquals(5, analysis["totalFunctions"].asInt())
        assertEquals(3, analysis["totalSignals"].asInt())
        assertEquals(4, analysis["totalExports"].asInt())
        assertEquals(3, analysis["totalConstants"].asInt())
        assertEquals(3, analysis["totalNodePaths"].asInt())
        assertEquals(2, analysis["totalDynamicConstructs"].asInt())
        assertEquals(18.5, analysis["estimatedManualPortHours"].asDouble())
        assertEquals(0, analysis["warnings"].size())
        assertEquals(2, analysis["scripts"].size())
        val hud = analysis["scripts"][0]
        val player = analysis["scripts"][1]
        assertEquals("scripts/hud.gd", hud["path"].asText())
        assertEquals("scripts/player.gd", player["path"].asText())
        assertEquals("CharacterBody2D", player["extends"].asText())
        assertEquals("Player", player["className"].asText())
        assertEquals("medium", player["portComplexity"].asText())
        assertEquals(13.0, player["estimatedManualPortHours"].asDouble())
        assertEquals("medium", hud["portComplexity"].asText())
        assertEquals(5.5, hud["estimatedManualPortHours"].asDouble())
        assertEquals(
            listOf("_ready", "take_damage", "_physics_process", "tick"),
            player["functions"].map { it["name"].asText() },
        )
        assertEquals("Inner", player["functions"][3]["ownerClass"].asText())
        assertTrue(player["functions"][3]["static"].asBoolean())
        assertEquals(
            listOf("health_changed", "died"),
            player["signals"].map { it["name"].asText() },
        )
        assertEquals(
            listOf("speed", "ship_scene", "thrust_scale"),
            player["exports"].map { it["name"].asText() },
        )
        assertEquals("320.0", player["exports"][0]["defaultValue"].asText())
        assertTrue(player["exports"][1]["defaultValue"].isNull)
        assertEquals("0.75", player["exports"][2]["defaultValue"].asText())
        assertEquals(listOf("@export_range"), player["exports"][2]["annotations"].map { it.asText() })
        assertEquals(
            listOf("MAX_HEALTH", "SHIP_SCENE_PATH"),
            player["constants"].map { it["name"].asText() },
        )
        assertEquals("100", player["constants"][0]["value"].asText())
        assertEquals("\"res://scenes/ship.tscn\"", player["constants"][1]["value"].asText())
        assertEquals(
            listOf("WeaponMount", "Target"),
            player["nodePaths"].map { it["path"].asText() },
        )
        assertEquals(
            listOf("Input.is_action_pressed", "emit_signal"),
            player["engineApis"].map { it["name"].asText() },
        )
        assertEquals(listOf(18), player["engineApis"][0]["lines"].map { it.asInt() })
        assertEquals(1, player["dynamicConstructs"].size())
        assertEquals("call_deferred", player["dynamicConstructs"][0]["kind"].asText())
        assertEquals(
            listOf("await"),
            hud["dynamicConstructs"].map { it["kind"].asText() },
        )
        val nextSteps = tree["nextSteps"].map { it.asText() }
        assertTrue(nextSteps.any { it.contains("Review the GDScript analysis inventory") && it.contains("not transpilation") })
        assertFalse(Files.readString(reportJson, Charsets.UTF_8).contains(project.toAbsolutePath().toString()))
        assertFalse(Files.readString(reportJson, Charsets.UTF_8).replace('\\', '/').contains(project.toAbsolutePath().toString().replace('\\', '/')))

        val markdownResult = runCliWithRunner(
            fixtureAnalysisRunner(),
            "--project", project.toString(),
            "--out", output.toString(),
            "--report", reportMarkdown.toString(),
            "--analyze-scripts",
            "--gdtoolkit-python", python.toString(),
        )
        assertEquals(0, markdownResult.exitCode, markdownResult.stderr)
        val markdown = Files.readString(reportMarkdown, Charsets.UTF_8)
        assertTrue(markdown.contains("## GDScript analysis"))
        assertTrue(markdown.contains("| Status | succeeded |"))
        assertTrue(markdown.contains("| Rough manual port estimate | 18.5 h (heuristic, not a schedule) |"))
        assertTrue(markdown.contains("Analysis only: scripts are not transpiled to Kotlin or Lua"))
        assertTrue(markdown.contains("### Analyzed scripts"))
        assertTrue(markdown.contains("| `scripts/hud.gd` | analyzed |"))
        assertTrue(markdown.contains("| `scripts/player.gd` | analyzed |"))
        assertTrue(markdown.contains("### Extracted constants (simple literals only)"))
        assertTrue(markdown.contains("| scripts/player.gd | MAX_HEALTH |  | 100 | 8 |"))
        assertTrue(markdown.contains("### Exported members and simple defaults"))
        assertTrue(markdown.contains("### Node path references"))
        assertTrue(markdown.contains("### Engine API usage"))
        assertTrue(markdown.contains("### Dynamic / unsupported constructs (manual port)"))
        assertTrue(markdown.contains("Review the GDScript analysis inventory"))

        val jsonBytes = Files.readAllBytes(reportJson)
        val markdownBytes = Files.readAllBytes(reportMarkdown)
        val mapBytes = Files.readAllBytes(output)

        val secondReport = temporary.resolve("out/report-2.json")
        val secondMarkdown = temporary.resolve("out/report-2.md")
        val second = runCliWithRunner(
            fixtureAnalysisRunner(reverse = true),
            "--project", project.toString(),
            "--out", output.toString(),
            "--report", secondReport.toString(),
            "--analyze-scripts",
            "--gdtoolkit-python", python.toString(),
        )
        assertEquals(0, second.exitCode, second.stderr)
        assertContentEquals(jsonBytes, Files.readAllBytes(secondReport))
        assertContentEquals(mapBytes, Files.readAllBytes(output))
        val secondMd = runCliWithRunner(
            fixtureAnalysisRunner(reverse = false),
            "--project", project.toString(),
            "--out", output.toString(),
            "--report", secondMarkdown.toString(),
            "--analyze-scripts",
            "--gdtoolkit-python", python.toString(),
        )
        assertEquals(0, secondMd.exitCode, secondMd.stderr)
        assertContentEquals(markdownBytes, Files.readAllBytes(secondMarkdown))
    }

    @Test
    fun `partial analyzer output records failures and rejects unsafe or duplicate paths`() {
        val project = scriptFixtureProject()
        val python = fakeGodotExecutable(temporary.resolve("tools"), "fake-python.exe")
        val runner = RecordingGodotRunner { request ->
            if (request.arguments == GdscriptAnalysisInvocation.probeArguments()) {
                GodotProcessResult(0, "", "")
            } else {
                val requestJson = readHelperRequest(request)
                val scripts = requestJson["scripts"].map { it.asText() }
                val releasedPlayer = analyzedScript(
                    path = "scripts/player.gd",
                    extends = "CharacterBody2D",
                    className = "Player",
                    functions = listOf(
                        function("late", line = 20),
                        function("early", line = 4),
                        function("early", line = 3),
                    ),
                    nodePaths = listOf(
                        nodePath("WeaponMount", 10, "dollar"),
                        nodePath("WeaponMount", 10, "dollar"),
                        nodePath("Target", 5, "get_node"),
                    ),
                    dynamicConstructs = listOf(
                        dynamic("lambda", 8, "lambda/closure"),
                        dynamic("await", 8, "await/coroutine"),
                    ),
                )
                val payload = linkedMapOf(
                    "format" to GdscriptAnalysisReport.FORMAT,
                    "version" to GdscriptAnalysisReport.VERSION,
                    "status" to "ok",
                    "analyzerVersion" to "4.2.0",
                    "error" to null,
                    "scripts" to listOf(
                        linkedMapOf(
                            "path" to "scripts/hud.gd",
                            "status" to "failed",
                            "errorKind" to "parse",
                            "error" to "unexpected token near ${project.toAbsolutePath()}\\scripts\\hud.gd\nline 3",
                        ),
                        releasedPlayer,
                        linkedMapOf(
                            "path" to "scripts/hud.gd",
                            "status" to "analyzed",
                        ),
                        linkedMapOf(
                            "path" to "../escape.gd",
                            "status" to "analyzed",
                        ),
                        linkedMapOf(
                            "path" to "C:/outside.gd",
                            "status" to "analyzed",
                        ),
                    ),
                )
                writeAnalyzerResult(request, payload)
                GodotProcessResult(0, "", "")
            }
        }
        val report = temporary.resolve("out/report.json")
        val result = runCliWithRunner(
            runner,
            "--project", project.toString(),
            "--out", temporary.resolve("out/input-map.json").toString(),
            "--report", report.toString(),
            "--analyze-scripts",
            "--gdtoolkit-python", python.toString(),
        )
        assertEquals(0, result.exitCode, result.stderr)
        assertTrue(result.stdout.contains("GDScript analysis partial: 1/2 scripts"))
        assertTrue(result.stdout.contains("GDScript analysis note: analyzed 1 of 2 .gd scripts"))
        val tree = mapper.readTree(Files.readString(report, Charsets.UTF_8))
        val analysis = tree["gdscriptAnalysis"]
        assertEquals(GdscriptAnalysisStatus.PARTIAL, analysis["status"].asText())
        assertEquals(2, analysis["scriptsScanned"].asInt())
        assertEquals(1, analysis["scriptsAnalyzed"].asInt())
        assertEquals(1, analysis["scriptsFailed"].asInt())
        assertEquals(0, analysis["scriptsSkipped"].asInt())
        assertEquals(listOf("path", "status", "error"), analysis["scripts"][1].fieldNames().asSequence().take(3).toList())
        val hud = analysis["scripts"][0]
        val player = analysis["scripts"][1]
        assertEquals("scripts/hud.gd", hud["path"].asText())
        assertEquals("failed", hud["status"].asText())
        val errorText = hud["error"].asText()
        assertTrue(errorText.contains("<project>"), errorText)
        assertTrue(errorText.contains("line 3"), errorText)
        assertFalse(errorText.contains(project.toAbsolutePath().toString()))
        assertEquals("analyzed", player["status"].asText())
        assertEquals(3, player["functions"].size())
        assertEquals(listOf(3, 4, 20), player["functions"].map { it["line"].asInt() })
        assertEquals(listOf("Target", "WeaponMount"), player["nodePaths"].map { it["path"].asText() })
        assertEquals(listOf(5, 10), player["nodePaths"].map { it["line"].asInt() })
        assertTrue(player["dynamicConstructs"].map { it["kind"].asText() }.containsAll(listOf("lambda", "await")))

        val warnings = analysis["warnings"]
        val warningCodes = warnings.map { it["code"].asText() }
        assertTrue(GdscriptAnalysisWarningCodes.SCRIPT_PARSE_FAILED in warningCodes)
        assertTrue(GdscriptAnalysisWarningCodes.SCRIPT_UNSAFE_PATH in warningCodes)
        assertTrue(GdscriptAnalysisWarningCodes.OUTPUT_INVALID in warningCodes)
        assertEquals(2, warningCodes.count { it == GdscriptAnalysisWarningCodes.SCRIPT_UNSAFE_PATH })
        val unsafeWarnings = warnings.filter { it["code"].asText() == GdscriptAnalysisWarningCodes.SCRIPT_UNSAFE_PATH }
        assertEquals(listOf("../escape.gd", "C:/outside.gd"), unsafeWarnings.map { it["file"].asText() })
        val reportText = Files.readString(report, Charsets.UTF_8)
        assertFalse(reportText.contains(project.toAbsolutePath().toString()))
        val markdown = temporary.resolve("out/report.md")
        val markdownResult = runCliWithRunner(
            RecordingGodotRunner { request ->
                if (request.arguments == GdscriptAnalysisInvocation.probeArguments()) {
                    GodotProcessResult(0, "", "")
                } else {
                    val payload = readHelperRequest(request).let {
                        linkedMapOf(
                            "format" to GdscriptAnalysisReport.FORMAT,
                            "version" to GdscriptAnalysisReport.VERSION,
                            "status" to "ok",
                            "analyzerVersion" to "4.2.0",
                            "error" to null,
                            "scripts" to listOf(
                                linkedMapOf(
                                    "path" to "scripts/hud.gd",
                                    "status" to "failed",
                                    "errorKind" to "parse",
                                    "error" to "bad | token",
                                ),
                            ),
                        )
                    }
                    writeAnalyzerResult(request, payload)
                    GodotProcessResult(0, "", "")
                }
            },
            "--project", project.toString(),
            "--out", temporary.resolve("out/input-map-2.json").toString(),
            "--report", markdown.toString(),
            "--analyze-scripts",
            "--gdtoolkit-python", python.toString(),
        )
        assertEquals(0, markdownResult.exitCode, markdownResult.stderr)
        assertTrue(markdownResult.stdout.contains("GDScript analysis failed: 2/2 scripts failed"))
        assertTrue(
            markdownResult.stdout.contains(
                "GDScript analysis note: no GDScript files were analyzed successfully",
            ),
        )
        val markdownText = Files.readString(markdown, Charsets.UTF_8)
        assertTrue(markdownText.contains("### Script analysis errors"))
        assertTrue(markdownText.contains("bad \\| token"))
        assertTrue(markdownText.contains("GDSCRIPT_SCRIPT_RESULT_MISSING"))
    }

    @Test
    fun `script limit and missing result are reported deterministically`() {
        val project = scriptFixtureProject()
        val python = fakeGodotExecutable(temporary.resolve("tools"), "fake-python.exe")
        val requestsSeen = ArrayList<JsonNode>()
        val limitRunner = RecordingGodotRunner { request ->
            if (request.arguments == GdscriptAnalysisInvocation.probeArguments()) {
                GodotProcessResult(0, "", "")
            } else {
                val requestJson = readHelperRequest(request)
                requestsSeen.add(requestJson)
                val scripts = requestJson["scripts"].map { it.asText() }
                writeAnalyzerResult(
                    request,
                    linkedMapOf(
                        "format" to GdscriptAnalysisReport.FORMAT,
                        "version" to GdscriptAnalysisReport.VERSION,
                        "status" to "ok",
                        "analyzerVersion" to "4.2.0",
                        "error" to null,
                        "scripts" to scripts.map { analyzedScript(path = it) },
                    ),
                )
                GodotProcessResult(0, "", "")
            }
        }
        val limited = GdscriptAnalyzer.analyze(
            projectDirectory = project,
            python = python,
            runner = limitRunner,
            maxScripts = 1,
        )
        assertEquals(GdscriptAnalysisStatus.PARTIAL, limited.status)
        assertEquals(2, limited.scriptsScanned)
        assertEquals(1, limited.scriptsAnalyzed)
        assertEquals(0, limited.scriptsFailed)
        assertEquals(1, limited.scriptsSkipped)
        assertTrue(limited.message!!.contains("1 file(s) skipped by limit"))
        assertEquals(listOf("scripts/hud.gd"), requestsSeen.single()["scripts"].map { it.asText() })
        assertEquals(
            listOf(GdscriptAnalysisWarningCodes.SCRIPT_LIMIT_REACHED),
            limited.warnings.map { it.code },
        )
        assertTrue(limited.scripts.single().path == "scripts/hud.gd")

        val zeroRunner = RecordingGodotRunner { error("runner must not be called when limit is zero") }
        val none = GdscriptAnalyzer.analyze(
            projectDirectory = project,
            python = python,
            runner = zeroRunner,
            maxScripts = 0,
        )
        assertEquals(GdscriptAnalysisStatus.SKIPPED, none.status)
        assertEquals(2, none.scriptsScanned)
        assertEquals(2, none.scriptsSkipped)
        assertEquals(0, zeroRunner.invocationCount)
        assertEquals(
            listOf(GdscriptAnalysisWarningCodes.SCRIPT_LIMIT_REACHED),
            none.warnings.map { it.code },
        )

        val missingRunner = RecordingGodotRunner { request ->
            if (request.arguments == GdscriptAnalysisInvocation.probeArguments()) {
                GodotProcessResult(0, "", "")
            } else {
                writeAnalyzerResult(
                    request,
                    linkedMapOf(
                        "format" to GdscriptAnalysisReport.FORMAT,
                        "version" to GdscriptAnalysisReport.VERSION,
                        "status" to "ok",
                        "analyzerVersion" to "4.2.0",
                        "error" to null,
                        "scripts" to listOf(analyzedScript(path = "scripts/hud.gd")),
                    ),
                )
                GodotProcessResult(0, "", "")
            }
        }
        val missing = GdscriptAnalyzer.analyze(
            projectDirectory = project,
            python = python,
            runner = missingRunner,
        )
        assertEquals(GdscriptAnalysisStatus.PARTIAL, missing.status)
        assertEquals(1, missing.scriptsAnalyzed)
        assertEquals(1, missing.scriptsFailed)
        assertEquals(
            listOf(GdscriptAnalysisWarningCodes.SCRIPT_RESULT_MISSING),
            missing.warnings.map { it.code },
        )
        assertEquals("scripts/player.gd", missing.warnings.single().file)
        assertEquals("failed", missing.scripts[1].status)
        assertEquals("script is missing from the analyzer output", missing.scripts[1].error)
    }

    @Test
    fun `analyzer process and result failures degrade to failed or unavailable status`() {
        val project = scriptFixtureProject()
        val python = fakeGodotExecutable(temporary.resolve("tools"), "fake-python.exe")

        fun runWithHelper(handler: (GodotProcessRequest, Path) -> GodotProcessResult): Pair<GdscriptAnalysisReport, Path> {
            var workspace: Path? = null
            val runner = RecordingGodotRunner { request ->
                if (request.arguments == GdscriptAnalysisInvocation.probeArguments()) {
                    GodotProcessResult(0, "", "")
                } else {
                    workspace = Path.of(request.arguments.first()).parent
                    handler(request, workspace!!)
                }
            }
            val report = GdscriptAnalyzer.analyze(project, python, runner)
            val captured = assertNotNull(workspace)
            return report to captured
        }

        val (nonZero, nonZeroWorkspace) = runWithHelper { _, _ ->
            GodotProcessResult(exitCode = 3, stdout = "", stderr = "boom at ${project.toAbsolutePath()}\nsecond line")
        }
        assertEquals(GdscriptAnalysisStatus.FAILED, nonZero.status)
        assertEquals(
            listOf(GdscriptAnalysisWarningCodes.EXIT_NONZERO),
            nonZero.warnings.map { it.code },
        )
        assertTrue(nonZero.message!!.contains("exited with code 3"))
        assertTrue(nonZero.message!!.contains("<project>"))
        assertFalse(nonZero.message!!.contains(project.toAbsolutePath().toString()))
        assertFalse(Files.exists(nonZeroWorkspace))

        val (missingOutput, missingWorkspace) = runWithHelper { _, _ -> GodotProcessResult(0, "", "") }
        assertEquals(GdscriptAnalysisStatus.FAILED, missingOutput.status)
        assertEquals(
            listOf(GdscriptAnalysisWarningCodes.OUTPUT_MISSING),
            missingOutput.warnings.map { it.code },
        )
        assertFalse(Files.exists(missingWorkspace))

        val (invalidJson, invalidWorkspace) = runWithHelper { request, _ ->
            val output = helperOutputFile(request)
            Files.writeString(output, "{not json", Charsets.UTF_8)
            GodotProcessResult(0, "", "")
        }
        assertEquals(GdscriptAnalysisStatus.FAILED, invalidJson.status)
        assertEquals(
            listOf(GdscriptAnalysisWarningCodes.OUTPUT_INVALID),
            invalidJson.warnings.map { it.code },
        )
        assertFalse(Files.exists(invalidWorkspace))

        val (wrongVersion, wrongVersionWorkspace) = runWithHelper { request, _ ->
            writeAnalyzerResult(
                request,
                linkedMapOf(
                    "format" to GdscriptAnalysisReport.FORMAT,
                    "version" to 2,
                    "status" to "ok",
                    "scripts" to emptyList<Any>(),
                ),
            )
            GodotProcessResult(0, "", "")
        }
        assertEquals(GdscriptAnalysisStatus.FAILED, wrongVersion.status)
        assertTrue(wrongVersion.message!!.contains("expected oncraft.gdscript-analysis v1"))
        assertEquals(
            listOf(GdscriptAnalysisWarningCodes.OUTPUT_INVALID),
            wrongVersion.warnings.map { it.code },
        )
        assertFalse(Files.exists(wrongVersionWorkspace))

        val (rawError, rawErrorWorkspace) = runWithHelper { request, _ ->
            writeAnalyzerResult(
                request,
                linkedMapOf(
                    "format" to GdscriptAnalysisReport.FORMAT,
                    "version" to 1,
                    "status" to "error",
                    "error" to "request was malformed",
                    "scripts" to emptyList<Any>(),
                ),
            )
            GodotProcessResult(0, "", "")
        }
        assertEquals(GdscriptAnalysisStatus.FAILED, rawError.status)
        assertTrue(rawError.message!!.contains("request was malformed"))
        assertEquals(
            listOf(GdscriptAnalysisWarningCodes.EXECUTION_FAILED),
            rawError.warnings.map { it.code },
        )
        assertFalse(Files.exists(rawErrorWorkspace))

        val (rawUnavailable, rawUnavailableWorkspace) = runWithHelper { request, _ ->
            writeAnalyzerResult(
                request,
                linkedMapOf(
                    "format" to GdscriptAnalysisReport.FORMAT,
                    "version" to 1,
                    "status" to "unavailable",
                    "error" to "ModuleNotFoundError: No module named 'gdtoolkit'",
                    "scripts" to emptyList<Any>(),
                ),
            )
            GodotProcessResult(0, "", "")
        }
        assertEquals(GdscriptAnalysisStatus.UNAVAILABLE, rawUnavailable.status)
        assertTrue(rawUnavailable.message!!.contains("gdtoolkit.parser is not available"))
        assertTrue(rawUnavailable.message!!.contains("ModuleNotFoundError"))
        assertEquals(
            listOf(GdscriptAnalysisWarningCodes.ANALYZER_UNAVAILABLE),
            rawUnavailable.warnings.map { it.code },
        )
        assertFalse(Files.exists(rawUnavailableWorkspace))

        val throwingHelper = RecordingGodotRunner { request ->
            if (request.arguments == GdscriptAnalysisInvocation.probeArguments()) {
                GodotProcessResult(0, "", "")
            } else {
                throw IllegalStateException("cannot start helper")
            }
        }
        val helperException = GdscriptAnalyzer.analyze(project, python, throwingHelper)
        assertEquals(GdscriptAnalysisStatus.FAILED, helperException.status)
        assertEquals(
            listOf(GdscriptAnalysisWarningCodes.EXECUTION_FAILED),
            helperException.warnings.map { it.code },
        )
        assertTrue(helperException.message!!.contains("cannot run GDScript analyzer"))

        val throwingProbe = RecordingGodotRunner { throw IllegalStateException("cannot launch python") }
        val probeException = GdscriptAnalyzer.analyze(project, python, throwingProbe)
        assertEquals(GdscriptAnalysisStatus.FAILED, probeException.status)
        assertEquals(
            listOf(GdscriptAnalysisWarningCodes.EXECUTION_FAILED),
            probeException.warnings.map { it.code },
        )
        assertTrue(probeException.message!!.contains("cannot run Python executable"))

        val failedRunner = RecordingGodotRunner { request ->
            if (request.arguments == GdscriptAnalysisInvocation.probeArguments()) {
                GodotProcessResult(0, "", "")
            } else {
                GodotProcessResult(7, "", "analyzer crashed")
            }
        }
        val report = temporary.resolve("failed/report.json")
        val cliResult = runCliWithRunner(
            failedRunner,
            "--project", project.toString(),
            "--out", temporary.resolve("failed/input-map.json").toString(),
            "--report", report.toString(),
            "--analyze-scripts",
            "--gdtoolkit-python", python.toString(),
        )
        assertEquals(0, cliResult.exitCode, cliResult.stderr)
        assertTrue(cliResult.stdout.contains("GDScript analysis failed: 2/2 scripts failed"))
        assertTrue(cliResult.stderr.isEmpty(), cliResult.stderr)
        val tree = mapper.readTree(Files.readString(report, Charsets.UTF_8))
        assertEquals(GdscriptAnalysisStatus.FAILED, tree["gdscriptAnalysis"]["status"].asText())
        assertTrue(Files.isRegularFile(temporary.resolve("failed/input-map.json")))
    }

    @Test
    fun `cli flags are validated and legacy reports stay byte-identical without analysis`() {
        val project = scriptFixtureProject()
        val python = fakeGodotExecutable(temporary.resolve("tools"), "fake-python.exe")
        val runner = RecordingGodotRunner { error("runner must not be called for usage errors or legacy mode") }
        val out = temporary.resolve("out/input-map.json").toString()
        val help = runCli("--help")
        assertEquals(0, help.exitCode)
        assertTrue(help.stdout.contains("--analyze-scripts"))
        assertTrue(help.stdout.contains("--gdtoolkit-python EXE"))
        assertTrue(help.stdout.contains("never transpiles"))
        assertTrue(help.stdout.contains("nothing is installed or downloaded automatically"))

        val withoutAnalyze = runCliWithRunner(
            runner,
            "--project", project.toString(),
            "--out", out,
            "--gdtoolkit-python", python.toString(),
        )
        assertEquals(2, withoutAnalyze.exitCode)
        assertTrue(withoutAnalyze.stderr.contains("--gdtoolkit-python requires --analyze-scripts"))
        val falseFlag = runCliWithRunner(
            runner,
            "--project", project.toString(),
            "--out", out,
            "--analyze-scripts=false",
            "--gdtoolkit-python", python.toString(),
        )
        assertEquals(2, falseFlag.exitCode)
        assertTrue(falseFlag.stderr.contains("--gdtoolkit-python requires --analyze-scripts"))
        val blank = runCliWithRunner(
            runner,
            "--project", project.toString(),
            "--out", out,
            "--analyze-scripts",
            "--gdtoolkit-python", " ",
        )
        assertEquals(2, blank.exitCode)
        assertTrue(blank.stderr.contains("--gdtoolkit-python must not be blank"))
        val missingValue = runCliWithRunner(
            runner,
            "--project", project.toString(),
            "--out", out,
            "--analyze-scripts",
            "--gdtoolkit-python",
        )
        assertEquals(2, missingValue.exitCode)
        assertTrue(missingValue.stderr.contains("missing value for --gdtoolkit-python"))
        val duplicate = runCliWithRunner(
            runner,
            "--project", project.toString(),
            "--out", out,
            "--analyze-scripts",
            "--gdtoolkit-python", python.toString(),
            "--gdtoolkit-python", python.toString(),
        )
        assertEquals(2, duplicate.exitCode)
        assertTrue(duplicate.stderr.contains("duplicate option --gdtoolkit-python"))
        assertEquals(0, runner.invocationCount)
        assertFalse(Files.exists(temporary.resolve("out")))

        val legacyJson = temporary.resolve("legacy/report.json")
        val legacyMarkdown = temporary.resolve("legacy/report.md")
        val legacy = runCliWithRunner(
            runner,
            "--project", project.toString(),
            "--out", out,
            "--report", legacyJson.toString(),
        )
        assertEquals(0, legacy.exitCode, legacy.stderr)
        val disabled = runCliWithRunner(
            runner,
            "--project", project.toString(),
            "--out", out,
            "--report", temporary.resolve("legacy/report-disabled.json").toString(),
            "--analyze-scripts=false",
        )
        assertEquals(0, disabled.exitCode, disabled.stderr)
        val legacyBytes = Files.readAllBytes(legacyJson)
        assertContentEquals(legacyBytes, Files.readAllBytes(temporary.resolve("legacy/report-disabled.json")))
        val legacyTree = mapper.readTree(Files.readString(legacyJson, Charsets.UTF_8))
        assertEquals(
            listOf(
                "format", "version", "project", "input", "sourceFiles", "scenes", "godotExport",
                "spaceRpgSuggestions", "warnings", "mappingRecommendations", "nextSteps",
            ),
            legacyTree.fieldNames().asSequence().toList(),
        )
        assertTrue(legacyTree["gdscriptAnalysis"] == null)
        val legacyMarkdownResult = runCliWithRunner(
            runner,
            "--project", project.toString(),
            "--out", out,
            "--report", legacyMarkdown.toString(),
        )
        assertEquals(0, legacyMarkdownResult.exitCode, legacyMarkdownResult.stderr)
        val markdown = Files.readString(legacyMarkdown, Charsets.UTF_8)
        assertFalse(markdown.contains("## GDScript analysis"))
        assertFalse(legacy.stdout.contains("GDScript analysis"))
        assertEquals(0, runner.invocationCount)
    }

    @Test
    fun `dry run still analyzes scripts without writing persistent files`() {
        val project = scriptFixtureProject()
        val python = fakeGodotExecutable(temporary.resolve("tools"), "fake-python.exe")
        val workspaceCapture = ArrayList<Path>()
        val runner = fixtureAnalysisRunner(workspaceCapture = workspaceCapture)
        val report = temporary.resolve("dry/report.json")
        val output = temporary.resolve("dry/input-map.json")
        val result = runCliWithRunner(
            runner,
            "--project", project.toString(),
            "--out", output.toString(),
            "--report", report.toString(),
            "--dry-run",
            "--analyze-scripts",
            "--gdtoolkit-python", python.toString(),
        )
        assertEquals(0, result.exitCode, result.stderr)
        assertEquals(2, runner.invocationCount)
        assertTrue(result.stdout.contains("GDScript analysis succeeded: 2/2 scripts"))
        assertTrue(result.stdout.contains("dry run; no files written"))
        assertFalse(Files.exists(output))
        assertFalse(Files.exists(report))
        assertTrue(workspaceCapture.isNotEmpty())
        assertTrue(workspaceCapture.all { !Files.exists(it) })
    }

    private fun scriptFixtureProject(): Path {
        val project = temporary.resolve("project")
        writeFixtureProject(project)
        copyScriptFixtures(project, "player.gd", "hud.gd")
        for (ignored in listOf(
            ".godot/cache.gd",
            ".git/hooks.gd",
            "node_modules/pkg/generated.gd",
            "build/generated.gd",
        )) {
            val file = project.resolve(ignored)
            Files.createDirectories(file.parent)
            Files.writeString(file, "extends Node\n", Charsets.UTF_8)
        }
        return project
    }

    private fun fixtureAnalysisRunner(
        workspaceCapture: MutableList<Path> = ArrayList(),
        requestCapture: MutableList<JsonNode>? = null,
        reverse: Boolean = false,
    ): RecordingGodotRunner = RecordingGodotRunner { request ->
        if (request.arguments == GdscriptAnalysisInvocation.probeArguments()) {
            GodotProcessResult(0, "", "")
        } else {
            workspaceCapture.add(Path.of(request.arguments.first()).parent)
            val requestJson = readHelperRequest(request)
            requestCapture?.add(requestJson)
            val scripts = requestJson["scripts"].map { it.asText() }
            val ordered = if (reverse) scripts.reversed() else scripts
            val results = ordered.map { path ->
                when (path) {
                    "scripts/player.gd" -> playerFixtureResult()
                    "scripts/hud.gd" -> hudFixtureResult()
                    else -> error("unexpected script in request: $path")
                }
            }
            writeAnalyzerResult(
                request,
                linkedMapOf(
                    "format" to GdscriptAnalysisReport.FORMAT,
                    "version" to GdscriptAnalysisReport.VERSION,
                    "status" to "ok",
                    "analyzerVersion" to "4.2.0",
                    "error" to null,
                    "scripts" to results,
                ),
            )
            GodotProcessResult(0, "", "")
        }
    }

    private fun playerFixtureResult(): Map<String, Any?> = analyzedScript(
        path = "scripts/player.gd",
        extends = "CharacterBody2D",
        className = "Player",
        lineCount = 32,
        codeLineCount = 24,
        commentLineCount = 2,
        blankLineCount = 6,
        functions = listOf(
            function("_physics_process", line = 25, parameters = listOf("delta")),
            function("take_damage", line = 17, parameters = listOf("amount")),
            function("_ready", line = 16),
            function(
                "tick",
                ownerClass = "Inner",
                static = true,
                line = 30,
                parameters = listOf("dt", "state"),
                returnType = "bool",
            ),
        ),
        signals = listOf(
            signal("health_changed", line = 5, parameters = listOf("current", "maximum")),
            signal("died", line = 6),
        ),
        exports = listOf(
            export("speed", line = 11, type = "float", defaultValue = "320.0", annotations = listOf("@export")),
            export("ship_scene", line = 12, type = "PackedScene", defaultValue = null, annotations = listOf("@export")),
            export(
                "thrust_scale",
                line = 13,
                type = null,
                defaultValue = "0.75",
                annotations = listOf("@export_range"),
            ),
        ),
        constants = listOf(
            constant("MAX_HEALTH", line = 8, type = null, value = "100"),
            constant("SHIP_SCENE_PATH", line = 9, type = null, value = "\"res://scenes/ship.tscn\""),
        ),
        nodePaths = listOf(
            nodePath("WeaponMount", 16, "dollar"),
            nodePath("Target", 25, "get_node_or_null"),
            nodePath("WeaponMount", 16, "dollar"),
        ),
        engineApis = listOf(
            api("emit_signal", listOf(20, 22), count = 2),
            api("Input.is_action_pressed", listOf(18), count = 1),
        ),
        dynamicConstructs = listOf(
            dynamic("call_deferred", 28, "call_deferred"),
        ),
    )

    private fun hudFixtureResult(): Map<String, Any?> = analyzedScript(
        path = "scripts/hud.gd",
        extends = "CanvasLayer",
        className = null,
        lineCount = 14,
        codeLineCount = 10,
        commentLineCount = 0,
        blankLineCount = 4,
        functions = listOf(
            function("update_score", line = 8, parameters = listOf("score")),
        ),
        signals = listOf(
            signal("score_changed", line = 3, parameters = listOf("value")),
        ),
        exports = listOf(
            export("max_speed", line = 7, type = "float", defaultValue = "640.0", annotations = listOf("@export")),
        ),
        constants = listOf(
            constant("HUD_SCENE", line = 5, type = null, value = "\"res://scenes/hud.tscn\""),
        ),
        nodePaths = listOf(
            nodePath("ScoreLabel", 10, "dollar"),
        ),
        engineApis = listOf(
            api("get_tree", listOf(12), count = 1),
        ),
        dynamicConstructs = listOf(
            dynamic("await", 12, "await/coroutine; port to tick/state machine"),
        ),
    )

    private fun analyzedScript(
        path: String,
        extends: String? = null,
        className: String? = null,
        lineCount: Int = 10,
        codeLineCount: Int = 6,
        commentLineCount: Int = 1,
        blankLineCount: Int = 3,
        functions: List<Map<String, Any?>> = emptyList(),
        signals: List<Map<String, Any?>> = emptyList(),
        exports: List<Map<String, Any?>> = emptyList(),
        constants: List<Map<String, Any?>> = emptyList(),
        nodePaths: List<Map<String, Any?>> = emptyList(),
        engineApis: List<Map<String, Any?>> = emptyList(),
        dynamicConstructs: List<Map<String, Any?>> = emptyList(),
    ): Map<String, Any?> = linkedMapOf(
        "path" to path,
        "status" to "analyzed",
        "errorKind" to null,
        "error" to null,
        "extends" to extends,
        "className" to className,
        "lineCount" to lineCount,
        "codeLineCount" to codeLineCount,
        "commentLineCount" to commentLineCount,
        "blankLineCount" to blankLineCount,
        "functions" to functions,
        "signals" to signals,
        "exports" to exports,
        "constants" to constants,
        "nodePaths" to nodePaths,
        "engineApis" to engineApis,
        "dynamicConstructs" to dynamicConstructs,
    )

    private fun function(
        name: String,
        line: Int,
        ownerClass: String? = null,
        static: Boolean = false,
        parameters: List<String> = emptyList(),
        returnType: String? = null,
    ): Map<String, Any?> = linkedMapOf(
        "name" to name,
        "ownerClass" to ownerClass,
        "static" to static,
        "parameters" to parameters,
        "returnType" to returnType,
        "line" to line,
    )

    private fun signal(name: String, line: Int, parameters: List<String> = emptyList()): Map<String, Any?> =
        linkedMapOf(
            "name" to name,
            "line" to line,
            "parameters" to parameters,
        )

    private fun export(
        name: String,
        line: Int,
        type: String?,
        defaultValue: String?,
        annotations: List<String>,
    ): Map<String, Any?> = linkedMapOf(
        "name" to name,
        "type" to type,
        "defaultValue" to defaultValue,
        "annotations" to annotations,
        "line" to line,
    )

    private fun constant(name: String, line: Int, type: String?, value: String?): Map<String, Any?> =
        linkedMapOf(
            "name" to name,
            "type" to type,
            "value" to value,
            "line" to line,
        )

    private fun nodePath(path: String, line: Int, kind: String): Map<String, Any?> =
        linkedMapOf(
            "path" to path,
            "line" to line,
            "kind" to kind,
        )

    private fun api(name: String, lines: List<Int>, count: Int = 1): Map<String, Any?> =
        linkedMapOf(
            "name" to name,
            "count" to count,
            "lines" to lines,
        )

    private fun dynamic(kind: String, line: Int, detail: String): Map<String, Any?> =
        linkedMapOf(
            "kind" to kind,
            "line" to line,
            "detail" to detail,
        )

    private fun readHelperRequest(request: GodotProcessRequest): JsonNode {
        val requestPath = helperRequestFile(request)
        return mapper.readTree(Files.readString(requestPath, Charsets.UTF_8))
    }

    private fun helperRequestFile(request: GodotProcessRequest): Path {
        val index = request.arguments.indexOf("--request")
        require(index >= 0 && index + 1 < request.arguments.size) { "missing --request argument" }
        return Path.of(request.arguments[index + 1])
    }

    private fun helperOutputFile(request: GodotProcessRequest): Path {
        val index = request.arguments.indexOf("--output")
        require(index >= 0 && index + 1 < request.arguments.size) { "missing --output argument" }
        return Path.of(request.arguments[index + 1])
    }

    private fun writeAnalyzerResult(request: GodotProcessRequest, payload: Any) {
        val output = helperOutputFile(request)
        output.parent?.let { Files.createDirectories(it) }
        Files.writeString(output, mapper.writeValueAsString(payload) + "\n", Charsets.UTF_8)
    }
}
