package org.oncraft.render.api

import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Paths
import java.util.Locale
import kotlin.math.ceil
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@Tag("performance")
class SerializationBenchmarkTest {
    @Test
    fun `serialize thirty ships and record the local latency budget`() {
        // Arrange
        val snapshot = snapshot()
        repeat(1_000) { RenderJson.encode(snapshot) }
        val durations = LongArray(1_000)
        var encoded = ""

        // Act
        repeat(durations.size) { iteration ->
            val started = System.nanoTime()
            encoded = RenderJson.encode(snapshot)
            durations[iteration] = System.nanoTime() - started
        }
        val sorted = durations.sortedArray()
        val median = (sorted[499] + sorted[500]) / 2.0
        val p95 = sorted[ceil(sorted.size * 0.95).toInt() - 1]
        val report = Paths.get("build/reports/render/serialization.txt")
        Files.createDirectories(report.parent)
        Files.writeString(
            report,
            buildString {
                appendLine("TC-PERF-001")
                appendLine("ships=30")
                appendLine("warmup=1000")
                appendLine("measured=1000")
                appendLine("medianMs=%.3f".format(Locale.ROOT, median / NANOS_PER_MS))
                appendLine("p95Ms=%.3f".format(Locale.ROOT, p95 / NANOS_PER_MS))
                appendLine("messageBytes=${encoded.toByteArray(Charsets.UTF_8).size}")
                appendLine("jdk=${System.getProperty("java.version")}")
                appendLine("os=${System.getProperty("os.name")} ${System.getProperty("os.version")}")
                appendLine(
                    "cpu=${System.getenv("PROCESSOR_IDENTIFIER") ?: System.getProperty("os.arch")}",
                )
            },
        )

        // Assert
        val restored = RenderJson.decodeServerMessage(encoded)
        assertIs<RenderSnapshot>(restored)
        assertEquals(snapshot, restored)
        assertEquals(30, restored.ships.size)
        assertTrue(Files.size(report) > 0)
        if (System.getProperty("oncraft.perf.assert").toBoolean()) {
            assertTrue(
                median <= 2.0 * NANOS_PER_MS,
                "Median serialization was %.3f ms; see %s".format(median / NANOS_PER_MS, report),
            )
        }
    }

    private fun snapshot() = RenderSnapshot(
        sequence = 120,
        tick = 3_600,
        systemId = "sol",
        worldPhase = RenderWorldPhase.RESOLVING,
        ships = List(30) { index ->
            RenderShip(
                id = "ship-$index",
                player = index == 0,
                position = RenderPoint(index * 13.5f, index * -7.25f),
                heading = index * 11.0,
                speed = 2.5,
                hullHp = 90,
                maxHullHp = 100,
                shieldHp = 40,
                maxShieldHp = 50,
                modelId = "scout_mk1",
                modules = listOf(
                    RenderModuleState(0, "laser_mk1", true, 100),
                    RenderModuleState(1, "shield_mk1", true, 90),
                ),
            )
        },
        bodies = listOf(
            RenderBody("earth", RenderBodyKind.PLANET, RenderPoint(300f, 400f), 50f, "rocky"),
            RenderBody("station", RenderBodyKind.STATION, RenderPoint(100f, 100f), 20f, "station"),
        ),
    )

    private companion object {
        const val NANOS_PER_MS = 1_000_000.0
    }
}
