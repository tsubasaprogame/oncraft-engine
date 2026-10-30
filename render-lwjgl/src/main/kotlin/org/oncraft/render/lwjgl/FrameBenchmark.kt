package org.oncraft.render.lwjgl

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Locale
import kotlin.math.ceil

/** Render-thread frame interval recorder, enabled only for an explicit local benchmark. */
class FrameBenchmark(
    private val reportPath: Path = Paths.get("build/reports/render/frame.txt"),
    private val durationNanos: Long = 60_000_000_000L,
) {
    private val frameTimes = mutableListOf<Long>()
    private var firstFrameAt: Long? = null
    private var previousFrameAt = 0L
    private var written = false
    val isComplete: Boolean
        get() = written

    fun record(nowNanos: Long, ships: Int, bodies: Int) {
        if (written) return
        val first = firstFrameAt
        if (first == null) {
            firstFrameAt = nowNanos
            previousFrameAt = nowNanos
            return
        }
        frameTimes += nowNanos - previousFrameAt
        previousFrameAt = nowNanos
        val elapsed = nowNanos - first
        if (elapsed < durationNanos) return
        writeReport(elapsed, ships, bodies)
    }

    private fun writeReport(elapsedNanos: Long, ships: Int, bodies: Int) {
        val sorted = frameTimes.sorted()
        val p95 = sorted[ceil(sorted.size * 0.95).toInt() - 1]
        val averageFps = frameTimes.size * 1_000_000_000.0 / elapsedNanos
        Files.createDirectories(reportPath.parent)
        Files.writeString(
            reportPath,
            buildString {
                appendLine("TC-PERF-002")
                appendLine("averageFps=${format(averageFps)}")
                appendLine("p95FrameMs=${format(p95 / 1_000_000.0)}")
                appendLine("frames=${frameTimes.size}")
                appendLine("ships=$ships")
                appendLine("bodies=$bodies")
                appendLine("durationMs=${format(elapsedNanos / 1_000_000.0)}")
                appendLine("jdk=${System.getProperty("java.version")}")
                appendLine("os=${System.getProperty("os.name")} ${System.getProperty("os.version")}")
            },
        )
        written = true
    }

    private fun format(value: Double): String = String.format(Locale.ROOT, "%.3f", value)
}
