package org.oncraft.forza.telemetry

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ForzaTelemetryCliTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `session to preset writes deterministic schema v1 json`() {
        val sessionPath = tempDir.resolve("sessions/race.jsonl")
        ForzaCoachJson.write(TestSessions.acceleratingAndBrakingFrames(), sessionPath)
        val firstOut = tempDir.resolve("presets/car-a.json")
        val secondOut = tempDir.resolve("presets/car-b.json")

        val first = runCli("--session", sessionPath.toString(), "--out", firstOut.toString(), "--warmup-ms", "0")
        assertEquals(ForzaTelemetryCli.EXIT_OK, first.code, first.err)
        assertTrue(first.out.contains("power="), first.out)
        assertTrue(first.out.contains("gears=6"), first.out)

        val second = runCli("--session", sessionPath.toString(), "--out", secondOut.toString(), "--warmup-ms", "0")
        assertEquals(ForzaTelemetryCli.EXIT_OK, second.code, second.err)

        val firstText = Files.readString(firstOut)
        val secondText = Files.readString(secondOut)
        assertEquals(firstText, secondText)
        assertEquals(ForzaCarPreset.SCHEMA_VERSION, ForzaPresetJson.fromJson(firstText).schemaVersion)
    }

    @Test
    fun `usage and input errors return distinct exit codes`() {
        val noArgs = runCli()
        assertEquals(ForzaTelemetryCli.EXIT_USAGE, noArgs.code)

        val missing = runCli("--session", tempDir.resolve("missing.jsonl").toString(), "--out", "x.json")
        assertEquals(ForzaTelemetryCli.EXIT_INPUT, missing.code)

        val empty = tempDir.resolve("empty.jsonl")
        Files.writeString(empty, "")
        val noFrames = runCli("--session", empty.toString(), "--out", "x.json")
        assertEquals(ForzaTelemetryCli.EXIT_NO_FRAMES, noFrames.code)

        val both = runCli(
            "--session", empty.toString(),
            "--udp", "5300",
            "--out", "x.json",
        )
        assertEquals(ForzaTelemetryCli.EXIT_USAGE, both.code)
    }

    private fun runCli(vararg args: String): CliRun {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val code = ForzaTelemetryCli(PrintStream(out), PrintStream(err)).run(arrayOf(*args))
        return CliRun(code, out.toString(), err.toString())
    }

    private data class CliRun(val code: Int, val out: String, val err: String)
}
