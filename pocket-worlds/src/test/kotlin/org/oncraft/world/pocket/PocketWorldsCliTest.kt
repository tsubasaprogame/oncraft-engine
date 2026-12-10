package org.oncraft.world.pocket

import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.oncraft.world.db.WorldDatabase

class PocketWorldsCliTest {

    @Test
    fun `smoke run reopens the database and prints deterministic checksums`() {
        val path = TestDirs.databasePath("cli-smoke")

        val first = runCli(
            "--world", "smoke",
            "--ticks", "12",
            "--db", path.toString(),
            "--smoke",
        )
        assertEquals(0, first.exitCode, first.error)
        assertTrue(first.output.contains("restored=exact"))
        assertTrue(first.output.contains("smoke=ok"))
        assertTrue(first.output.contains("snapshot-sha256="))
        assertTrue(first.output.contains("cell-sha256="))
        assertTrue(first.output.contains("command-sha256="))
        assertTrue(first.output.contains("world-sha256="))
        assertTrue(first.output.contains("snapshot-ticks=0,6,12"))
        assertTrue(first.output.contains("entities=5"))
        assertTrue(first.output.contains("slots=6"))
        assertTrue(first.output.contains("cells=3"))
        assertTrue(first.output.contains("commands=6"))
        assertTrue(Files.exists(path))

        val second = runCli(
            "--world", "smoke",
            "--ticks", "12",
            "--db", path.toString(),
            "--smoke",
        )
        assertEquals(0, second.exitCode, second.error)
        assertEquals(first.output, second.output)
    }

    @Test
    fun `zero ticks still creates a world with one snapshot`() {
        val path = TestDirs.databasePath("cli-zero")

        val result = runCli("--world", "zero", "--ticks", "0", "--db", path.toString())

        assertEquals(0, result.exitCode, result.error)
        assertTrue(result.output.contains("snapshot-ticks=0"))
        assertTrue(result.output.contains("commands=2"))
        WorldDatabase.open(path).use { database ->
            assertEquals(listOf(0L), database.listSnapshots("zero").map { it.tick })
        }
    }

    @Test
    fun `invalid arguments fail without creating a database`() {
        val path = TestDirs.databasePath("cli-invalid")

        val result = runCli("--world", "alpha", "--ticks", "-1", "--db", path.toString())

        assertEquals(2, result.exitCode)
        assertTrue(result.error.contains("non-negative"))
        assertTrue(!Files.exists(path))
    }

    private fun runCli(vararg args: String): CliResult {
        val output = ByteArrayOutputStream()
        val error = ByteArrayOutputStream()
        val code = PocketWorldsCli.run(
            args = arrayOf(*args),
            out = PrintStream(output, true, Charsets.UTF_8),
            err = PrintStream(error, true, Charsets.UTF_8),
        )
        return CliResult(
            exitCode = code,
            output = output.toString(Charsets.UTF_8),
            error = error.toString(Charsets.UTF_8),
        )
    }

    private data class CliResult(
        val exitCode: Int,
        val output: String,
        val error: String,
    )
}
