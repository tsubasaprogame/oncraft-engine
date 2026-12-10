package org.oncraft.migrate.godot

import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GodotMigrationReportTest {

    @TempDir
    lateinit var temporary: Path

    @Test
    fun `report summarises project input sources and space rpg suggestions`() {
        val projectDirectory = temporary.resolve("project")
        writeFixtureProject(projectDirectory)
        for (file in listOf(
            "scenes/main.tscn",
            "scripts/player.gd",
            "resources/ship.tres",
            "icon.svg",
            "icon.svg.import",
            "models/ship.glb",
            "models/ship.gltf",
            "textures/hull.png",
            "audio/engine.ogg",
            ".godot/imported/cache.png",
        )) {
            val path = projectDirectory.resolve(file)
            Files.createDirectories(path.parent)
            Files.writeString(path, "fixture", Charsets.UTF_8)
        }

        val project = parsedFixture()
        val conversion = GodotInputConverter.convert(project)
        val report = GodotMigrationReportBuilder.build(
            project = project,
            conversion = conversion,
            config = conversion.config,
            projectDirectory = projectDirectory,
            outputPath = Path.of("out", "input-map.json"),
        )

        assertEquals("Orion Drift", report.project.name)
        assertEquals("4.x", report.project.engineVersion)
        assertEquals(5, report.project.configVersion)
        assertTrue(report.project.versionEvidence.contains("config_version=5"))
        assertEquals(16, report.input.actionCount)
        assertEquals(20, report.input.eventCount)
        assertEquals(18, report.input.bindingCount)
        assertEquals(2, report.input.skippedEventCount)
        assertEquals(listOf("menu", "gameplay"), report.input.contexts)
        assertEquals(3, report.warnings.size)
        assertEquals(9, report.sourceFiles.total)
        assertEquals(
            listOf(".gd", ".glb", ".gltf", ".import", ".ogg", ".png", ".svg", ".tres", ".tscn"),
            report.sourceFiles.byExtension.map { it.extension },
        )
        assertFalse(report.sourceFiles.files.any { it.contains(".godot/") })
        assertTrue(report.sourceFiles.files.contains("scenes/main.tscn"))

        val suggestions = report.spaceRpgSuggestions.associateBy { it.onCraftAction }
        assertEquals(listOf("fire", "shoot"), suggestions.getValue("fire_primary").godotActions)
        assertEquals(listOf("target"), suggestions.getValue("target").godotActions)
        assertEquals(listOf("dock"), suggestions.getValue("dock_land").godotActions)
        assertEquals(listOf("map"), suggestions.getValue("map").godotActions)
        assertEquals(listOf("pause"), suggestions.getValue("pause").godotActions)
        assertEquals(13, suggestions.size)
        assertEquals(7, report.mappingRecommendations.size)
        assertTrue(report.nextSteps.first().contains("out"))
    }

    @Test
    fun `json and markdown output are deterministic`() {
        val projectDirectory = temporary.resolve("project")
        writeFixtureProject(projectDirectory)
        val project = parsedFixture()
        val conversion = GodotInputConverter.convert(project)

        val first = GodotMigrationReportBuilder.build(
            project = project,
            conversion = conversion,
            config = conversion.config,
            projectDirectory = projectDirectory,
            outputPath = Path.of("out", "input-map.json"),
        )
        val second = GodotMigrationReportBuilder.build(
            project = project,
            conversion = conversion,
            config = conversion.config,
            projectDirectory = projectDirectory,
            outputPath = Path.of("out", "input-map.json"),
        )

        val firstJson = GodotMigrationReportBuilder.renderJson(first)
        assertEquals(firstJson, GodotMigrationReportBuilder.renderJson(first))
        assertEquals(firstJson, GodotMigrationReportBuilder.renderJson(second))
        val tree = ObjectMapper().readTree(firstJson)
        assertEquals(GodotMigrationReport.FORMAT, tree["format"].asText())
        assertEquals(GodotMigrationReport.VERSION, tree["version"].asInt())
        assertEquals(16, tree["input"]["actionCount"].asInt())
        assertEquals(13, tree["spaceRpgSuggestions"].size())

        val markdown = GodotMigrationReportBuilder.renderMarkdown(first)
        assertEquals(markdown, GodotMigrationReportBuilder.renderMarkdown(second))
        assertTrue(markdown.contains("# Godot → OnCraft migration report"))
        assertTrue(markdown.contains("## Space RPG action suggestions"))
        assertTrue(markdown.contains("| `thrust_forward` |"))
        assertTrue(markdown.contains("## Mapping recommendations"))
        assertTrue(markdown.contains("## Next steps"))
    }

    @Test
    fun `godot 3 report detects legacy engine`() {
        val projectDirectory = temporary.resolve("legacy")
        writeFixtureProject(projectDirectory, "project-godot3.godot")
        val project = parsedFixture("project-godot3.godot")
        val conversion = GodotInputConverter.convert(project)
        val report = GodotMigrationReportBuilder.build(
            project = project,
            conversion = conversion,
            config = conversion.config,
            projectDirectory = projectDirectory,
        )

        assertEquals("3.x", report.project.engineVersion)
        assertEquals(4, report.project.configVersion)
        assertTrue(report.project.versionEvidence.contains("config_version=4"))
        assertEquals(7, report.input.actionCount)
        assertEquals(2, report.warnings.size)
    }
}
