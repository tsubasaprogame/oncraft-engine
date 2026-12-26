package org.oncraft.migrate.godot

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GodotSceneExportTest {

    @TempDir
    lateinit var temporary: Path

    @Test
    fun `bundled export script is a SceneTree GLTFDocument helper`() {
        val resource = GodotExportInvocation::class.java.getResourceAsStream(
            GodotExportInvocation.SCRIPT_RESOURCE_PATH,
        )
        assertNotNull(resource, "bundled GDScript resource must be on the classpath")
        resource.close()

        val script = GodotExportInvocation.loadScriptResource()
        assertTrue(script.startsWith("extends SceneTree"))
        for (needle in listOf(
            "func _initialize()",
            "OS.get_cmdline_user_args()",
            "GLTFDocument.new()",
            "GLTFState.new()",
            "document.append_from_scene(root, state)",
            "document.write_to_filesystem(state, target_path)",
            "GLTFDocument.append_from_scene",
            "GLTFDocument.write_to_filesystem",
            "Engine.get_version_info()",
            "oncraft.godot-scene-export",
            "--request",
            "collisionHints",
            "unsupportedNodes",
            "get_script()",
        )) {
            assertTrue(script.contains(needle), "script must contain '$needle'")
        }
        // The helper must not pretend to convert gameplay scripts or parse .tscn text itself.
        assertFalse(script.contains("FileAccess.open(\"res://"))
        assertFalse(script.contains("change_scene_to_file"))
    }

    @Test
    fun `executable resolver accepts file paths and PATH lookup with windows suffixes`() {
        val bin = temporary.resolve("bin")
        val fake = fakeGodotExecutable(bin, "godot.exe")

        assertEquals(
            fake.toAbsolutePath().normalize(),
            GodotExecutableResolver.resolve(fake, pathValue = null, windows = true),
        )
        assertEquals(
            fake.toAbsolutePath().normalize(),
            GodotExecutableResolver.resolve(
                Path.of("godot"),
                pathValue = bin.toString(),
                windows = true,
            ),
        )
        assertEquals(
            fake.toAbsolutePath().normalize(),
            GodotExecutableResolver.resolve(
                Path.of("godot"),
                pathValue = "  " + bin + java.io.File.pathSeparator,
                windows = true,
            ),
        )
        assertNull(
            GodotExecutableResolver.resolve(
                Path.of("godot.exe"),
                pathValue = temporary.resolve("empty-bin").toString(),
                windows = true,
            ),
        )
        assertNull(
            GodotExecutableResolver.resolve(
                Path.of("nested/godot.exe"),
                pathValue = bin.toString(),
                windows = true,
            ),
        )
        assertNull(
            GodotExecutableResolver.resolve(Path.of(""), pathValue = bin.toString(), windows = true),
        )
        assertNull(
            GodotExecutableResolver.resolve(
                Path.of("godot"),
                pathValue = null,
                windows = false,
            ),
        )
    }

    @Test
    fun `glb relative paths preserve directories`() {
        assertEquals("scenes/ship.glb", GodotExportInvocation.glbRelativeFor("scenes/ship.tscn"))
        assertEquals("scenes/sub/ship.glb", GodotExportInvocation.glbRelativeFor("scenes\\sub\\ship.tscn"))
        assertEquals("scenes/ship.glb", GodotExportInvocation.glbRelativeFor("scenes/ship.TSCN"))
        assertEquals("scenes/ship.glb", GodotExportInvocation.glbRelativeFor("scenes/ship"))
    }

    @Test
    fun `invocation builds headless script arguments and deterministic request`() {
        val project = temporary.resolve("project")
        writeFixtureProject(project)
        copySceneFixtures(project, "simple.tscn", "material.tscn")
        val executable = fakeGodotExecutable(temporary.resolve("tools"))
        val expectedScript = GodotExportInvocation.loadScriptResource()

        var capturedScript: String? = null
        var capturedWorkspace: Path? = null
        var capturedRequestText: String? = null
        val runner = RecordingGodotRunner { request ->
            val scriptFile = Path.of(request.arguments[request.arguments.indexOf("--script") + 1])
            assertTrue(Files.isRegularFile(scriptFile))
            capturedScript = Files.readString(scriptFile, Charsets.UTF_8)
            val requestFile = requestFileFrom(request)
            capturedWorkspace = requestFile.parent
            val requestJson = readExportRequest(request)
            capturedRequestText = Files.readString(requestFile, Charsets.UTF_8)
            val staging = Path.of(requestJson["outputDirectory"].asText())
            assertTrue(Files.isDirectory(staging), "staging directory must exist while Godot runs")
            assertTrue(
                staging.startsWith(requestFile.parent),
                "staging must stay inside the private workspace",
            )
            GodotProcessResult(exitCode = 1, stdout = "", stderr = "stop before writing outputs")
        }

        val exportDirectory = temporary.resolve("export")
        val outcome = GodotSceneExporter.export(
            projectDirectory = project,
            scenePaths = listOf("scenes/simple.tscn", "scenes/material.tscn", "scenes/simple.tscn"),
            executable = executable,
            outputDirectory = exportDirectory,
            displayOutputDirectory = "out/godot-export",
            runner = runner,
        )

        assertEquals(1, runner.invocationCount)
        assertEquals(expectedScript, capturedScript)
        assertNotNull(capturedWorkspace)
        assertFalse(Files.exists(capturedWorkspace), "private workspace must be deleted after export")

        val request = runner.requests.single()
        val projectAbsolute = project.toAbsolutePath().normalize()
        assertEquals(executable.toAbsolutePath().normalize(), request.executable)
        assertEquals(projectAbsolute, request.workingDirectory)
        assertEquals(DefaultGodotProcessRunner.DEFAULT_TIMEOUT_SECONDS, request.timeoutSeconds)

        val args = request.arguments
        assertEquals(8, args.size)
        assertEquals("--headless", args[0])
        assertEquals("--path", args[1])
        assertEquals(projectAbsolute.toString(), args[2])
        assertEquals("--script", args[3])
        assertEquals(Path.of(args[4]), capturedWorkspace!!.resolve("godot_scene_export.gd"))
        assertEquals("--", args[5])
        assertEquals("--request", args[6])
        val requestFile = Path.of(args[7])
        assertEquals(capturedWorkspace!!.resolve("request.json"), requestFile)

        val requestJson = exportTestMapper.readTree(assertNotNull(capturedRequestText))
        assertEquals(GodotExportInvocation.REQUEST_FORMAT, requestJson["format"].asText())
        assertEquals(GodotExportInvocation.REQUEST_VERSION, requestJson["version"].asInt())
        assertEquals(
            listOf("scenes/material.tscn", "scenes/simple.tscn"),
            requestJson["scenes"].map { it["path"].asText() },
        )
        assertEquals(
            listOf("scenes/material.glb", "scenes/simple.glb"),
            requestJson["scenes"].map { it["glb"].asText() },
        )
        val manifestPath = Path.of(requestJson["manifestPath"].asText())
        assertEquals(capturedWorkspace!!.resolve("manifest.raw.json"), manifestPath)
        assertTrue(
            requestJson["outputDirectory"].asText().endsWith("/staging"),
            "request output directory must be the private staging directory",
        )

        assertEquals(SceneExportStatus.FAILED, outcome.report.status)
        assertTrue(outcome.report.enabled)
        assertNull(outcome.manifest)
        assertEquals("out/godot-export", outcome.report.outputDirectory)
        assertNull(outcome.report.manifest)
        assertEquals(2, outcome.report.scenesRequested)
        assertEquals(0, outcome.report.scenesExported)
        assertEquals(2, outcome.report.scenesFailed)
        assertEquals(
            listOf(SceneExportWarningCodes.GODOT_EXIT_NONZERO),
            outcome.report.warnings.map { it.code },
        )
        assertTrue(outcome.report.message!!.contains("exited with code 1"))
        assertTrue(outcome.report.message!!.contains("stop before writing outputs"))
        assertFalse(Files.exists(exportDirectory), "failed Godot run must not create output files")
        assertEquals(
            listOf("scenes/material.tscn", "scenes/simple.tscn"),
            outcome.report.scenes.map { it.path },
        )
        assertTrue(outcome.report.scenes.all { it.status == "failed" && it.glb == null })
        val simpleResources = outcome.report.scenes.single { it.path == "scenes/simple.tscn" }
        assertTrue(simpleResources.unsupportedResources.any { it.type == "Script" })
    }

    @Test
    fun `exports fixture scenes with normalized manifest and glb material summary`() {
        val project = temporary.resolve("project")
        writeFixtureProject(project)
        copySceneFixtures(project, "simple.tscn", "material.tscn", "nested.tscn")
        val executable = fakeGodotExecutable(temporary.resolve("tools"))

        val glbBytes = buildGlb(
            minimalGlbJson(
                nodes = 4,
                cameras = 1,
                textures = 4,
                bufferViews = listOf(
                    mapOf("byteLength" to 128),
                    mapOf("byteLength" to 64),
                ),
                materials = listOf(
                    linkedMapOf(
                        "name" to "Hull",
                        "alphaMode" to "MASK",
                        "doubleSided" to true,
                        "pbrMetallicRoughness" to linkedMapOf(
                            "baseColorFactor" to listOf(0.2, 0.3, 0.4, 1.0),
                            "baseColorTexture" to mapOf("index" to 0),
                            "metallicRoughnessTexture" to mapOf("index" to 1),
                        ),
                        "normalTexture" to mapOf("index" to 2),
                        "emissiveTexture" to mapOf("index" to 3),
                        "extensions" to linkedMapOf(
                            "KHR_materials_emissive_strength" to mapOf("emissiveStrength" to 2.0),
                            "KHR_materials_clearcoat" to mapOf("clearcoatFactor" to 0.5),
                        ),
                    ),
                    linkedMapOf("name" to "Plain"),
                ),
                images = listOf(
                    mapOf("name" to "albedo", "mimeType" to "image/png", "bufferView" to 0),
                    mapOf(
                        "name" to "emissive",
                        "mimeType" to "image/png",
                        "uri" to "data:image/png;base64,AAAA",
                    ),
                    mapOf("name" to "normal", "mimeType" to "image/png", "uri" to "simple_normal.png"),
                    mapOf("name" to "orphan", "mimeType" to "image/png", "bufferView" to 9),
                ),
                lights = listOf(
                    linkedMapOf("name" to "Sun", "type" to "directional"),
                ),
                extensionsUsed = listOf("KHR_lights_punctual", "KHR_materials_clearcoat"),
            ),
        )

        val simpleScene = FakeExportedScene(
            rootType = "Node3D",
            nodes = listOf(
                mapOf("path" to "Sun", "name" to "Sun", "type" to "DirectionalLight3D"),
                mapOf("path" to "Hull", "name" to "Hull", "type" to "MeshInstance3D"),
                mapOf("path" to ".", "name" to "Ship", "type" to "Node3D"),
                mapOf("path" to "Camera", "name" to "Camera", "type" to "Camera3D"),
            ),
            lights = listOf(
                linkedMapOf(
                    "path" to "Sun",
                    "type" to "DirectionalLight3D",
                    "color" to listOf(1.0, 0.9, 0.8),
                    "energy" to 1.5,
                    "shadow" to true,
                    "skyMode" to 1,
                ),
            ),
            cameras = listOf(
                linkedMapOf(
                    "path" to "Camera",
                    "type" to "Camera3D",
                    "projection" to "perspective",
                    "fov" to 75.0,
                    "near" to 0.05,
                    "far" to 100.0,
                    "current" to true,
                ),
            ),
            scripts = listOf(
                mapOf("node" to "Hull", "path" to "scripts/hull.gd", "type" to "GDScript"),
                mapOf("node" to ".", "path" to "scripts/ship.gd", "type" to "GDScript"),
            ),
            collisionHints = listOf(
                linkedMapOf(
                    "node" to "Hull",
                    "body" to null,
                    "bodyType" to "StaticBody3D",
                    "shape" to "SphereShape3D",
                    "supported" to true,
                    "disabled" to false,
                    "parameters" to linkedMapOf(
                        "radius" to 2.0,
                        "offset" to linkedMapOf("z" to 1.0, "a" to linkedMapOf("y" to 2, "b" to 3)),
                    ),
                    "note" to "   ",
                ),
            ),
            unsupportedNodes = listOf(
                mapOf("path" to "Hull", "type" to "Control", "reason" to "UI nodes are not exported"),
                mapOf("path" to "Audio", "type" to "AudioStreamPlayer3D", "reason" to "Audio is not exported"),
            ),
            warnings = listOf(
                mapOf("code" to "Z_WARN", "file" to null, "message" to "z warning"),
                mapOf("code" to "A_WARN", "file" to "scenes/simple.tscn", "message" to "a warning"),
            ),
            glbBytes = glbBytes,
            sidecars = mapOf("scenes/simple_normal.png" to "PNGDATA".toByteArray(Charsets.UTF_8)),
        )
        val runner = exportingGodotRunner(
            godotVersion = " 4.2.stable.official.abc ",
            scenes = { path ->
                if (path == "scenes/simple.tscn") simpleScene else FakeExportedScene()
            },
        )

        val exportDirectory = temporary.resolve("out/godot-export")
        val outcome = GodotSceneExporter.export(
            projectDirectory = project,
            scenePaths = listOf("scenes/simple.tscn", "scenes/material.tscn", "scenes/nested.tscn"),
            executable = executable,
            outputDirectory = exportDirectory,
            displayOutputDirectory = "out/godot-export",
            runner = runner,
        )
        val report = outcome.report

        assertEquals(SceneExportStatus.SUCCEEDED, report.status)
        assertTrue(report.enabled)
        assertNull(report.message)
        assertEquals("out/godot-export", report.outputDirectory)
        assertEquals("manifest.json", report.manifest)
        assertEquals("4.2.stable.official.abc", report.godotVersion)
        assertEquals(3, report.scenesRequested)
        assertEquals(3, report.scenesExported)
        assertEquals(0, report.scenesFailed)
        assertEquals(6, report.totalNodes)
        assertEquals(1, report.totalLights)
        assertEquals(1, report.totalCameras)
        assertEquals(2, report.totalScripts)
        assertEquals(1, report.totalCollisionHints)
        assertEquals(2, report.totalMaterials)
        assertEquals(4, report.totalImages)
        assertEquals(
            listOf("scenes/material.tscn", "scenes/nested.tscn", "scenes/simple.tscn"),
            report.scenes.map { it.path },
        )
        assertEquals(
            listOf(
                SceneTypeCount("Node3D", 3),
                SceneTypeCount("Camera3D", 1),
                SceneTypeCount("DirectionalLight3D", 1),
                SceneTypeCount("MeshInstance3D", 1),
            ),
            report.nodeTypes,
        )
        assertEquals(
            listOf("A_WARN", "Z_WARN"),
            report.warnings.map { it.code },
        )

        val simple = report.scenes.single { it.path == "scenes/simple.tscn" }
        assertEquals("exported", simple.status)
        assertEquals("scenes/simple.glb", simple.glb)
        assertNull(simple.error)
        assertEquals("Node3D", simple.rootType)
        assertEquals(4, simple.nodeCount)
        assertEquals(
            listOf("Camera3D", "DirectionalLight3D", "MeshInstance3D", "Node3D"),
            simple.nodeTypes.map { it.type },
        )
        assertEquals(listOf(".", "Camera", "Hull", "Sun"), simple.nodes.map { it.path })
        assertEquals(1, simple.lights.size)
        assertEquals(listOf(1.0, 0.9, 0.8), simple.lights.single().color)
        assertEquals(1.5, simple.lights.single().energy)
        assertEquals(true, simple.lights.single().shadow)
        assertEquals(1, simple.lights.single().skyMode)
        assertNull(simple.lights.single().range)
        assertEquals("perspective", simple.cameras.single().projection)
        assertEquals(75.0, simple.cameras.single().fov)
        assertEquals(0.05, simple.cameras.single().near)
        assertEquals(100.0, simple.cameras.single().far)
        assertEquals(true, simple.cameras.single().current)
        assertNull(simple.cameras.single().size)
        assertEquals(listOf(".", "Hull"), simple.scripts.map { it.node })
        assertEquals(listOf("scripts/ship.gd", "scripts/hull.gd"), simple.scripts.map { it.path })
        val hint = simple.collisionHints.single()
        assertEquals("SphereShape3D", hint.shape)
        assertTrue(hint.supported)
        assertEquals(false, hint.disabled)
        assertNull(hint.note)
        assertEquals(listOf("offset", "radius"), hint.parameters.keys.toList())
        @Suppress("UNCHECKED_CAST")
        val offset = hint.parameters["offset"] as Map<String, Any?>
        assertEquals(listOf("a", "z"), offset.keys.toList())
        @Suppress("UNCHECKED_CAST")
        val nested = offset["a"] as Map<String, Any?>
        assertEquals(listOf("b", "y"), nested.keys.toList())
        assertEquals(listOf("Audio", "Hull"), simple.unsupportedNodes.map { it.path })
        assertEquals(listOf("A_WARN", "Z_WARN"), simple.warnings.map { it.code })

        val gltf = assertNotNull(simple.gltf)
        assertEquals("2.0", gltf.assetVersion)
        assertEquals(4, gltf.nodeCount)
        assertEquals(1, gltf.meshCount)
        assertEquals(1, gltf.cameraCount)
        assertEquals(2, gltf.materialCount)
        assertEquals(4, gltf.textureCount)
        assertEquals(4, gltf.imageCount)
        assertEquals(1, gltf.lightCount)
        assertEquals(
            listOf("KHR_lights_punctual", "KHR_materials_clearcoat"),
            gltf.extensionsUsed,
        )
        val hull = gltf.materials[0]
        assertEquals("Hull", hull.name)
        assertEquals("MASK", hull.alphaMode)
        assertTrue(hull.doubleSided)
        assertTrue(hull.hasBaseColorFactor)
        assertTrue(hull.hasBaseColorTexture)
        assertTrue(hull.hasMetallicRoughnessTexture)
        assertTrue(hull.hasNormalTexture)
        assertTrue(hull.hasEmissiveTexture)
        assertEquals(
            listOf("KHR_materials_clearcoat", "KHR_materials_emissive_strength"),
            hull.extensions,
        )
        val plain = gltf.materials[1]
        assertEquals("Plain", plain.name)
        assertEquals("OPAQUE", plain.alphaMode)
        assertFalse(plain.doubleSided)
        assertFalse(plain.hasBaseColorFactor)
        assertFalse(plain.hasBaseColorTexture)
        assertFalse(plain.hasMetallicRoughnessTexture)
        assertFalse(plain.hasNormalTexture)
        assertFalse(plain.hasEmissiveTexture)
        assertTrue(plain.extensions.isEmpty())

        val albedo = gltf.images[0]
        assertEquals("albedo", albedo.name)
        assertEquals("image/png", albedo.mimeType)
        assertTrue(albedo.embedded)
        assertNull(albedo.uri)
        assertEquals(128, albedo.bytes)
        val emissive = gltf.images[1]
        assertTrue(emissive.embedded)
        assertNull(emissive.uri)
        assertNull(emissive.bytes)
        val normal = gltf.images[2]
        assertFalse(normal.embedded)
        assertEquals("simple_normal.png", normal.uri)
        assertNull(normal.bytes)
        val orphan = gltf.images[3]
        assertTrue(orphan.embedded)
        assertNull(orphan.bytes)
        assertEquals(listOf(SceneExportGltfLight("Sun", "directional")), gltf.lights)

        val materialScene = report.scenes.single { it.path == "scenes/material.tscn" }
        assertEquals(
            listOf("Animation", "Shader"),
            materialScene.unsupportedResources.map { it.type },
        )
        assertEquals(
            listOf("animations/engine.tres", "shaders/space.gdshader"),
            materialScene.unsupportedResources.map { it.path },
        )
        assertTrue(
            materialScene.unsupportedResources[0].reason.contains("Animations are not carried"),
        )
        assertTrue(
            materialScene.unsupportedResources[1].reason.contains("Custom shaders are not carried"),
        )

        val nestedScene = report.scenes.single { it.path == "scenes/nested.tscn" }
        assertEquals(
            listOf("AudioStreamOggVorbis"),
            nestedScene.unsupportedResources.map { it.type },
        )
        assertTrue(
            nestedScene.unsupportedResources.single().reason.contains("Audio resources are not carried"),
        )

        val manifest = assertNotNull(outcome.manifest)
        assertEquals(GodotSceneExportManifest.FORMAT, manifest.format)
        assertEquals(GodotSceneExportManifest.VERSION, manifest.version)
        assertEquals("4.2.stable.official.abc", manifest.godotVersion)
        assertEquals(3, manifest.scenes.size)
        val manifestText = Files.readString(exportDirectory.resolve("manifest.json"), Charsets.UTF_8)
        assertEquals(GodotSceneExporter.renderManifestJson(manifest), manifestText)
        assertTrue(manifestText.endsWith("\n"))
        assertTrue(manifestText.startsWith("{\n  \"format\" : \"oncraft.godot-scene-export\""))
        assertFalse(manifestText.contains(project.toAbsolutePath().normalize().toString()))
        assertFalse(manifestText.contains(temporary.toString().replace('\\', '/')))

        assertContentEquals(glbBytes, Files.readAllBytes(exportDirectory.resolve("scenes/simple.glb")))
        assertTrue(Files.isRegularFile(exportDirectory.resolve("scenes/material.glb")))
        assertTrue(Files.isRegularFile(exportDirectory.resolve("scenes/nested.glb")))
        assertEquals(
            "PNGDATA",
            Files.readString(exportDirectory.resolve("scenes/simple_normal.png"), Charsets.UTF_8),
        )
        assertFalse(Files.exists(exportDirectory.resolve("manifest.raw.json")))
        assertFalse(Files.exists(exportDirectory.resolve("request.json")))
        assertFalse(Files.exists(exportDirectory.resolve("godot_scene_export.gd")))
        assertFalse(Files.exists(exportDirectory.resolve("manifest.json.tmp")))
        assertFalse(Files.exists(exportDirectory.resolve("scenes/simple.glb.tmp")))

        val materialGltf = assertNotNull(
            report.scenes.single { it.path == "scenes/material.tscn" }.gltf,
        )
        assertEquals(0, materialGltf.materialCount)
        assertEquals(0, materialGltf.imageCount)
    }

    @Test
    fun `manifest and report are deterministic regardless of raw ordering`() {
        val project = temporary.resolve("project")
        writeFixtureProject(project)
        copySceneFixtures(project, "simple.tscn", "material.tscn")
        val executable = fakeGodotExecutable(temporary.resolve("tools"))

        fun scene(path: String, reverse: Boolean): FakeExportedScene {
            if (path != "scenes/simple.tscn") return FakeExportedScene()
            val nodes = listOf(
                mapOf("path" to "Sun", "name" to "Sun", "type" to "DirectionalLight3D"),
                mapOf("path" to ".", "name" to "Ship", "type" to "Node3D"),
                mapOf("path" to "Hull", "name" to "Hull", "type" to "MeshInstance3D"),
            ).let { if (reverse) it.reversed() else it }
            val scripts = listOf(
                mapOf("node" to "Hull", "path" to "scripts/hull.gd", "type" to "GDScript"),
                mapOf("node" to ".", "path" to "scripts/ship.gd", "type" to "GDScript"),
            ).let { if (reverse) it.reversed() else it }
            return FakeExportedScene(
                nodes = nodes,
                scripts = scripts,
                warnings = listOf(
                    mapOf("code" to "Z_WARN", "message" to "z"),
                    mapOf("code" to "A_WARN", "message" to "a"),
                ).let { if (reverse) it.reversed() else it },
            )
        }

        val outA = temporary.resolve("run-a/export")
        val outB = temporary.resolve("run-b/export")
        val outcomeA = GodotSceneExporter.export(
            projectDirectory = project,
            scenePaths = listOf("scenes/simple.tscn", "scenes/material.tscn"),
            executable = executable,
            outputDirectory = outA,
            displayOutputDirectory = "out/godot-export",
            runner = exportingGodotRunner(scenes = { path -> scene(path, reverse = true) }),
        )
        val outcomeB = GodotSceneExporter.export(
            projectDirectory = project,
            scenePaths = listOf("scenes/material.tscn", "scenes/simple.tscn"),
            executable = executable,
            outputDirectory = outB,
            displayOutputDirectory = "out/godot-export",
            runner = exportingGodotRunner(scenes = { path -> scene(path, reverse = false) }),
        )

        assertEquals(SceneExportStatus.SUCCEEDED, outcomeA.report.status)
        assertEquals(outcomeA.report, outcomeB.report)
        assertEquals(outcomeA.manifest, outcomeB.manifest)
        val manifestA = Files.readString(outA.resolve("manifest.json"), Charsets.UTF_8)
        val manifestB = Files.readString(outB.resolve("manifest.json"), Charsets.UTF_8)
        assertEquals(manifestA, manifestB)
        assertContentEquals(
            Files.readAllBytes(outA.resolve("scenes/simple.glb")),
            Files.readAllBytes(outB.resolve("scenes/simple.glb")),
        )
        assertFalse(manifestA.contains("\r"))
        assertTrue(manifestA.contains("\"godotVersion\" : \"4.2.stable.official.abc\""))
        assertEquals(
            GodotSceneExporter.renderManifestJson(outcomeA.manifest!!),
            manifestA,
        )
    }

    @Test
    fun `all scene failures write an honest failed manifest`() {
        val project = temporary.resolve("project")
        writeFixtureProject(project)
        copySceneFixtures(project, "simple.tscn", "material.tscn", "nested.tscn")
        val executable = fakeGodotExecutable(temporary.resolve("tools"))

        val runner = exportingGodotRunner(
            scenes = { path ->
                when (path) {
                    "scenes/simple.tscn" -> FakeExportedScene(
                        status = "failed",
                        error = "cannot instantiate scene res://scenes/simple.tscn",
                        writeGlb = false,
                    )

                    "scenes/material.tscn" -> FakeExportedScene(
                        status = "exported",
                        writeGlb = false,
                    )

                    else -> FakeExportedScene(
                        status = "exported",
                        glbBytes = "not a glb at all".toByteArray(Charsets.UTF_8),
                    )
                }
            },
        )
        val exportDirectory = temporary.resolve("out/export")
        val outcome = GodotSceneExporter.export(
            projectDirectory = project,
            scenePaths = listOf("scenes/simple.tscn", "scenes/material.tscn", "scenes/nested.tscn"),
            executable = executable,
            outputDirectory = exportDirectory,
            displayOutputDirectory = "out/export",
            runner = runner,
        )
        val report = outcome.report

        assertEquals(SceneExportStatus.FAILED, report.status)
        assertEquals("all 3 scene(s) failed to export", report.message)
        assertEquals(3, report.scenesRequested)
        assertEquals(0, report.scenesExported)
        assertEquals(3, report.scenesFailed)
        assertEquals("manifest.json", report.manifest)
        assertEquals(
            listOf(
                SceneExportWarningCodes.GLB_MISSING,
                SceneExportWarningCodes.GLB_UNREADABLE,
                SceneExportWarningCodes.SCENE_EXPORT_FAILED,
            ),
            report.warnings.map { it.code },
        )
        val byPath = report.scenes.associateBy { it.path }
        assertEquals(
            "cannot instantiate scene res://scenes/simple.tscn",
            byPath.getValue("scenes/simple.tscn").error,
        )
        assertEquals(
            "Godot did not write 'scenes/material.glb'",
            byPath.getValue("scenes/material.tscn").error,
        )
        assertEquals(
            "exported glTF file 'scenes/nested.glb' is not a readable GLB",
            byPath.getValue("scenes/nested.tscn").error,
        )
        assertTrue(report.scenes.all { it.status == "failed" && it.glb == null && it.gltf == null })
        // Even failed scenes keep .tscn-derived unconverted resource reporting.
        assertTrue(
            byPath.getValue("scenes/material.tscn").unsupportedResources.any { it.type == "Animation" },
        )
        assertTrue(
            byPath.getValue("scenes/nested.tscn").unsupportedResources.any { it.type == "AudioStreamOggVorbis" },
        )

        val manifest = assertNotNull(outcome.manifest)
        assertEquals(3, manifest.scenes.size)
        assertTrue(manifest.scenes.all { it.status == "failed" && it.glb == null })
        assertTrue(Files.isRegularFile(exportDirectory.resolve("manifest.json")))
        assertFalse(Files.exists(exportDirectory.resolve("scenes/material.glb")))
        assertFalse(Files.exists(exportDirectory.resolve("scenes/nested.glb")))
    }

    @Test
    fun `partial export copies successful scenes and reports failed ones`() {
        val project = temporary.resolve("project")
        writeFixtureProject(project)
        copySceneFixtures(project, "simple.tscn", "material.tscn", "nested.tscn")
        val executable = fakeGodotExecutable(temporary.resolve("tools"))
        val runner = exportingGodotRunner(
            scenes = { path ->
                if (path == "scenes/material.tscn") {
                    FakeExportedScene(
                        status = "failed",
                        error = "GLTFDocument.append_from_scene failed with error 30",
                        writeGlb = false,
                    )
                } else {
                    FakeExportedScene()
                }
            },
        )
        val exportDirectory = temporary.resolve("out/export")
        val outcome = GodotSceneExporter.export(
            projectDirectory = project,
            scenePaths = listOf("scenes/simple.tscn", "scenes/material.tscn", "scenes/nested.tscn"),
            executable = executable,
            outputDirectory = exportDirectory,
            displayOutputDirectory = "out/export",
            runner = runner,
        )
        val report = outcome.report

        assertEquals(SceneExportStatus.PARTIAL, report.status)
        assertEquals("1 of 3 scene(s) failed to export", report.message)
        assertEquals(3, report.scenesRequested)
        assertEquals(2, report.scenesExported)
        assertEquals(1, report.scenesFailed)
        assertEquals("manifest.json", report.manifest)
        assertEquals(
            listOf(SceneExportWarningCodes.SCENE_EXPORT_FAILED),
            report.warnings.map { it.code },
        )
        assertEquals("scenes/material.tscn", report.warnings.single().file)
        assertTrue(Files.isRegularFile(exportDirectory.resolve("scenes/simple.glb")))
        assertTrue(Files.isRegularFile(exportDirectory.resolve("scenes/nested.glb")))
        assertFalse(Files.exists(exportDirectory.resolve("scenes/material.glb")))
        val manifestText = Files.readString(exportDirectory.resolve("manifest.json"), Charsets.UTF_8)
        assertTrue(manifestText.contains("\"status\" : \"failed\""))
        assertTrue(manifestText.contains("GLTFDocument.append_from_scene failed with error 30"))
        assertEquals(2, outcome.manifest!!.scenes.count { it.status == "exported" })
    }

    @Test
    fun `manifest missing a requested scene is reported per scene`() {
        val project = temporary.resolve("project")
        writeFixtureProject(project)
        copySceneFixtures(project, "simple.tscn", "material.tscn")
        val executable = fakeGodotExecutable(temporary.resolve("tools"))
        val runner = RecordingGodotRunner { request ->
            val requestJson = readExportRequest(request)
            val manifest = linkedMapOf(
                "format" to GodotSceneExportManifest.FORMAT,
                "version" to GodotSceneExportManifest.VERSION,
                "godotVersion" to "4.2.stable",
                "scenes" to listOf(
                    linkedMapOf(
                        "path" to "scenes/simple.tscn",
                        "status" to "exported",
                        "glb" to "scenes/simple.glb",
                        "nodes" to listOf(mapOf("path" to ".", "name" to "Ship", "type" to "Node3D")),
                    ),
                ),
            )
            val staging = Path.of(requestJson["outputDirectory"].asText())
            Files.createDirectories(staging.resolve("scenes"))
            Files.write(staging.resolve("scenes/simple.glb"), minimalGlb())
            Files.writeString(
                Path.of(requestJson["manifestPath"].asText()),
                exportTestMapper.writeValueAsString(manifest),
                Charsets.UTF_8,
            )
            GodotProcessResult(exitCode = 0, stdout = "", stderr = "")
        }
        val exportDirectory = temporary.resolve("out/export")
        val outcome = GodotSceneExporter.export(
            projectDirectory = project,
            scenePaths = listOf("scenes/simple.tscn", "scenes/material.tscn"),
            executable = executable,
            outputDirectory = exportDirectory,
            displayOutputDirectory = "out/export",
            runner = runner,
        )
        val report = outcome.report
        assertEquals(SceneExportStatus.PARTIAL, report.status)
        assertEquals("1 of 2 scene(s) failed to export", report.message)
        val missing = report.scenes.single { it.path == "scenes/material.tscn" }
        assertEquals("failed", missing.status)
        assertEquals("scene is missing from the Godot export manifest", missing.error)
        assertTrue(missing.unsupportedResources.any { it.type == "Shader" })
        assertEquals(
            listOf(SceneExportWarningCodes.SCENE_EXPORT_FAILED),
            report.warnings.map { it.code },
        )
        assertEquals("scenes/material.tscn", report.warnings.single().file)
        assertTrue(Files.isRegularFile(exportDirectory.resolve("scenes/simple.glb")))
        assertFalse(Files.exists(exportDirectory.resolve("scenes/material.glb")))
    }

    @Test
    fun `raw manifest parser accepts and round-trips node transform`() {
        val project = temporary.resolve("project")
        writeFixtureProject(project)
        copySceneFixtures(project, "simple.tscn")
        val executable = fakeGodotExecutable(temporary.resolve("tools"))
        val transform = linkedMapOf(
            "position" to listOf(1.5, -2.0, 3.25),
            "rotation" to listOf(90.0, 0.0, -45.5),
            "scale" to listOf(2.0, 2.0, 2.0),
        )
        val runner = RecordingGodotRunner { request ->
            val requestJson = readExportRequest(request)
            val manifest = linkedMapOf(
                "format" to GodotSceneExportManifest.FORMAT,
                "version" to GodotSceneExportManifest.VERSION,
                "godotVersion" to "4.2.stable",
                "scenes" to listOf(
                    linkedMapOf(
                        "path" to "scenes/simple.tscn",
                        "status" to "exported",
                        "glb" to "scenes/simple.glb",
                        "nodes" to listOf(
                            linkedMapOf(
                                "path" to ".",
                                "name" to "Root",
                                "type" to "Node3D",
                                "transform" to transform,
                            ),
                            linkedMapOf(
                                "path" to "./Plain",
                                "name" to "Plain",
                                "type" to "Node",
                            ),
                        ),
                    ),
                ),
            )
            val staging = Path.of(requestJson["outputDirectory"].asText())
            Files.createDirectories(staging.resolve("scenes"))
            Files.write(staging.resolve("scenes/simple.glb"), minimalGlb())
            Files.writeString(
                Path.of(requestJson["manifestPath"].asText()),
                exportTestMapper.writeValueAsString(manifest),
                Charsets.UTF_8,
            )
            GodotProcessResult(exitCode = 0, stdout = "", stderr = "")
        }
        val exportDirectory = temporary.resolve("out/export")
        val outcome = GodotSceneExporter.export(
            projectDirectory = project,
            scenePaths = listOf("scenes/simple.tscn"),
            executable = executable,
            outputDirectory = exportDirectory,
            displayOutputDirectory = "out/export",
            runner = runner,
        )

        assertEquals(SceneExportStatus.SUCCEEDED, outcome.report.status)
        val manifest = assertNotNull(outcome.manifest)
        val nodes = manifest.scenes.single().nodes
        assertEquals(2, nodes.size)

        val root = nodes.single { it.path == "." }
        val parsedTransform = assertNotNull(root.transform)
        assertEquals(listOf(1.5, -2.0, 3.25), parsedTransform.position)
        assertEquals(listOf(90.0, 0.0, -45.5), parsedTransform.rotation)
        assertEquals(listOf(2.0, 2.0, 2.0), parsedTransform.scale)

        val plain = nodes.single { it.path == "./Plain" }
        assertNull(plain.transform)

        val rendered = GodotSceneExporter.renderManifestJson(manifest)
        assertTrue(rendered.contains("\"transform\""), "rendered manifest must contain transform key")
        assertTrue(rendered.contains("\"position\""), "rendered manifest must contain position")
        assertTrue(rendered.contains("1.5"))
        assertTrue(rendered.contains("-45.5"))

        val rootJson = exportTestMapper.readTree(rendered)["scenes"][0]["nodes"][0]
        assertTrue(rootJson.has("transform"))
        assertEquals(1.5, rootJson["transform"]["position"][0].asDouble())
        assertEquals(-45.5, rootJson["transform"]["rotation"][2].asDouble())
        assertEquals(2.0, rootJson["transform"]["scale"][1].asDouble())

        val plainJson = exportTestMapper.readTree(rendered)["scenes"][0]["nodes"][1]
        assertFalse(plainJson.has("transform"), "node without transform must not emit transform key")
    }

    @Test
    fun `godot not found falls back to tscn inventory without running a process`() {
        val project = temporary.resolve("project")
        writeFixtureProject(project)
        copySceneFixtures(project, "simple.tscn", "material.tscn")
        val missingExecutable = temporary.resolve("missing/godot")
        val runner = RecordingGodotRunner { error("runner must not be invoked when executable is missing") }
        val exportDirectory = temporary.resolve("out/export")

        val outcome = GodotSceneExporter.export(
            projectDirectory = project,
            scenePaths = listOf("scenes/simple.tscn", "scenes/material.tscn"),
            executable = missingExecutable,
            outputDirectory = exportDirectory,
            displayOutputDirectory = "out/export",
            runner = runner,
        )
        val report = outcome.report

        assertEquals(0, runner.invocationCount)
        assertEquals(SceneExportStatus.FAILED, report.status)
        assertTrue(report.enabled)
        assertNull(report.manifest)
        assertEquals("out/export", report.outputDirectory)
        assertEquals(2, report.scenesRequested)
        assertEquals(0, report.scenesExported)
        assertEquals(2, report.scenesFailed)
        val warning = report.warnings.single()
        assertEquals(SceneExportWarningCodes.GODOT_NOT_FOUND, warning.code)
        assertNull(warning.file)
        assertTrue(warning.message.contains("falling back to the .tscn inventory"))
        assertTrue(report.message!!.contains("Godot executable not found"))
        assertEquals(
            listOf("scenes/material.tscn", "scenes/simple.tscn"),
            report.scenes.map { it.path },
        )
        assertTrue(report.scenes.all { it.status == "failed" && it.glb == null && it.error == report.message })
        val simple = report.scenes.single { it.path == "scenes/simple.tscn" }
        assertTrue(simple.unsupportedResources.any { it.type == "Script" })
        assertTrue(simple.unsupportedResources.any { it.type == "PackedScene" })
        assertFalse(Files.exists(exportDirectory))
    }

    @Test
    fun `nonzero exit and runner exception produce sanitized failures`() {
        val project = temporary.resolve("project")
        writeFixtureProject(project)
        copySceneFixtures(project, "simple.tscn")
        val executable = fakeGodotExecutable(temporary.resolve("tools"))
        val projectForward = project.toAbsolutePath().normalize().toString().replace('\\', '/')

        lateinit var workspace: Path
        val longFailure = RecordingGodotRunner { request ->
            workspace = requestFileFrom(request).parent
            val details = "failure at ${request.workingDirectory} workspace $workspace\n" +
                "second line " + "x".repeat(600)
            GodotProcessResult(exitCode = 7, stdout = "ignored stdout", stderr = details)
        }
        val first = GodotSceneExporter.export(
            projectDirectory = project,
            scenePaths = listOf("scenes/simple.tscn"),
            executable = executable,
            outputDirectory = temporary.resolve("out/first"),
            displayOutputDirectory = "out/first",
            runner = longFailure,
        )
        val firstMessage = first.report.message!!
        assertTrue(firstMessage.startsWith("Godot scene export exited with code 7: "))
        assertTrue(firstMessage.contains("failure at <project> workspace <work> second line"))
        assertTrue(firstMessage.endsWith("..."))
        assertFalse(firstMessage.contains(projectForward))
        assertFalse(firstMessage.contains(workspace.toAbsolutePath().normalize().toString().replace('\\', '/')))
        assertFalse(firstMessage.contains("\n"))
        assertEquals(
            SceneExportWarningCodes.GODOT_EXIT_NONZERO,
            first.report.warnings.single().code,
        )

        val stdoutFailure = RecordingGodotRunner {
            GodotProcessResult(exitCode = 2, stdout = "stdout says failed", stderr = "")
        }
        val second = GodotSceneExporter.export(
            projectDirectory = project,
            scenePaths = listOf("scenes/simple.tscn"),
            executable = executable,
            outputDirectory = temporary.resolve("out/second"),
            displayOutputDirectory = "out/second",
            runner = stdoutFailure,
        )
        assertEquals(
            "Godot scene export exited with code 2: stdout says failed",
            second.report.message,
        )

        val throwing = RecordingGodotRunner { request ->
            throw IOException(
                "cannot launch at ${requestFileFrom(request).parent} for ${request.workingDirectory}",
            )
        }
        val third = GodotSceneExporter.export(
            projectDirectory = project,
            scenePaths = listOf("scenes/simple.tscn"),
            executable = executable,
            outputDirectory = temporary.resolve("out/third"),
            displayOutputDirectory = "out/third",
            runner = throwing,
        )
        val thirdMessage = third.report.message!!
        assertTrue(thirdMessage.contains("cannot run Godot executable"))
        assertTrue(thirdMessage.contains("cannot launch at <work> for <project>"))
        assertEquals(
            SceneExportWarningCodes.GODOT_EXECUTION_FAILED,
            third.report.warnings.single().code,
        )
        assertFalse(Files.exists(temporary.resolve("out/first")))
        assertFalse(Files.exists(temporary.resolve("out/second")))
        assertFalse(Files.exists(temporary.resolve("out/third")))
    }

    @Test
    fun `missing invalid and unsupported manifests fail without outputs`() {
        val project = temporary.resolve("project")
        writeFixtureProject(project)
        copySceneFixtures(project, "simple.tscn")
        val executable = fakeGodotExecutable(temporary.resolve("tools"))

        fun run(
            directory: Path,
            runner: GodotProcessRunner,
        ): SceneExportOutcome = GodotSceneExporter.export(
            projectDirectory = project,
            scenePaths = listOf("scenes/simple.tscn"),
            executable = executable,
            outputDirectory = directory,
            displayOutputDirectory = "out/export",
            runner = runner,
        )

        val missing = run(
            temporary.resolve("out/missing"),
            RecordingGodotRunner { GodotProcessResult(exitCode = 0, stdout = "", stderr = "") },
        )
        assertEquals(SceneExportStatus.FAILED, missing.report.status)
        assertEquals(
            SceneExportWarningCodes.GODOT_MANIFEST_MISSING,
            missing.report.warnings.single().code,
        )
        assertTrue(missing.report.message!!.contains("did not write the scene export manifest"))
        assertNull(missing.report.manifest)
        assertNull(missing.manifest)
        assertFalse(Files.exists(temporary.resolve("out/missing")))

        val invalid = run(
            temporary.resolve("out/invalid"),
            RecordingGodotRunner { request ->
                val manifestPath = Path.of(readExportRequest(request)["manifestPath"].asText())
                Files.writeString(manifestPath, "not json", Charsets.UTF_8)
                GodotProcessResult(exitCode = 0, stdout = "", stderr = "")
            },
        )
        assertEquals(SceneExportStatus.FAILED, invalid.report.status)
        assertEquals(
            SceneExportWarningCodes.GODOT_MANIFEST_INVALID,
            invalid.report.warnings.single().code,
        )
        assertTrue(invalid.report.message!!.contains("cannot parse Godot scene export manifest"))
        assertFalse(Files.exists(temporary.resolve("out/invalid")))

        val wrongFormat = run(
            temporary.resolve("out/wrong-format"),
            RecordingGodotRunner { request ->
                val manifestPath = Path.of(readExportRequest(request)["manifestPath"].asText())
                Files.writeString(
                    manifestPath,
                    """{"format":"something-else","version":1,"scenes":[]}""",
                    Charsets.UTF_8,
                )
                GodotProcessResult(exitCode = 0, stdout = "", stderr = "")
            },
        )
        assertEquals(
            SceneExportWarningCodes.GODOT_MANIFEST_INVALID,
            wrongFormat.report.warnings.single().code,
        )
        assertTrue(
            wrongFormat.report.message!!.contains(
                "unsupported Godot scene export manifest format 'something-else' version 1",
            ),
        )
        assertFalse(Files.exists(temporary.resolve("out/wrong-format")))

        val wrongVersion = run(
            temporary.resolve("out/wrong-version"),
            RecordingGodotRunner { request ->
                val manifestPath = Path.of(readExportRequest(request)["manifestPath"].asText())
                Files.writeString(
                    manifestPath,
                    """{"format":"oncraft.godot-scene-export","version":99,"scenes":[]}""",
                    Charsets.UTF_8,
                )
                GodotProcessResult(exitCode = 0, stdout = "", stderr = "")
            },
        )
        assertEquals(
            SceneExportWarningCodes.GODOT_MANIFEST_INVALID,
            wrongVersion.report.warnings.single().code,
        )
        assertTrue(wrongVersion.report.message!!.contains("version 99"))
        assertFalse(Files.exists(temporary.resolve("out/wrong-version")))
    }

    @Test
    fun `unsafe scene paths and output write failures are reported without leaking paths`() {
        val project = temporary.resolve("project")
        writeFixtureProject(project)
        copySceneFixtures(project, "simple.tscn")
        val executable = fakeGodotExecutable(temporary.resolve("tools"))

        val unsafeRunner = RecordingGodotRunner { error("runner must not run for unsafe paths") }
        val unsafe = GodotSceneExporter.export(
            projectDirectory = project,
            scenePaths = listOf("../escape.tscn"),
            executable = executable,
            outputDirectory = temporary.resolve("out/unsafe"),
            displayOutputDirectory = "out/unsafe",
            runner = unsafeRunner,
        )
        assertEquals(0, unsafeRunner.invocationCount)
        assertEquals(SceneExportStatus.FAILED, unsafe.report.status)
        assertEquals(SceneExportWarningCodes.OUTPUT_WRITE_FAILED, unsafe.report.warnings.single().code)
        assertTrue(unsafe.report.message!!.contains("unsafe derived GLB path"))
        assertFalse(Files.exists(temporary.resolve("out/unsafe")))
        assertFalse(Files.exists(temporary.resolve("escape.glb")))

        val blockedOutput = temporary.resolve("out/blocked")
        Files.createDirectories(blockedOutput.parent)
        Files.writeString(blockedOutput, "file blocks directory creation", Charsets.UTF_8)
        val outcome = GodotSceneExporter.export(
            projectDirectory = project,
            scenePaths = listOf("scenes/simple.tscn"),
            executable = executable,
            outputDirectory = blockedOutput,
            displayOutputDirectory = "out/blocked",
            runner = exportingGodotRunner(),
        )
        val report = outcome.report
        assertEquals(SceneExportStatus.FAILED, report.status)
        assertNull(report.manifest)
        assertNull(outcome.manifest)
        assertEquals(0, report.scenesExported)
        assertEquals(1, report.scenesFailed)
        assertNull(report.scenes.single().glb)
        assertNull(report.scenes.single().gltf)
        assertEquals(
            SceneExportWarningCodes.OUTPUT_WRITE_FAILED,
            report.warnings.single().code,
        )
        val message = report.message!!
        assertTrue(message.contains("cannot write scene export output"))
        assertTrue(message.contains("<output>"))
        assertFalse(message.contains(blockedOutput.toAbsolutePath().normalize().toString()))
        assertFalse(message.contains(blockedOutput.toAbsolutePath().normalize().toString().replace('\\', '/')))
        assertFalse(message.contains(temporary.toString()))
        assertEquals("file blocks directory creation", Files.readString(blockedOutput, Charsets.UTF_8))
    }

    @Test
    fun `escaping sidecar image path fails output write without leaving files`() {
        val project = temporary.resolve("project")
        writeFixtureProject(project)
        copySceneFixtures(project, "simple.tscn")
        val executable = fakeGodotExecutable(temporary.resolve("tools"))
        val glb = buildGlb(
            minimalGlbJson(
                images = listOf(
                    mapOf("name" to "escape", "mimeType" to "image/png", "uri" to "../escape.png"),
                ),
            ),
        )
        val runner = exportingGodotRunner(
            scenes = { FakeExportedScene(glbBytes = glb) },
        )
        val exportDirectory = temporary.resolve("out/escape-sidecar")

        val outcome = GodotSceneExporter.export(
            projectDirectory = project,
            scenePaths = listOf("scenes/simple.tscn"),
            executable = executable,
            outputDirectory = exportDirectory,
            displayOutputDirectory = "out/escape-sidecar",
            runner = runner,
        )

        assertEquals(SceneExportStatus.FAILED, outcome.report.status)
        assertNull(outcome.manifest)
        assertNull(outcome.report.manifest)
        assertEquals(0, outcome.report.scenesExported)
        assertEquals(1, outcome.report.scenesFailed)
        assertEquals(
            SceneExportWarningCodes.OUTPUT_WRITE_FAILED,
            outcome.report.warnings.single().code,
        )
        assertTrue(outcome.report.message!!.contains("../escape.png"))
        assertFalse(outcome.report.message!!.contains(temporary.toString()))
        assertFalse(Files.exists(temporary.resolve("out/escape.png")))
        assertFalse(Files.exists(exportDirectory.resolve("escape.png")))
        assertFalse(Files.exists(exportDirectory.resolve("scenes/simple.glb")))
        assertFalse(Files.exists(exportDirectory.resolve("manifest.json")))
    }

    @Test
    fun `empty scene list is skipped without touching the filesystem`() {
        val project = temporary.resolve("project")
        writeFixtureProject(project)
        val runner = RecordingGodotRunner { error("runner must not be called") }
        val exportDirectory = temporary.resolve("out/export")
        val outcome = GodotSceneExporter.export(
            projectDirectory = project,
            scenePaths = emptyList(),
            executable = fakeGodotExecutable(temporary.resolve("tools")),
            outputDirectory = exportDirectory,
            displayOutputDirectory = "out/export",
            runner = runner,
        )
        assertEquals(0, runner.invocationCount)
        assertTrue(outcome.report.enabled)
        assertEquals(SceneExportStatus.SKIPPED, outcome.report.status)
        assertEquals("no .tscn scenes to export", outcome.report.message)
        assertEquals("out/export", outcome.report.outputDirectory)
        assertEquals(0, outcome.report.scenesRequested)
        assertNull(outcome.manifest)
        assertFalse(Files.exists(exportDirectory))
    }

    @Test
    fun `glb reader summarizes materials images lights and rejects invalid containers`() {
        val json = minimalGlbJson(
            nodes = 2,
            materials = listOf(
                linkedMapOf(
                    "name" to "Hull",
                    "alphaMode" to "BLEND",
                    "doubleSided" to true,
                    "pbrMetallicRoughness" to linkedMapOf(
                        "baseColorTexture" to mapOf("index" to 0),
                        "metallicRoughnessTexture" to mapOf("index" to 1),
                    ),
                    "normalTexture" to mapOf("index" to 2),
                    "emissiveTexture" to mapOf("index" to 3),
                    "extensions" to linkedMapOf("Z_ext" to mapOf<String, Any>(), "A_ext" to mapOf<String, Any>()),
                ),
            ),
            images = listOf(
                mapOf("name" to "embedded", "mimeType" to "image/png", "bufferView" to 0),
                mapOf("name" to "external", "mimeType" to "image/png", "uri" to "textures/hull.png"),
                mapOf("name" to "data", "uri" to "data:image/png;base64,AAAA"),
                mapOf("name" to "no-view", "bufferView" to 5),
            ),
            lights = listOf(mapOf("name" to "Lamp", "type" to "point")),
            cameras = 1,
            textures = 4,
            bufferViews = listOf(mapOf("byteLength" to 256)),
            extensionsUsed = listOf("KHR_lights_punctual", "KHR_materials_clearcoat"),
        )
        val summary = assertNotNull(GltfGlbReader.summarize(buildGlb(json, ByteArray(16))))
        assertEquals("2.0", summary.assetVersion)
        assertEquals(2, summary.nodeCount)
        assertEquals(1, summary.meshCount)
        assertEquals(1, summary.cameraCount)
        assertEquals(1, summary.materialCount)
        assertEquals(4, summary.textureCount)
        assertEquals(4, summary.imageCount)
        assertEquals(1, summary.lightCount)
        assertEquals(listOf("KHR_lights_punctual", "KHR_materials_clearcoat"), summary.extensionsUsed)
        val material = summary.materials.single()
        assertEquals("Hull", material.name)
        assertEquals("BLEND", material.alphaMode)
        assertTrue(material.doubleSided)
        assertFalse(material.hasBaseColorFactor)
        assertTrue(material.hasBaseColorTexture)
        assertTrue(material.hasMetallicRoughnessTexture)
        assertTrue(material.hasNormalTexture)
        assertTrue(material.hasEmissiveTexture)
        assertEquals(listOf("A_ext", "Z_ext"), material.extensions)
        assertEquals(256, summary.images[0].bytes)
        assertTrue(summary.images[0].embedded)
        assertNull(summary.images[0].uri)
        assertFalse(summary.images[1].embedded)
        assertEquals("textures/hull.png", summary.images[1].uri)
        assertTrue(summary.images[2].embedded)
        assertNull(summary.images[2].uri)
        assertTrue(summary.images[3].embedded)
        assertNull(summary.images[3].bytes)
        assertEquals(listOf(SceneExportGltfLight("Lamp", "point")), summary.lights)

        assertNull(GltfGlbReader.summarize(ByteArray(0)))
        assertNull(GltfGlbReader.summarize("not a glb file at all, definitely too short".toByteArray()))
        val wrongMagic = buildGlb(minimalGlbJson())
        wrongMagic[0] = 0
        assertNull(GltfGlbReader.summarize(wrongMagic))
        val wrongVersion = buildGlb(minimalGlbJson())
        wrongVersion[4] = 1
        assertNull(GltfGlbReader.summarize(wrongVersion))
        val truncated = buildGlb(minimalGlbJson()).copyOfRange(0, 30)
        assertNull(GltfGlbReader.summarize(truncated))
        val jsonBytes = "{broken".toByteArray(Charsets.UTF_8)
        val paddedJson = jsonBytes + ByteArray((4 - jsonBytes.size % 4) % 4) { ' '.code.toByte() }
        val badJsonGlb = java.nio.ByteBuffer.allocate(12 + 8 + paddedJson.size)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .putInt(0x46546C67)
            .putInt(2)
            .putInt(12 + 8 + paddedJson.size)
            .putInt(paddedJson.size)
            .putInt(0x4E4F534A)
            .put(paddedJson)
            .array()
        assertNull(GltfGlbReader.summarize(badJsonGlb))
        assertNull(GltfGlbReader.summarize(buildGlb("[]")))
    }
}
