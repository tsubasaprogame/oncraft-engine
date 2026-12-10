package org.oncraft.streaming.ocpk.demo

import org.junit.jupiter.api.Test
import org.oncraft.streaming.ocpk.testDirectory
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StreamingDemoIntegrationTest {

    @Test
    fun `fixed path and budget produce identical residents events and stats`() {
        val pack = testDirectory("demo-determinism").resolve("cells.ocpk")
        val options = StreamingDemoOptions(ticks = 80, pack = pack, cells = 9)

        val first = StreamingDemo.run(options)
        val second = StreamingDemo.run(options)

        assertEquals(first.packSha256, second.packSha256)
        assertEquals(first.residents, second.residents)
        assertEquals(first.loading, second.loading)
        assertEquals(first.events, second.events)
        assertEquals(first.eventCounts, second.eventCounts)
        assertEquals(first.eventChecksum, second.eventChecksum)
        assertEquals(first.residentChecksum, second.residentChecksum)
        assertEquals(first.stats, second.stats)
        assertEquals(first.sourceStats, second.sourceStats)
        assertEquals(first.tickSamples, second.tickSamples)

        assertTrue(first.residents.isNotEmpty())
        assertTrue(first.stats.completed > 0L)
        assertEquals(0L, first.stats.failed)
        assertTrue(first.stats.unloaded > 0L, "the camera should leave cells behind: ${first.stats}")
        assertEquals(0L, first.sourceStats.failed)
        assertTrue(first.events.zipWithNext().all { (a, b) -> a.sequence < b.sequence })
        assertTrue(first.residents.zipWithNext().all { (a, b) -> a.coord < b.coord })
    }

    @Test
    fun `CLI prints a stable successful report and validates options`() {
        val directory = testDirectory("demo-cli")
        val pack = directory.resolve("cli-cells.ocpk")
        val output = java.io.ByteArrayOutputStream()
        val errors = java.io.ByteArrayOutputStream()

        val exit = StreamingDemoCli(
            out = java.io.PrintStream(output, true, Charsets.UTF_8),
            err = java.io.PrintStream(errors, true, Charsets.UTF_8),
        ).run(arrayOf("--ticks", "10", "--cells", "5", "--pack", pack.toString()))

        assertEquals(StreamingDemoCli.EXIT_OK, exit)
        val text = output.toString(Charsets.UTF_8)
        assertTrue(text.contains("world-streaming-ocpk: ok"), text)
        assertTrue(text.contains("eventChecksum="), text)

        val help = java.io.ByteArrayOutputStream()
        val helpExit = StreamingDemoCli(
            out = java.io.PrintStream(help, true, Charsets.UTF_8),
            err = java.io.PrintStream(java.io.ByteArrayOutputStream(), true, Charsets.UTF_8),
        ).run(arrayOf("--help"))
        assertEquals(StreamingDemoCli.EXIT_OK, helpExit)
        assertTrue(help.toString(Charsets.UTF_8).contains("usage:"))

        val usageOut = java.io.ByteArrayOutputStream()
        val usageErr = java.io.ByteArrayOutputStream()
        val usageExit = StreamingDemoCli(
            out = java.io.PrintStream(usageOut, true, Charsets.UTF_8),
            err = java.io.PrintStream(usageErr, true, Charsets.UTF_8),
        ).run(arrayOf("--cells", "4"))
        assertEquals(StreamingDemoCli.EXIT_USAGE, usageExit)
        assertTrue(usageErr.toString(Charsets.UTF_8).contains("cells must be odd"))
    }
}
