package org.oncraft.migrate.godot

import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.input.InputMapConfig
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GodotSceneExportCliTest {

    @TempDir
    lateinit var temporary: Path

    private fun detailedRunner(): RecordingGodotRunner {
        val glb = buildGlb(
            minimalGlbJson(
                nodes = 3,
                cameras = 1,
                textures = 1,
                bufferViews = listOf(mapOf("byteLength" to 64)),
                materials = listOf(
                    linkedMapOf(
                        "name" to "Hull",
                        "alphaMode" to "MASK",
                        "doubleSided" to true,
                        "pbrMetallicRoughness" to linkedMapOf(
                            "baseColorFactor" to listOf(0.7, 0.7, 0.7, 1.0),
                            "baseColorTexture" to mapOf("index" to 0),
                        ),
                    ),
                ),
                images = listOf(
                    mapOf("name" to "albedo", "mimeType" to "image/png", "bufferView" to 0),
                    mapOf("name" to "detail", "mimeType" to "image/png", "uri" to "simple_detail.png"),
                ),
                lights = listOf(mapOf("name" to "Sun", "type" to "directional")),
                extensionsUsed = listOf("KHR_lights_punctual"),
            ),
        )
        val simple = FakeExportedScene(
            rootType = "Node3D",
            nodes = listOf(
                mapOf("path" to ".", "name" to "Ship", "type" to "Node3D"),
                mapOf("path" to "Hull", "name" to "Hull", "type" to "MeshInstance3D"),
                mapOf("path" to "Camera", "name" to "Camera", "type" to "Camera3D"),
                mapOf("path" to "Sun", "name" to "Sun", "type" to "DirectionalLight3D"),
            ),
            lights = listOf(
                linkedMapOf(
                    "path" to "Sun",
                    "type" to "DirectionalLight3D",
                    "color" to listOf(1.0, 0.95, 0.9),
                    "energy" to 1.25,
                    "shadow" to true,
                    "skyMode" to 0,
                ),
            ),
            cameras = listOf(
                linkedMapOf(
                    "path" to "Camera",
                    "type" to "Camera3D",
                    "projection" to "perspective",
                    "fov" to 70.0,
                    "near" to 0.1,
                    "far" to 500.0,
                    "current" to true,
                ),
            ),
            scripts = listOf(
                mapOf("node" to ".", "path" to "scripts/ship.gd", "type" to "GDScript"),
            ),
            collisionHints = listOf(
                linkedMapOf(
                    "node" to "Hull",
                    "body" to null,
                    "bodyType" to "StaticBody3D",
                    "shape" to "BoxShape3D",
                    "supported" to true,
                    "disabled" to false,
                    "parameters" to linkedMapOf("size" to listOf(1.0, 2.0, 3.0)),
                    "note" to "recreate in Jolt",
                ),
            ),
            unsupportedNodes = listOf(
                mapOf("path" to "Hull", "type" to "Control", "reason" to "UI nodes are not exported to glTF"),
            ),
            glbBytes = glb,
            sidecars = mapOf("scenes/simple_detail.png" to "DETAIL".toByteArray(Charsets.UTF_8)),
        )
        return exportingGodotRunner(
            scenes = { path ->
                if (path == "scenes/simple.tscn") simple else FakeExportedScene()
            },
        )
    }

    @Test
    fun `godot export writes deterministic glb manifest and reports`() {
        val project = temporary.resolve("project")
        writeFixtureProject(project)
        copySceneFixtures(project, "simple.tscn", "material.tscn")
        val executable = fakeGodotExecutable(temporary.resolve("tools"))
        val output = temporary.resolve("out/input-map.json")
        val reportJson = temporary.resolve("out/report.json")
        val reportMarkdown = temporary.resolve("out/report.md")
        val defaultExportDirectory = temporary.resolve("out/godot-export")
        val args = arrayOf(
            "--project", project.toString(),
            "--out", output.toString(),
            "--report", reportJson.toString(),
            "--godot", executable.toString(),
        )

        val first = runCliWithRunner(detailedRunner(), *args)
        assertEquals(0, first.exitCode, first.stderr)
        assertTrue(first.stdout.contains("2 scenes"), first.stdout)
        assertTrue(
            first.stdout.contains(
                "Godot scene export succeeded: 2/2 scenes -> " +
                    defaultExportDirectory.toString().replace('\\', '/'),
            ),
            first.stdout,
        )
        assertTrue(
            first.stdout.contains(
                "manifest -> ${defaultExportDirectory.toString().replace('\\', '/')}/manifest.json",
            ),
            first.stdout,
        )
        assertFalse(first.stderr.contains("Godot scene export"), first.stderr)

        val config = InputMapConfig.fromJson(Files.readString(output, Charsets.UTF_8))
        assertEquals(16, config.actions.size)
        config.toInputMap()
        assertTrue(Files.isRegularFile(defaultExportDirectory.resolve("manifest.json")))
        assertTrue(Files.isRegularFile(defaultExportDirectory.resolve("scenes/simple.glb")))
        assertTrue(Files.isRegularFile(defaultExportDirectory.resolve("scenes/material.glb")))
        assertEquals(
            "DETAIL",
            Files.readString(defaultExportDirectory.resolve("scenes/simple_detail.png"), Charsets.UTF_8),
        )

        val tree = ObjectMapper().readTree(Files.readString(reportJson, Charsets.UTF_8))
        val export = tree["godotExport"]
        assertTrue(export["enabled"].asBoolean())
        assertEquals(SceneExportStatus.SUCCEEDED, export["status"].asText())
        assertEquals(defaultExportDirectory.toString().replace('\\', '/'), export["outputDirectory"].asText())
        assertEquals("manifest.json", export["manifest"].asText())
        assertEquals("4.2.stable.official.abc", export["godotVersion"].asText())
        assertEquals(2, export["scenesRequested"].asInt())
        assertEquals(2, export["scenesExported"].asInt())
        assertEquals(0, export["scenesFailed"].asInt())
        assertEquals(5, export["totalNodes"].asInt())
        assertEquals(1, export["totalLights"].asInt())
        assertEquals(1, export["totalCameras"].asInt())
        assertEquals(1, export["totalScripts"].asInt())
        assertEquals(1, export["totalCollisionHints"].asInt())
        assertEquals(1, export["totalMaterials"].asInt())
        assertEquals(2, export["totalImages"].asInt())
        assertEquals(
            listOf("scenes/material.tscn", "scenes/simple.tscn"),
            export["scenes"].map { it["path"].asText() },
        )
        val simpleExport = export["scenes"][1]
        assertEquals("exported", simpleExport["status"].asText())
        assertEquals("scenes/simple.glb", simpleExport["glb"].asText())
        assertEquals("scripts/ship.gd", simpleExport["scripts"][0]["path"].asText())
        val scriptResource = simpleExport["unsupportedResources"]
            .single { it["type"].asText() == "Script" }
        assertEquals("scripts/ship.gd", scriptResource["path"].asText())
        assertEquals(true, scriptResource["external"].asBoolean())
        assertEquals(
            "Scripts are not converted by glTF export; port GDScript/C# manually",
            scriptResource["reason"].asText(),
        )
        assertTrue(
            simpleExport["unsupportedResources"].any { it["type"].asText() == "PackedScene" },
        )
        assertEquals("Hull", simpleExport["gltf"]["materials"][0]["name"].asText())
        assertEquals("simple_detail.png", simpleExport["gltf"]["images"][1]["uri"].asText())
        // Report ordering is stable: scenes, then export block, then suggestions.
        assertEquals(
            listOf(
                "format",
                "version",
                "project",
                "input",
                "sourceFiles",
                "scenes",
                "godotExport",
                "spaceRpgSuggestions",
                "warnings",
                "mappingRecommendations",
                "nextSteps",
            ),
            tree.fieldNames().asSequence().toList(),
        )
        // The report itself never leaks the private staging workspace.
        val reportText = Files.readString(reportJson, Charsets.UTF_8)
        assertFalse(reportText.contains("oncraft-godot-export-"))
        assertFalse(reportText.contains("manifest.raw.json"))

        val markdownResult = runCliWithRunner(
            detailedRunner(),
            "--project", project.toString(),
            "--out", temporary.resolve("out/input-map-md.json").toString(),
            "--report", reportMarkdown.toString(),
            "--godot", executable.toString(),
            "--export-dir", defaultExportDirectory.toString(),
        )
        assertEquals(0, markdownResult.exitCode, markdownResult.stderr)
        val markdown = Files.readString(reportMarkdown, Charsets.UTF_8)
        assertTrue(markdown.contains("## Godot scene export"))
        assertTrue(markdown.contains("| Status | succeeded |"))
        assertTrue(markdown.contains("### Exported scenes"))
        assertTrue(markdown.contains("`scenes/simple.tscn`"))
        assertTrue(markdown.contains("### glTF materials"))
        assertTrue(markdown.contains("| scenes/simple.tscn | Hull | MASK | true |"))
        assertTrue(markdown.contains("### glTF images"))
        assertTrue(markdown.contains("simple_detail.png"))
        assertTrue(markdown.contains("### Script attachments (not converted; port manually)"))
        assertTrue(markdown.contains("| scenes/simple.tscn | . | scripts/ship.gd | GDScript |"))
        assertTrue(markdown.contains("### Exported lights"))
        assertTrue(markdown.contains("### Exported cameras"))
        assertTrue(markdown.contains("### Collision hints (recreate manually in Jolt)"))
        assertTrue(markdown.contains("size=[1.0, 2.0, 3.0]"))
        assertTrue(markdown.contains("### Unconverted resources"))
        assertTrue(markdown.contains("Animations are not carried by glTF export"))
        assertTrue(markdown.contains("### Unsupported scene nodes"))
        assertTrue(markdown.contains("UI nodes are not exported to glTF"))
        assertTrue(markdown.contains("scripts, shaders, animations, UI and collision hints still require manual porting"))

        // Re-running the exact same command produces byte-identical artifacts.
        val outputBytes = Files.readAllBytes(output)
        val reportBytes = Files.readAllBytes(reportJson)
        val manifestBytes = Files.readAllBytes(defaultExportDirectory.resolve("manifest.json"))
        val glbBytes = Files.readAllBytes(defaultExportDirectory.resolve("scenes/simple.glb"))
        val second = runCliWithRunner(detailedRunner(), *args)
        assertEquals(0, second.exitCode, second.stderr)
        assertContentEquals(outputBytes, Files.readAllBytes(output))
        assertContentEquals(reportBytes, Files.readAllBytes(reportJson))
        assertContentEquals(manifestBytes, Files.readAllBytes(defaultExportDirectory.resolve("manifest.json")))
        assertContentEquals(glbBytes, Files.readAllBytes(defaultExportDirectory.resolve("scenes/simple.glb")))
    }

    @Test
    fun `export dir overrides default and dry run skips export`() {
        val project = temporary.resolve("project")
        writeFixtureProject(project)
        copySceneFixtures(project, "simple.tscn")
        val executable = fakeGodotExecutable(temporary.resolve("tools"))
        val output = temporary.resolve("out/input-map.json")
        val report = temporary.resolve("out/report.json")
        val custom = temporary.resolve("custom/scene-export")

        val dryRunRunner = RecordingGodotRunner { error("dry run must not invoke Godot") }
        val dryRun = runCliWithRunner(
            dryRunRunner,
            "--project", project.toString(),
            "--out", output.toString(),
            "--report", report.toString(),
            "--godot", executable.toString(),
            "--export-dir", custom.toString(),
            "--dry-run",
        )
        assertEquals(0, dryRun.exitCode, dryRun.stderr)
        assertEquals(0, dryRunRunner.invocationCount)
        assertTrue(
            dryRun.stdout.contains("Godot scene export skipped: dry run; no files written"),
            dryRun.stdout,
        )
        assertTrue(dryRun.stdout.contains("dry run; no files written"))
        assertFalse(Files.exists(custom))
        assertFalse(Files.exists(output))
        assertFalse(Files.exists(report))

        val result = runCliWithRunner(
            detailedRunner(),
            "--project", project.toString(),
            "--out", output.toString(),
            "--report", report.toString(),
            "--godot", executable.toString(),
            "--export-dir", custom.toString(),
        )
        assertEquals(0, result.exitCode, result.stderr)
        assertTrue(Files.isRegularFile(custom.resolve("manifest.json")))
        assertTrue(Files.isRegularFile(custom.resolve("scenes/simple.glb")))
        assertFalse(Files.exists(temporary.resolve("out/godot-export")))
        val tree = ObjectMapper().readTree(Files.readString(report, Charsets.UTF_8))
        assertEquals(
            custom.toString().replace('\\', '/'),
            tree["godotExport"]["outputDirectory"].asText(),
        )
        assertEquals(1, tree["godotExport"]["scenesExported"].asInt())
    }

    @Test
    fun `missing godot falls back with IO exit while writing map and report`() {
        val project = temporary.resolve("project")
        writeFixtureProject(project)
        copySceneFixtures(project, "simple.tscn")
        val missingGodot = temporary.resolve("missing/godot.exe")
        val output = temporary.resolve("out/input-map.json")
        val report = temporary.resolve("out/report.json")
        val exportDirectory = temporary.resolve("out/godot-export")
        val runner = RecordingGodotRunner { error("missing executable must not invoke a process") }

        val result = runCliWithRunner(
            runner,
            "--project", project.toString(),
            "--out", output.toString(),
            "--report", report.toString(),
            "--godot", missingGodot.toString(),
        )

        assertEquals(4, result.exitCode, result.stderr)
        assertEquals(0, runner.invocationCount)
        assertTrue(
            result.stdout.contains(
                "Godot scene export failed: 0/1 scenes -> " +
                    exportDirectory.toString().replace('\\', '/'),
            ),
            result.stdout,
        )
        assertTrue(result.stderr.contains("Godot scene export failed"), result.stderr)
        assertTrue(result.stderr.contains("GODOT_NOT_FOUND"), result.stderr)
        assertTrue(result.stderr.contains("falling back to the .tscn inventory"), result.stderr)
        assertTrue(result.stderr.contains(".tscn inventory fallback"), result.stderr)
        assertFalse(Files.exists(exportDirectory))

        val config = InputMapConfig.fromJson(Files.readString(output, Charsets.UTF_8))
        assertEquals(16, config.actions.size)
        val tree = ObjectMapper().readTree(Files.readString(report, Charsets.UTF_8))
        assertEquals(1, tree["scenes"]["scanned"].asInt())
        val export = tree["godotExport"]
        assertTrue(export["enabled"].asBoolean())
        assertEquals(SceneExportStatus.FAILED, export["status"].asText())
        assertEquals(1, export["scenesRequested"].asInt())
        assertEquals(0, export["scenesExported"].asInt())
        assertEquals(1, export["scenesFailed"].asInt())
        assertTrue(export["manifest"].isNull)
        assertEquals("GODOT_NOT_FOUND", export["warnings"][0]["code"].asText())
        assertTrue(export["scenes"][0]["error"].asText().contains("falling back"))
        assertTrue(export["scenes"][0]["unsupportedResources"].size() > 0)

        // The fallback still produces a deterministic Markdown report with the warning.
        val markdownReport = temporary.resolve("out/report.md")
        val markdownResult = runCliWithRunner(
            runner,
            "--project", project.toString(),
            "--out", output.toString(),
            "--report", markdownReport.toString(),
            "--godot", missingGodot.toString(),
        )
        assertEquals(4, markdownResult.exitCode)
        val markdown = Files.readString(markdownReport, Charsets.UTF_8)
        assertTrue(markdown.contains("| Status | failed |"))
        assertTrue(markdown.contains("GODOT_NOT_FOUND"))
        assertTrue(markdown.contains("Scene export failures"))
        assertTrue(markdown.contains("no scene conversion was completed"))
    }

    @Test
    fun `partial export returns IO while keeping successful outputs`() {
        val project = temporary.resolve("project")
        writeFixtureProject(project)
        copySceneFixtures(project, "simple.tscn", "material.tscn")
        val executable = fakeGodotExecutable(temporary.resolve("tools"))
        val output = temporary.resolve("out/input-map.json")
        val report = temporary.resolve("out/report.json")
        val exportDirectory = temporary.resolve("out/godot-export")
        val runner = exportingGodotRunner(
            scenes = { path ->
                if (path == "scenes/material.tscn") {
                    FakeExportedScene(
                        status = "failed",
                        error = "GLTFDocument.write_to_filesystem failed with error 30",
                        writeGlb = false,
                    )
                } else {
                    FakeExportedScene()
                }
            },
        )

        val result = runCliWithRunner(
            runner,
            "--project", project.toString(),
            "--out", output.toString(),
            "--report", report.toString(),
            "--godot", executable.toString(),
        )

        assertEquals(4, result.exitCode, result.stderr)
        assertTrue(result.stdout.contains("Godot scene export partial: 1/2 scenes"), result.stdout)
        assertTrue(result.stderr.contains("Godot scene export partial: 1 of 2 scene(s) failed to export"), result.stderr)
        assertTrue(result.stderr.contains("SCENE_EXPORT_FAILED"), result.stderr)
        assertTrue(result.stderr.contains(".tscn inventory fallback"), result.stderr)
        assertTrue(Files.isRegularFile(output))
        assertTrue(Files.isRegularFile(exportDirectory.resolve("manifest.json")))
        assertTrue(Files.isRegularFile(exportDirectory.resolve("scenes/simple.glb")))
        assertFalse(Files.exists(exportDirectory.resolve("scenes/material.glb")))
        val tree = ObjectMapper().readTree(Files.readString(report, Charsets.UTF_8))
        val export = tree["godotExport"]
        assertEquals(SceneExportStatus.PARTIAL, export["status"].asText())
        assertEquals("partial", export["status"].asText())
        assertEquals(2, export["scenesRequested"].asInt())
        assertEquals(1, export["scenesExported"].asInt())
        assertEquals(1, export["scenesFailed"].asInt())
        assertEquals("manifest.json", export["manifest"].asText())
        assertEquals("SCENE_EXPORT_FAILED", export["warnings"][0]["code"].asText())
        assertEquals("scenes/material.tscn", export["warnings"][0]["file"].asText())
        val failedScene = export["scenes"].single { it["path"].asText() == "scenes/material.tscn" }
        assertEquals("failed", failedScene["status"].asText())
        assertTrue(failedScene["error"].asText().contains("write_to_filesystem failed"))
    }

    @Test
    fun `no scenes and dry run skip export without invoking Godot`() {
        val emptyProject = temporary.resolve("empty-project")
        writeFixtureProject(emptyProject)
        val executable = fakeGodotExecutable(temporary.resolve("tools"))
        val runner = RecordingGodotRunner { error("runner must not be invoked") }
        val output = temporary.resolve("out/empty-map.json")
        val report = temporary.resolve("out/empty-report.json")

        val noScenes = runCliWithRunner(
            runner,
            "--project", emptyProject.toString(),
            "--out", output.toString(),
            "--report", report.toString(),
            "--godot", executable.toString(),
        )
        assertEquals(0, noScenes.exitCode, noScenes.stderr)
        assertEquals(0, runner.invocationCount)
        assertTrue(noScenes.stdout.contains("Godot scene export skipped: no .tscn scenes to export"))
        val tree = ObjectMapper().readTree(Files.readString(report, Charsets.UTF_8))
        assertTrue(tree["godotExport"]["enabled"].asBoolean())
        assertEquals(SceneExportStatus.SKIPPED, tree["godotExport"]["status"].asText())
        assertEquals("no .tscn scenes to export", tree["godotExport"]["message"].asText())
        assertEquals(
            temporary.resolve("out/godot-export").toString().replace('\\', '/'),
            tree["godotExport"]["outputDirectory"].asText(),
        )
        assertEquals(0, tree["godotExport"]["scenesRequested"].asInt())
        assertFalse(Files.exists(temporary.resolve("out/godot-export")))

        val project = temporary.resolve("project")
        writeFixtureProject(project)
        copySceneFixtures(project, "simple.tscn")
        val direct = GodotMigrator.migrate(
            GodotMigrateOptions(
                projectDirectory = project,
                output = temporary.resolve("dry/input-map.json"),
                dryRun = true,
                godot = executable,
                processRunner = runner,
            ),
        )
        assertEquals(0, runner.invocationCount)
        assertTrue(direct.report.godotExport.enabled)
        assertEquals(SceneExportStatus.SKIPPED, direct.report.godotExport.status)
        assertTrue(direct.report.godotExport.message!!.contains("dry run"))
        assertEquals(
            temporary.resolve("dry/godot-export").toString().replace('\\', '/'),
            direct.report.godotExport.outputDirectory,
        )
        assertFalse(Files.exists(temporary.resolve("dry/godot-export")))

        assertFailsWith<GodotMigrationException> {
            GodotMigrator.migrate(
                GodotMigrateOptions(
                    projectDirectory = project,
                    scenes = false,
                    godot = executable,
                    processRunner = runner,
                ),
            )
        }.also { assertEquals(GodotMigrateExitCode.USAGE, it.exitCode) }
        assertFailsWith<GodotMigrationException> {
            GodotMigrator.migrate(
                GodotMigrateOptions(
                    projectDirectory = project,
                    output = temporary.resolve("out.json"),
                    exportDirectory = temporary.resolve("export"),
                ),
            )
        }.also { assertEquals(GodotMigrateExitCode.USAGE, it.exitCode) }
    }

    @Test
    fun `godot usage errors fail before migrating and help documents flags`() {
        val project = temporary.resolve("project")
        writeFixtureProject(project)
        val runner = RecordingGodotRunner { error("must not run") }
        val executable = fakeGodotExecutable(temporary.resolve("tools")).toString()
        val out = temporary.resolve("out.json").toString()

        val help = runCli("--help")
        assertEquals(0, help.exitCode)
        assertTrue(help.stdout.contains("--godot EXE"))
        assertTrue(help.stdout.contains("--export-dir DIR"))
        assertTrue(help.stdout.contains("GLTFDocument"))
        assertTrue(help.stdout.contains("no Godot binary is bundled"))
        assertTrue(help.stdout.contains("not compatible with --godot"))

        val exportDirWithoutGodot = runCliWithRunner(
            runner,
            "--project", project.toString(),
            "--out", out,
            "--export-dir", temporary.resolve("export").toString(),
        )
        assertEquals(2, exportDirWithoutGodot.exitCode)
        assertTrue(exportDirWithoutGodot.stderr.contains("--export-dir requires --godot"))

        val noScenes = runCliWithRunner(
            runner,
            "--project", project.toString(),
            "--out", out,
            "--no-scenes",
            "--godot", executable,
        )
        assertEquals(2, noScenes.exitCode)
        assertTrue(noScenes.stderr.contains("--godot requires the scene inventory"))

        val missingValue = runCliWithRunner(
            runner,
            "--project", project.toString(),
            "--out", out,
            "--godot",
        )
        assertEquals(2, missingValue.exitCode)
        assertTrue(missingValue.stderr.contains("missing value for --godot"))

        val duplicate = runCliWithRunner(
            runner,
            "--project", project.toString(),
            "--out", out,
            "--godot", executable,
            "--godot", executable,
        )
        assertEquals(2, duplicate.exitCode)
        assertTrue(duplicate.stderr.contains("duplicate option --godot"))

        val missingOut = runCliWithRunner(
            runner,
            "--project", project.toString(),
            "--godot", executable,
        )
        assertEquals(2, missingOut.exitCode)
        assertTrue(missingOut.stderr.contains("--out is required unless --dry-run is used"))

        assertEquals(0, runner.invocationCount)
        assertFalse(Files.exists(temporary.resolve("out.json")))
    }

    @Test
    fun `without godot the report stays disabled and backward compatible`() {
        val project = temporary.resolve("project")
        writeFixtureProject(project)
        copySceneFixtures(project, "simple.tscn")
        val output = temporary.resolve("out/input-map.json")
        val reportJson = temporary.resolve("out/report.json")
        val reportMarkdown = temporary.resolve("out/report.md")

        val first = runCli(
            "--project", project.toString(),
            "--out", output.toString(),
            "--report", reportJson.toString(),
        )
        assertEquals(0, first.exitCode, first.stderr)
        assertFalse(first.stdout.contains("Godot scene export"), first.stdout)
        assertFalse(first.stderr.contains("Godot scene export"), first.stderr)
        assertFalse(Files.exists(temporary.resolve("out/godot-export")))

        val tree = ObjectMapper().readTree(Files.readString(reportJson, Charsets.UTF_8))
        val export = assertNotNull(tree["godotExport"])
        assertFalse(export["enabled"].asBoolean())
        assertEquals(SceneExportStatus.DISABLED, export["status"].asText())
        assertEquals(0, export["scenesRequested"].asInt())
        assertEquals(0, export["scenesExported"].asInt())
        assertEquals(0, export["scenes"].size())
        assertEquals(0, export["warnings"].size())
        assertTrue(export["outputDirectory"].isNull)
        assertTrue(export["manifest"].isNull)
        val reportBytes = Files.readAllBytes(reportJson)
        val mapBytes = Files.readAllBytes(output)

        val markdownResult = runCli(
            "--project", project.toString(),
            "--out", output.toString(),
            "--report", reportMarkdown.toString(),
        )
        assertEquals(0, markdownResult.exitCode, markdownResult.stderr)
        val markdown = Files.readString(reportMarkdown, Charsets.UTF_8)
        assertTrue(markdown.contains("## Godot scene export"))
        assertTrue(markdown.contains("Godot scene export disabled (`--godot` was not used)."))
        val markdownBytes = Files.readAllBytes(reportMarkdown)

        val second = runCli(
            "--project", project.toString(),
            "--out", output.toString(),
            "--report", reportJson.toString(),
        )
        assertEquals(0, second.exitCode, second.stderr)
        assertContentEquals(reportBytes, Files.readAllBytes(reportJson))
        assertContentEquals(mapBytes, Files.readAllBytes(output))
        val thirdMarkdown = runCli(
            "--project", project.toString(),
            "--out", output.toString(),
            "--report", reportMarkdown.toString(),
        )
        assertEquals(0, thirdMarkdown.exitCode, thirdMarkdown.stderr)
        assertContentEquals(markdownBytes, Files.readAllBytes(reportMarkdown))
    }
}
