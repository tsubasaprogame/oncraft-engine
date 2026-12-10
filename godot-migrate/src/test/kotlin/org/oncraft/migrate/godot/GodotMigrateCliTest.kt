package org.oncraft.migrate.godot

import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.input.InputMapConfig
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GodotMigrateCliTest {

    @TempDir
    lateinit var temporary: Path

    @Test
    fun `help and usage exit codes are stable`() {
        val help = runCli("--help")
        assertEquals(0, help.exitCode)
        assertTrue(help.stdout.contains("--scenes"))
        assertTrue(help.stdout.contains("--no-scenes"))
        assertEquals(2, runCli().exitCode)
        assertEquals(2, runCli("--unknown", "x").exitCode)
        assertEquals(2, runCli("--project", temporary.toString()).exitCode)
        assertEquals(
            2,
            runCli(
                "--project", temporary.toString(),
                "--out", temporary.resolve("out.json").toString(),
                "--default-context", " ",
            ).exitCode,
        )
        assertEquals(
            2,
            runCli(
                "--project", temporary.toString(),
                "--out", temporary.resolve("out.json").toString(),
                "--scenes",
                "--no-scenes",
            ).exitCode,
        )
    }

    @Test
    fun `scene inventory is on by default and --no-scenes disables it`() {
        val projectDirectory = temporary.resolve("scenes-project")
        writeFixtureProject(projectDirectory)
        copySceneFixtures(projectDirectory, "simple.tscn", "instanced.tscn")

        val report = temporary.resolve("out/scenes.json")
        val first = runCli(
            "--project", projectDirectory.toString(),
            "--out", temporary.resolve("out/input-map.json").toString(),
            "--report", report.toString(),
        )
        assertEquals(0, first.exitCode, first.stderr)
        assertTrue(first.stdout.contains("2 scenes"))
        val tree = ObjectMapper().readTree(Files.readString(report, Charsets.UTF_8))
        assertEquals(2, tree["scenes"]["scanned"].asInt())
        assertEquals(7, tree["scenes"]["totalNodes"].asInt())
        assertEquals(2, tree["scenes"]["instancedScenes"].asInt())
        assertEquals(3, tree["scenes"]["assets"]["byType"].size())

        val disabledReport = temporary.resolve("out/scenes-disabled.json")
        val second = runCli(
            "--project", projectDirectory.toString(),
            "--out", temporary.resolve("out/input-map-2.json").toString(),
            "--report", disabledReport.toString(),
            "--no-scenes",
        )
        assertEquals(0, second.exitCode, second.stderr)
        assertTrue(second.stdout.contains("0 scenes"))
        val disabled = ObjectMapper().readTree(Files.readString(disabledReport, Charsets.UTF_8))
        assertFalse(disabled["scenes"]["enabled"].asBoolean())
        assertEquals(0, disabled["scenes"]["scanned"].asInt())
    }

    @Test
    fun `invalid project paths return IO exit code`() {
        val missing = runCli(
            "--project",
            temporary.resolve("missing").toString(),
            "--out",
            temporary.resolve("out.json").toString(),
        )
        assertEquals(4, missing.exitCode)
        assertTrue(missing.stderr.contains("not a directory"))

        val empty = temporary.resolve("empty")
        Files.createDirectories(empty)
        val noProject = runCli(
            "--project",
            empty.toString(),
            "--out",
            temporary.resolve("out.json").toString(),
        )
        assertEquals(4, noProject.exitCode)
        assertTrue(noProject.stderr.contains("project.godot not found"))
    }

    @Test
    fun `writes input map and markdown report atomically`() {
        val projectDirectory = temporary.resolve("project")
        writeFixtureProject(projectDirectory)
        val output = temporary.resolve("out/input-map.json")
        val report = temporary.resolve("out/report.md")

        val first = runCli(
            "--project", projectDirectory.toString(),
            "--out", output.toString(),
            "--report", report.toString(),
        )
        assertEquals(0, first.exitCode, first.stderr)
        assertTrue(first.stdout.contains("16 actions"))
        assertTrue(first.stdout.contains("input map ->"))
        assertTrue(Files.isRegularFile(output))
        assertTrue(Files.isRegularFile(report))
        assertFalse(Files.exists(output.resolveSibling("input-map.json.tmp")))
        assertFalse(Files.exists(report.resolveSibling("report.md.tmp")))

        val config = InputMapConfig.fromJson(Files.readString(output, Charsets.UTF_8))
        assertEquals(16, config.actions.size)
        assertEquals(18, config.actions.sumOf { it.bindings.size })
        config.toInputMap()
        assertTrue(Files.readString(report, Charsets.UTF_8).contains("## Next steps"))

        val firstBytes = Files.readAllBytes(output)
        val second = runCli(
            "--project", projectDirectory.toString(),
            "--out", output.toString(),
            "--report", report.toString(),
        )
        assertEquals(0, second.exitCode, second.stderr)
        assertTrue(firstBytes.contentEquals(Files.readAllBytes(output)))
        assertFalse(Files.exists(output.resolveSibling("input-map.json.tmp")))
    }

    @Test
    fun `dry run validates without writing files`() {
        val projectDirectory = temporary.resolve("project")
        writeFixtureProject(projectDirectory)
        val output = temporary.resolve("out/input-map.json")
        val report = temporary.resolve("out/report.json")

        val result = runCli(
            "--project", projectDirectory.toString(),
            "--out", output.toString(),
            "--report", report.toString(),
            "--dry-run",
        )

        assertEquals(0, result.exitCode, result.stderr)
        assertTrue(result.stdout.contains("dry run; no files written"))
        assertFalse(Files.exists(output))
        assertFalse(Files.exists(report))
    }

    @Test
    fun `merge default adds actions from the repository map`() {
        val projectDirectory = temporary.resolve("project")
        writeFixtureProject(projectDirectory)
        val output = temporary.resolve("merged.json")

        val result = runCli(
            "--project", projectDirectory.toString(),
            "--out", output.toString(),
            "--merge-default",
        )

        assertEquals(0, result.exitCode, result.stderr)
        val config = InputMapConfig.fromJson(Files.readString(output, Charsets.UTF_8))
        assertEquals(26, config.actions.size)
        assertTrue(config.actions.any { it.id == "move_forward" })
        assertTrue(config.actions.any { it.id == "jump" })
        config.toInputMap()
    }

    @Test
    fun `invalid default map is a parse failure`() {
        val projectDirectory = temporary.resolve("project")
        writeFixtureProject(projectDirectory)
        val badDefaults = temporary.resolve("bad-defaults.json")
        Files.writeString(badDefaults, "not json", Charsets.UTF_8)

        val result = runCli(
            "--project", projectDirectory.toString(),
            "--out", temporary.resolve("out.json").toString(),
            "--merge-default",
            "--defaults", badDefaults.toString(),
        )

        assertEquals(3, result.exitCode)
        assertTrue(result.stderr.contains("default input map"))
    }

    @Test
    fun `json report is machine readable and custom context is honoured`() {
        val projectDirectory = temporary.resolve("project")
        writeFixtureProject(projectDirectory)
        val output = temporary.resolve("ship-map.json")
        val report = temporary.resolve("report.json")

        val result = runCli(
            "--project", projectDirectory.toString(),
            "--out", output.toString(),
            "--report", report.toString(),
            "--default-context", "ship",
        )

        assertEquals(0, result.exitCode, result.stderr)
        val config = InputMapConfig.fromJson(Files.readString(output, Charsets.UTF_8))
        assertTrue(config.contexts.any { it.id == "ship" })
        assertTrue(
            config.actions.single { it.id == "move_left" }.bindings.all { it.context == "ship" },
        )
        assertTrue(
            config.actions.single { it.id == "ui_accept" }.bindings.all { it.context == "menu" },
        )
        val tree = ObjectMapper().readTree(Files.readString(report, Charsets.UTF_8))
        assertEquals(GodotMigrationReport.FORMAT, tree["format"].asText())
        assertEquals("ship", tree["input"]["contexts"][1].asText())
    }
}
