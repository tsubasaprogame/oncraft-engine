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
    private val p95LimitNanos: Long = Long.MAX_VALUE,
    private val safetyGraceNanos: Long = 5_000_000_000L,
    private val safetyWindowNanos: Long = 1_000_000_000L,
    /**
     * Условия замера для JSON-компаньона.
     *
     * Текстовый отчёт остаётся как есть: его читает приёмка. JSON кладётся
     * рядом и нужен компаратору, который отвергает отчёт без метаданных.
     */
    private val meta: BenchmarkReportMeta = BenchmarkReportMeta(),
    /** Писать ли JSON-компаньон рядом с текстовым отчётом. */
    private val writeJson: Boolean = true,
) {
    private val frameTimes = mutableListOf<Long>()
    private val gpuTimes = mutableListOf<Long>()
    private val safetyFrameTimes = mutableListOf<Long>()
    private var firstFrameAt: Long? = null
    private var previousFrameAt = 0L
    private var safetyWindowStartedAt: Long? = null
    private var p95Breaches = 0
    private var written = false
    val isComplete: Boolean
        get() = written

    fun record(
        nowNanos: Long,
        ships: Int,
        bodies: Int,
        gpuTimesNanos: List<Long> = emptyList(),
        stats: RenderFrameStats = RenderFrameStats(),
    ) {
        if (written) return
        gpuTimes += gpuTimesNanos
        val first = firstFrameAt
        if (first == null) {
            firstFrameAt = nowNanos
            previousFrameAt = nowNanos
            return
        }
        val interval = nowNanos - previousFrameAt
        frameTimes += interval
        previousFrameAt = nowNanos
        val elapsed = nowNanos - first
        if (elapsed >= durationNanos) {
            writeReport(elapsed, ships, bodies, "DURATION", stats)
            return
        }
        if (p95LimitNanos == Long.MAX_VALUE || elapsed < safetyGraceNanos) return
        checkSafetyWindow(nowNanos, interval, elapsed, ships, bodies, stats)
    }

    private fun checkSafetyWindow(
        nowNanos: Long,
        interval: Long,
        elapsed: Long,
        ships: Int,
        bodies: Int,
        stats: RenderFrameStats,
    ) {
        val windowStartedAt = safetyWindowStartedAt ?: nowNanos.also { safetyWindowStartedAt = it }
        safetyFrameTimes += interval
        if (nowNanos - windowStartedAt < safetyWindowNanos) return
        p95Breaches = if (p95(safetyFrameTimes) > p95LimitNanos) p95Breaches + 1 else 0
        safetyFrameTimes.clear()
        safetyWindowStartedAt = nowNanos
        if (p95Breaches >= 2) writeReport(elapsed, ships, bodies, "P95_LIMIT", stats)
    }

    private fun writeReport(
        elapsedNanos: Long,
        ships: Int,
        bodies: Int,
        stopReason: String,
        stats: RenderFrameStats,
    ) {
        val averageFps = frameTimes.size * 1_000_000_000.0 / elapsedNanos
        Files.createDirectories(reportPath.parent)
        Files.writeString(
            reportPath,
            buildString {
                appendLine("TC-PERF-002")
                appendLine("stopReason=$stopReason")
                appendLine("averageFps=${format(averageFps)}")
                appendLine("p95FrameMs=${format(p95(frameTimes) / 1_000_000.0)}")
                appendLine("gpuSamples=${gpuTimes.size}")
                appendLine("averageGpuMs=${if (gpuTimes.isEmpty()) "n/a" else format(gpuTimes.average() / 1_000_000.0)}")
                appendLine("p95GpuMs=${if (gpuTimes.isEmpty()) "n/a" else format(p95(gpuTimes) / 1_000_000.0)}")
                appendLine("frames=${frameTimes.size}")
                appendLine("ships=$ships")
                appendLine("bodies=$bodies")
                appendLine("candidates=${stats.candidates}")
                appendLine("drawnInstances=${stats.drawnInstances}")
                appendLine("drawnTriangles=${stats.drawnTriangles}")
                appendLine("drawSubmissions=${stats.drawSubmissions}")
                appendLine("durationMs=${format(elapsedNanos / 1_000_000.0)}")
                appendLine("jdk=${System.getProperty("java.version")}")
                appendLine("os=${System.getProperty("os.name")} ${System.getProperty("os.version")}")
            },
        )
        if (writeJson) writeJsonReport(elapsedNanos, ships, bodies, stopReason, stats)
        written = true
    }

    /**
     * JSON-компаньон для машинного сравнения.
     *
     * Недоступные метрики остаются `null`: ноль в GPU-поле выглядел бы
     * как настоящий замер и испортил бы медиану при сравнении клиентов.
     */
    private fun writeJsonReport(
        elapsedNanos: Long,
        ships: Int,
        bodies: Int,
        stopReason: String,
        stats: RenderFrameStats,
    ) {
        val averageFps = frameTimes.size * 1_000_000_000.0 / elapsedNanos
        val p50Ms = frameTimes.takeIf { it.isNotEmpty() }?.let { percentile(it, 0.50) / 1_000_000.0 }
        val p95Ms = frameTimes.takeIf { it.isNotEmpty() }?.let { percentile(it, 0.95) / 1_000_000.0 }
        val p99Ms = frameTimes.takeIf { it.isNotEmpty() }?.let { percentile(it, 0.99) / 1_000_000.0 }
        BenchmarkJsonWriter.write(
            textReport = reportPath,
            meta = meta,
            stopReason = stopReason,
            durationMs = elapsedNanos / 1_000_000.0,
            frames = frameTimes.size,
            ships = ships,
            bodies = bodies,
            frameP50Ms = p50Ms,
            frameP95Ms = p95Ms,
            frameP99Ms = p99Ms,
            renderedAverageFps = averageFps,
            // Клиент не отделяет отрисовку от present: числа совпадают,
            // но поле заполнено честно, а не выдумано из другого источника.
            presentedAverageFps = averageFps,
            gpuSamples = gpuTimes.size,
            gpuP50Ms = gpuTimes.takeIf { it.isNotEmpty() }?.let { percentile(it, 0.50) / 1_000_000.0 },
            gpuP95Ms = gpuTimes.takeIf { it.isNotEmpty() }?.let { percentile(it, 0.95) / 1_000_000.0 },
            stats = stats,
        )
    }

    private fun p95(values: List<Long>): Long = percentile(values, 0.95)

    /**
     * Перцентиль по ближайшему рангу.
     *
     * Тот же метод, что в `tools/render_benchmark.py`: если два клиента
     * считают перцентиль по-разному, их числа несравнимы, и виноват будет
     * тот, кто считает, а не тот, кто медленнее.
     */
    private fun percentile(values: List<Long>, fraction: Double): Long {
        val sorted = values.sorted()
        return sorted[ceil(sorted.size * fraction).toInt().coerceAtLeast(1) - 1]
    }

    private fun format(value: Double): String = String.format(Locale.ROOT, "%.3f", value)
}
