package org.oncraft.migrate.godot

import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GodotSceneInventoryTest {

    @TempDir
    lateinit var temporary: Path

    @Test
    fun `parses godot 4 scene with resources and attached script`() {
        val scene = GodotSceneParser.parse(
            fixtureText("scenes/simple.tscn"),
            "scenes/simple.tscn",
        )

        assertEquals("scenes/simple.tscn", scene.path)
        assertEquals(3, scene.format)
        assertEquals(4, scene.loadSteps)
        assertEquals("uid://simple", scene.uid)
        assertEquals(4, scene.nodes.size)
        assertEquals(3, scene.resources.count { it.external })
        assertEquals(1, scene.resources.count { !it.external })
        assertEquals(listOf("scripts/ship.gd"), scene.attachedScripts)
        assertTrue(scene.warnings.isEmpty())

        val root = scene.nodes.first()
        assertNull(root.parent)
        assertEquals("Ship", root.name)
        assertEquals("Node3D", root.type)
        assertEquals(
            listOf("Node3D", "MeshInstance3D", "Camera3D", "DirectionalLight3D"),
            scene.nodes.map { it.type },
        )
        assertEquals(
            "models/hull.res",
            scene.resources.single { it.id == "1_hull" }.path,
        )
    }

    @Test
    fun `parses godot 3 scene format with whitespace in ExtResource calls`() {
        val scene = GodotSceneParser.parse(
            fixtureText("scenes/legacy3.tscn"),
            "scenes/legacy3.tscn",
        )

        assertEquals(2, scene.format)
        assertEquals(4, scene.nodes.size)
        assertEquals("Spatial", scene.nodes.first().type)
        assertEquals(2, scene.resources.count { it.external })
        assertEquals(listOf("scripts/legacy.gd"), scene.attachedScripts)
        assertEquals("models/legacy.mesh", scene.resources.single { it.id == "1" }.path)
        assertTrue(scene.warnings.isEmpty())
    }

    @Test
    fun `tolerates escapes unknown properties and multiline values`() {
        val text = """
            [gd_scene format=3 uid="uid://quoted"]

            [ext_resource type="Script" path="res://scripts/quo\"te.gd" id="1"]

            [node name="Quoted\"Node" type="Node3D"]
            script = ExtResource("1")
            text = PackedStringArray(
            "line \"one\"",
            "line two"
            )
            path = NodePath("../Quoted\"Node")
            vector = Vector3(1, 2, 3)
            nested = {
            "unknown": [1, 2, 3]
            }
        """.trimIndent()

        val scene = GodotSceneParser.parse(text, "quoted.tscn")

        assertEquals("uid://quoted", scene.uid)
        assertEquals("""Quoted"Node""", scene.nodes.single().name)
        assertEquals(listOf("""scripts/quo"te.gd"""), scene.attachedScripts)
        assertTrue(scene.warnings.isEmpty())
    }

    @Test
    fun `malformed scene warns with relative path and does not throw`() {
        val scene = GodotSceneParser.parse(
            fixtureText("scenes/malformed.tscn"),
            "scenes/malformed.tscn",
        )

        assertNull(scene.format)
        assertTrue(scene.nodes.isEmpty())
        val warning = scene.warnings.single()
        assertEquals("scenes/malformed.tscn", warning.file)
        assertEquals(1, warning.line)
        assertEquals(SceneWarningCodes.MALFORMED_SCENE, warning.code)
        assertTrue(warning.message.contains("Unterminated"))

        val garbage = GodotSceneParser.parse("not a scene at all\n", "garbage.tscn")
        assertTrue(garbage.nodes.isEmpty())
        assertTrue(garbage.warnings.any { it.code == SceneWarningCodes.MALFORMED_SCENE })
    }

    @Test
    fun `inventory aggregates exact counts across fixture scenes`() {
        val report = buildReport(fixtureProject())

        val scenes = report.scenes
        assertTrue(scenes.enabled)
        assertEquals(6, scenes.scanned)
        assertEquals(0, scenes.skipped)
        assertEquals(19, scenes.totalNodes)
        assertEquals(12, scenes.totalExternalResources)
        assertEquals(3, scenes.totalSubResources)
        assertEquals(2, scenes.instancedScenes)
        assertEquals(3, scenes.scriptAttachments)

        assertEquals(
            listOf(
                SceneFormatCount(2, 1),
                SceneFormatCount(3, 4),
                SceneFormatCount(null, 1),
            ),
            scenes.formats,
        )
        assertEquals(
            listOf(
                SceneTypeCount("Node3D", 4),
                SceneTypeCount("MeshInstance3D", 3),
                SceneTypeCount("Instance", 2),
                SceneTypeCount("AnimationPlayer", 1),
                SceneTypeCount("AudioStreamPlayer3D", 1),
                SceneTypeCount("Camera", 1),
                SceneTypeCount("Camera3D", 1),
                SceneTypeCount("DirectionalLight3D", 1),
                SceneTypeCount("Marker3D", 1),
                SceneTypeCount("MeshInstance", 1),
                SceneTypeCount("OmniLight", 1),
                SceneTypeCount("Spatial", 1),
                SceneTypeCount("StaticBody3D", 1),
            ),
            scenes.nodeTypes,
        )
        assertEquals(
            listOf(
                SceneTypeCount("Script", 3),
                SceneTypeCount("PackedScene", 2),
                SceneTypeCount("Animation", 1),
                SceneTypeCount("ArrayMesh", 1),
                SceneTypeCount("AudioStreamOggVorbis", 1),
                SceneTypeCount("Mesh", 1),
                SceneTypeCount("Shader", 1),
                SceneTypeCount("StandardMaterial3D", 1),
                SceneTypeCount("Texture2D", 1),
            ),
            scenes.externalResourceTypes,
        )
        assertEquals(
            listOf(
                SceneTypeCount("StandardMaterial3D", 2),
                SceneTypeCount("SphereShape3D", 1),
            ),
            scenes.subResourceTypes,
        )
        assertEquals(
            listOf(
                SceneTypeCount("Node3D", 4),
                SceneTypeCount("(none)", 1),
                SceneTypeCount("Spatial", 1),
            ),
            scenes.roots,
        )

        assertEquals(12, scenes.assets.total)
        assertEquals(12, scenes.assets.unique)
        assertEquals(
            listOf(
                SceneNameCount(".gd", 2),
                SceneNameCount(".tres", 2),
                SceneNameCount(".cs", 1),
                SceneNameCount(".gdshader", 1),
                SceneNameCount(".glb", 1),
                SceneNameCount(".mesh", 1),
                SceneNameCount(".ogg", 1),
                SceneNameCount(".png", 1),
                SceneNameCount(".res", 1),
                SceneNameCount(".tscn", 1),
            ),
            scenes.assets.byExtension,
        )
        assertEquals(
            listOf(
                SceneNameCount("script", 3),
                SceneNameCount("mesh", 2),
                SceneNameCount("scene", 2),
                SceneNameCount("animation", 1),
                SceneNameCount("audio", 1),
                SceneNameCount("material", 1),
                SceneNameCount("shader", 1),
                SceneNameCount("texture", 1),
            ),
            scenes.assets.byType,
        )
        assertEquals(
            listOf(
                SceneNameCount("scripts/field.cs", 1),
                SceneNameCount("scripts/legacy.gd", 1),
                SceneNameCount("scripts/ship.gd", 1),
            ),
            scenes.attachedScripts,
        )

        val warning = scenes.warnings.single()
        assertEquals("scenes/malformed.tscn", warning.file)
        assertEquals(SceneWarningCodes.MALFORMED_SCENE, warning.code)
    }

    @Test
    fun `per-scene entries list root nodes instances and scripts`() {
        val report = buildReport(fixtureProject())
        val byPath = report.scenes.scenes.associateBy { it.path }

        assertEquals(
            listOf(
                "scenes/instanced.tscn",
                "scenes/legacy3.tscn",
                "scenes/malformed.tscn",
                "scenes/material.tscn",
                "scenes/nested.tscn",
                "scenes/simple.tscn",
            ),
            report.scenes.scenes.map { it.path },
        )

        val simple = byPath.getValue("scenes/simple.tscn")
        assertEquals(3, simple.format)
        assertEquals("Node3D", simple.rootType)
        assertNull(simple.rootScene)
        assertEquals(4, simple.nodeCount)
        assertEquals(4, simple.nodeTypeCount)
        assertEquals(3, simple.externalResources)
        assertEquals(1, simple.subResources)
        assertEquals(0, simple.instancedScenes)
        assertEquals(1, simple.scriptCount)
        assertEquals(listOf("scripts/ship.gd"), simple.scripts)

        val instanced = byPath.getValue("scenes/instanced.tscn")
        assertEquals(3, instanced.nodeCount)
        assertEquals(2, instanced.nodeTypeCount)
        assertEquals(2, instanced.instancedScenes)
        assertEquals(listOf(SceneTypeCount("Instance", 2), SceneTypeCount("Node3D", 1)), instanced.nodeTypes)
        assertEquals(listOf("scripts/field.cs"), instanced.scripts)

        val nested = byPath.getValue("scenes/nested.tscn")
        assertEquals(5, nested.nodeCount)
        assertEquals(5, nested.nodeTypeCount)
        assertEquals(2, nested.externalResources)
        assertEquals(0, nested.subResources)

        val malformed = byPath.getValue("scenes/malformed.tscn")
        assertNull(malformed.format)
        assertEquals("(none)", malformed.rootType)
        assertEquals(0, malformed.nodeCount)
    }

    @Test
    fun `json and markdown are deterministic and use relative paths`() {
        val projectDirectory = fixtureProject()
        val project = parsedFixture()
        val conversion = GodotInputConverter.convert(project)
        val first = GodotMigrationReportBuilder.build(
            project = project,
            conversion = conversion,
            config = conversion.config,
            projectDirectory = projectDirectory,
        )
        val second = GodotMigrationReportBuilder.build(
            project = project,
            conversion = conversion,
            config = conversion.config,
            projectDirectory = projectDirectory,
        )

        val json = GodotMigrationReportBuilder.renderJson(first)
        assertEquals(json, GodotMigrationReportBuilder.renderJson(first))
        assertEquals(json, GodotMigrationReportBuilder.renderJson(second))
        assertFalse(json.contains(projectDirectory.toAbsolutePath().toString()))
        assertFalse(json.contains(projectDirectory.toAbsolutePath().toString().replace('\\', '/')))
        assertFalse(json.contains(":\\"))
        assertTrue(json.contains("\"scenes\""))
        assertTrue(json.contains("\"path\" : \"scenes/simple.tscn\""))

        val tree = ObjectMapper().readTree(json)
        assertEquals(6, tree["scenes"]["scanned"].asInt())
        assertEquals(19, tree["scenes"]["totalNodes"].asInt())
        assertEquals("Node3D", tree["scenes"]["roots"][0]["type"].asText())
        assertEquals(3, tree["scenes"]["assets"]["byType"][0]["count"].asInt())

        val markdown = GodotMigrationReportBuilder.renderMarkdown(first)
        assertEquals(markdown, GodotMigrationReportBuilder.renderMarkdown(second))
        assertTrue(markdown.contains("## Scenes"))
        assertTrue(markdown.contains("### Node types"))
        assertTrue(markdown.contains("### Asset extensions"))
        assertTrue(markdown.contains("### Scene files"))
        assertTrue(markdown.contains("| `scenes/simple.tscn` |"))
        assertTrue(markdown.contains("### Scene warnings"))
        assertTrue(markdown.contains("scenes/malformed.tscn"))
        assertFalse(markdown.contains(projectDirectory.toAbsolutePath().toString()))
    }

    @Test
    fun `project without scenes reports zero scenes and no warnings`() {
        val projectDirectory = temporary.resolve("empty-project")
        writeFixtureProject(projectDirectory)
        val report = buildReport(projectDirectory)

        assertTrue(report.scenes.enabled)
        assertEquals(0, report.scenes.scanned)
        assertEquals(0, report.scenes.skipped)
        assertEquals(0, report.scenes.totalNodes)
        assertEquals(0, report.scenes.assets.total)
        assertTrue(report.scenes.scenes.isEmpty())
        assertTrue(report.scenes.warnings.isEmpty())

        val markdown = GodotMigrationReportBuilder.renderMarkdown(report)
        assertTrue(markdown.contains("No `.tscn` scenes found."))
    }

    @Test
    fun `disabled scene inventory keeps the report shape`() {
        val projectDirectory = fixtureProject("disabled-project")
        val project = parsedFixture()
        val conversion = GodotInputConverter.convert(project)
        val report = GodotMigrationReportBuilder.build(
            project = project,
            conversion = conversion,
            config = conversion.config,
            projectDirectory = projectDirectory,
            includeScenes = false,
        )

        assertFalse(report.scenes.enabled)
        assertEquals(0, report.scenes.scanned)
        assertTrue(report.scenes.scenes.isEmpty())
        assertTrue(report.scenes.warnings.isEmpty())
        assertTrue(
            GodotMigrationReportBuilder.renderMarkdown(report)
                .contains("Scene inventory disabled (`--no-scenes`)."),
        )
        val tree = ObjectMapper().readTree(GodotMigrationReportBuilder.renderJson(report))
        assertFalse(tree["scenes"]["enabled"].asBoolean())
    }

    @Test
    fun `inherited scene root instance is reported`() {
        val projectDirectory = temporary.resolve("inherited-project")
        writeFixtureProject(projectDirectory)
        val scenePath = projectDirectory.resolve("scenes/derived.tscn")
        Files.createDirectories(scenePath.parent)
        Files.writeString(
            scenePath,
            """
            [gd_scene load_steps=2 format=3]

            [ext_resource type="PackedScene" path="res://scenes/base.tscn" id="1_base"]

            [node name="Derived" instance=ExtResource("1_base")]
            """.trimIndent(),
            Charsets.UTF_8,
        )

        val report = buildReport(projectDirectory)
        val scene = report.scenes.scenes.single()

        assertEquals(1, scene.nodeCount)
        assertEquals("Instance", scene.rootType)
        assertEquals("scenes/base.tscn", scene.rootScene)
        assertEquals(1, scene.instancedScenes)
        assertEquals(listOf(SceneTypeCount("Instance", 1)), report.scenes.roots)
        assertEquals(1, report.scenes.assets.total)
        assertEquals(listOf(SceneNameCount("scene", 1)), report.scenes.assets.byType)
        assertTrue(report.scenes.warnings.isEmpty())
    }

    @Test
    fun `per-scene node types are capped while totals stay exact`() {
        val projectDirectory = temporary.resolve("capped-types")
        writeFixtureProject(projectDirectory)
        val builder = StringBuilder()
        builder.appendLine("[gd_scene format=3]")
        builder.appendLine("[node name=\"Root\" type=\"Node3D\"]")
        for (index in 0 until 25) {
            builder.appendLine("[node name=\"Probe$index\" type=\"Probe$index\" parent=\".\"]")
        }
        val scenePath = projectDirectory.resolve("scenes/types.tscn")
        Files.createDirectories(scenePath.parent)
        Files.writeString(scenePath, builder.toString(), Charsets.UTF_8)

        val report = buildReport(projectDirectory)
        val scene = report.scenes.scenes.single()
        assertEquals(26, scene.nodeCount)
        assertEquals(26, scene.nodeTypeCount)
        assertEquals(GodotSceneInventoryBuilder.SCENE_TYPE_LIMIT, scene.nodeTypes.size)
        assertEquals(26, report.scenes.nodeTypes.size)
        assertEquals(26, report.scenes.totalNodes)
        assertTrue(report.scenes.warnings.isEmpty())
    }

    @Test
    fun `scene scan cap warns and counts only parsed files`() {
        val projectDirectory = temporary.resolve("capped-files")
        writeFixtureProject(projectDirectory)
        for (name in listOf("a", "b", "c")) {
            val scenePath = projectDirectory.resolve("scenes/$name.tscn")
            Files.createDirectories(scenePath.parent)
            Files.writeString(
                scenePath,
                "[gd_scene format=3]\n[node name=\"Root\" type=\"Node3D\"]\n",
                Charsets.UTF_8,
            )
        }

        val report = GodotSceneInventoryBuilder.build(projectDirectory, maxScenes = 2)

        assertEquals(2, report.scanned)
        assertEquals(1, report.skipped)
        assertEquals(2, report.totalNodes)
        assertEquals(listOf("scenes/a.tscn", "scenes/b.tscn"), report.scenes.map { it.path })
        val warning = report.warnings.single()
        assertEquals(SceneWarningCodes.SCENE_LIMIT_REACHED, warning.code)
        assertNull(warning.file)
        assertTrue(warning.message.contains("first 2 of 3"))
    }

    private fun fixtureProject(name: String = "scenes-project"): Path {
        val directory = temporary.resolve(name)
        writeFixtureProject(directory)
        copySceneFixtures(
            directory,
            "simple.tscn",
            "nested.tscn",
            "instanced.tscn",
            "material.tscn",
            "malformed.tscn",
            "legacy3.tscn",
        )
        return directory
    }

    private fun buildReport(projectDirectory: Path): GodotMigrationReport {
        val project = parsedFixture()
        val conversion = GodotInputConverter.convert(project)
        return GodotMigrationReportBuilder.build(
            project = project,
            conversion = conversion,
            config = conversion.config,
            projectDirectory = projectDirectory,
        )
    }
}
