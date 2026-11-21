package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FrameBenchmarkTest {
    @TempDir
    lateinit var temporaryDirectory: Path

    @Test
    fun `writes average fps p95 and scene size after the measurement window`() {
        // Arrange
        val report = temporaryDirectory.resolve("frame.txt")
        val benchmark = FrameBenchmark(report, durationNanos = 500_000_000L)

        // Act
        repeat(61) { frame ->
            benchmark.record(frame * 10_000_000L, ships = 30, bodies = 4)
        }

        // Assert
        assertTrue(Files.exists(report))
        val text = Files.readString(report)
        assertTrue(text.contains("averageFps=100.000"), text)
        assertTrue(text.contains("p95FrameMs=10.000"), text)
        assertTrue(text.contains("ships=30"), text)
        assertTrue(text.contains("bodies=4"), text)
    }

    @Test
    fun `reports completion only after the measurement window`() {
        // Arrange
        val benchmark = FrameBenchmark(
            temporaryDirectory.resolve("frame.txt"),
            durationNanos = 500_000_000L,
        )

        // Act and Assert
        assertFalse(benchmark.isComplete)
        benchmark.record(0L, ships = 30, bodies = 4)
        assertFalse(benchmark.isComplete)
        benchmark.record(500_000_000L, ships = 30, bodies = 4)
        assertTrue(benchmark.isComplete)
    }

    @Test
    fun `does not write a partial report before the measurement window`() {
        // Arrange
        val report = temporaryDirectory.resolve("frame.txt")
        val benchmark = FrameBenchmark(report, durationNanos = 60_000_000_000L)

        // Act
        benchmark.record(0L, ships = 30, bodies = 4)
        benchmark.record(16_666_667L, ships = 30, bodies = 4)

        // Assert
        assertFalse(Files.exists(report))
    }

    @Test
    fun `sustained p95 breach stops benchmark before the full duration`() {
        // Arrange
        val report = temporaryDirectory.resolve("frame.txt")
        val benchmark = FrameBenchmark(
            report,
            durationNanos = 60_000_000_000L,
            p95LimitNanos = 10_000_000L,
            safetyGraceNanos = 0L,
            safetyWindowNanos = 500_000_000L,
        )

        // Act
        benchmark.record(0L, ships = 1000, bodies = 11)
        repeat(120) { frame ->
            benchmark.record((frame + 1) * 20_000_000L, ships = 1000, bodies = 11)
        }

        // Assert
        assertTrue(benchmark.isComplete)
        val text = Files.readString(report)
        assertTrue(text.contains("stopReason=P95_LIMIT"), text)
        assertTrue(text.contains("averageFps=50.000"), text)
    }

    @Test
    fun `single slow safety window does not stop benchmark`() {
        // Arrange
        val report = temporaryDirectory.resolve("frame.txt")
        val benchmark = FrameBenchmark(
            report,
            durationNanos = 3_000_000_000L,
            p95LimitNanos = 10_000_000L,
            safetyGraceNanos = 0L,
            safetyWindowNanos = 500_000_000L,
        )

        // Act
        benchmark.record(0L, ships = 1000, bodies = 11)
        var now = 0L
        repeat(25) {
            now += 20_000_000L
            benchmark.record(now, ships = 1000, bodies = 11)
        }
        while (!benchmark.isComplete) {
            now += 5_000_000L
            benchmark.record(now, ships = 1000, bodies = 11)
        }

        // Assert
        val text = Files.readString(report)
        assertTrue(text.contains("stopReason=DURATION"), text)
        assertTrue(now >= 3_000_000_000L)
    }

    @Test
    fun `writes measured draw counters`() {
        val report = temporaryDirectory.resolve("frame-stats.txt")
        val benchmark = FrameBenchmark(report, durationNanos = 500_000_000L)
        benchmark.record(0L, ships = 1000, bodies = 1000)
        benchmark.record(
            500_000_000L,
            ships = 1000,
            bodies = 1000,
            stats = RenderFrameStats(
                candidates = 2000,
                drawnInstances = 2000,
                drawnTriangles = 24000,
                drawSubmissions = 2,
            ),
        )

        val text = Files.readString(report)
        assertTrue(text.contains("candidates=2000"), text)
        assertTrue(text.contains("drawnInstances=2000"), text)
        assertTrue(text.contains("drawnTriangles=24000"), text)
        assertTrue(text.contains("drawSubmissions=2"), text)
    }

    @Test
    fun `writes gpu percentiles only from completed asynchronous samples`() {
        val report = temporaryDirectory.resolve("frame-gpu.txt")
        val benchmark = FrameBenchmark(report, durationNanos = 500_000_000L)
        repeat(61) { frame ->
            benchmark.record(
                frame * 10_000_000L,
                ships = 30,
                bodies = 4,
                gpuTimesNanos = if (frame == 50) listOf(2_000_000L, 4_000_000L) else emptyList(),
            )
        }
        val text = Files.readString(report)
        assertTrue(text.contains("gpuSamples=2"), text)
        assertTrue(text.contains("averageGpuMs=3.000"), text)
        assertTrue(text.contains("p95GpuMs=4.000"), text)
    }
}
