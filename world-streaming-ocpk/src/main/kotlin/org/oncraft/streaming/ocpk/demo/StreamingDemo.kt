package org.oncraft.streaming.ocpk.demo

import org.oncraft.asset.pipeline.Sha256
import org.oncraft.streaming.LoadingCell
import org.oncraft.streaming.ResidentCell
import org.oncraft.streaming.StreamingConfig
import org.oncraft.streaming.StreamingEvent
import org.oncraft.streaming.StreamingStats
import org.oncraft.streaming.Vec2
import org.oncraft.streaming.WorldStreamer
import org.oncraft.streaming.ocpk.OcpkCellPackWriter
import org.oncraft.streaming.ocpk.OcpkCellSource
import org.oncraft.streaming.ocpk.OcpkCellSourceConfig
import org.oncraft.streaming.ocpk.OcpkCellSourceStats
import java.nio.file.Files
import java.nio.file.Path
import java.util.TreeMap

/** CLI/demo options. `cells` is an odd grid side length centred on cell `(0, 0)`. */
data class StreamingDemoOptions(
    val ticks: Int = 60,
    val pack: Path = Path.of("build", "world-streaming-ocpk", "demo-cells.ocpk"),
    val cells: Int = 9,
) {
    init {
        require(ticks >= 1) { "ticks must be at least 1: $ticks" }
        require(cells >= 1) { "cells must be at least 1: $cells" }
        require(cells % 2 == 1) { "cells must be odd: $cells" }
    }
}

/** Stable result of one deterministic streaming run. */
data class StreamingDemoReport(
    val options: StreamingDemoOptions,
    val packBytes: Int,
    val packSha256: String,
    val residents: List<ResidentCell>,
    val loading: List<LoadingCell>,
    val events: List<StreamingEvent>,
    val eventCounts: Map<String, Int>,
    val eventChecksum: String,
    val residentChecksum: String,
    val stats: StreamingStats,
    val sourceStats: OcpkCellSourceStats,
    val tickSamples: List<String>,
)

/**
 * Deterministic headless demo for the OCPK-backed [org.oncraft.streaming.CellSource].
 *
 * Generates a [CellPackFixture] pack, drives [WorldStreamer] along a fixed line for `ticks`, pumps
 * [OcpkCellSource] once per tick and returns/prints stable residents, events and counters. This is a
 * content-streaming demo: it does not upload anything to a GPU or touch the renderer.
 */
object StreamingDemo {

    private const val CELL_SIZE_METERS = 64.0
    private const val RETAIN_RADIUS_CELLS = 2

    val CONFIG: StreamingConfig = StreamingConfig(
        cellSizeMeters = CELL_SIZE_METERS,
        loadRadiusCells = 1,
        retainRadiusCells = RETAIN_RADIUS_CELLS,
        maxLoadsPerTick = 4,
        maxUnloadsPerTick = 4,
        maxResidentCells = 64,
        lodDistanceBands = listOf(0, 1),
        hysteresisCells = 0,
        predictionTicks = 0,
        retryLimit = 0,
    )

    fun run(options: StreamingDemoOptions): StreamingDemoReport {
        val writer = OcpkCellPackWriter(CellPackFixture.gridEntries(options.cells))
        writer.write(options.pack)
        val packBytes = Files.readAllBytes(options.pack)

        val events = ArrayList<StreamingEvent>()
        val samples = ArrayList<String>()
        var lastSequence = 0L

        OcpkCellSource.open(
            options.pack,
            OcpkCellSourceConfig(loadBudget = 8),
        ).use { source ->
            val streamer = WorldStreamer(CONFIG, source)
            val gridRadius = options.cells / 2
            for (tick in 0 until options.ticks) {
                val cellX = cameraCellForTick(tick, options.ticks, gridRadius)
                val position = Vec2(cellX.toDouble() * CELL_SIZE_METERS, 0.0)
                streamer.update(position, Vec2.ZERO, tick.toLong())

                val drained = streamer.drainEvents()
                lastSequence = checkOrdering(streamer, drained, lastSequence)
                events += drained

                val loads = drained.count { it is StreamingEvent.LoadRequested }
                val completed = drained.count { it is StreamingEvent.LoadCompleted }
                val unloaded = drained.count { it is StreamingEvent.Unloaded }
                if (tick == 0 || tick == options.ticks - 1 ||
                    loads + completed + unloaded > 0
                ) {
                    samples += "tick=$tick camera=($cellX,0) resident=${streamer.residentCells().size} " +
                        "visible=${streamer.visibleCells().size} loading=${streamer.loadingCells().size} " +
                        "loads=$loads completed=$completed unloads=$unloaded"
                }
            }

            val residents = streamer.residentCells()
            val loading = streamer.loadingCells()
            val stats = streamer.stats()
            val sourceStats = source.stats()
            val eventCounts = TreeMap<String, Int>()
            for (event in events) {
                val name = event::class.simpleName ?: "Unknown"
                eventCounts[name] = (eventCounts[name] ?: 0) + 1
            }

            return StreamingDemoReport(
                options = options,
                packBytes = packBytes.size,
                packSha256 = Sha256.hash(packBytes),
                residents = residents,
                loading = loading,
                events = events,
                eventCounts = eventCounts,
                eventChecksum = Sha256.hash(events.joinToString("\n") { it.toString() }),
                residentChecksum = Sha256.hash(
                    residents.joinToString("\n") { "${it.coord.x}/${it.coord.z}/lod${it.lod}" },
                ),
                stats = stats,
                sourceStats = sourceStats,
                tickSamples = samples,
            )
        }
    }

    fun format(report: StreamingDemoReport): String = buildString {
        append("world-streaming-ocpk: pack=").append(report.options.pack)
        append(" bytes=").append(report.packBytes)
        append(" sha256=").append(report.packSha256).append('\n')
        append("world-streaming-ocpk: cells=").append(report.options.cells)
        append(" ticks=").append(report.options.ticks).append('\n')
        for (sample in report.tickSamples) {
            append("world-streaming-ocpk: sample ").append(sample).append('\n')
        }
        append("world-streaming-ocpk: events ")
        append(report.eventCounts.entries.joinToString(" ") { "${it.key}=${it.value}" })
        append('\n')
        append("world-streaming-ocpk: resident ")
        append(
            report.residents.joinToString(" ") {
                "(${it.coord.x},${it.coord.z})/lod${it.lod}"
            },
        )
        append('\n')
        append("world-streaming-ocpk: stats\n").append(report.stats.toText()).append('\n')
        append("world-streaming-ocpk: source ").append(report.sourceStats.toText()).append('\n')
        append("world-streaming-ocpk: eventChecksum=").append(report.eventChecksum).append('\n')
        append("world-streaming-ocpk: residentChecksum=").append(report.residentChecksum).append('\n')
        append("world-streaming-ocpk: ok")
    }

    private fun cameraCellForTick(tick: Int, ticks: Int, gridRadius: Int): Long {
        val travel = maxOf(0, gridRadius - RETAIN_RADIUS_CELLS)
        if (travel == 0) return 0L
        val span = travel.toLong() * 2L
        // Hold the destination for the final two ticks so the last issued loads can complete.
        val movingTicks = maxOf(1, ticks - 2)
        val movementTick = minOf(tick, movingTicks - 1)
        val denominator = maxOf(1, movingTicks - 1)
        return -travel.toLong() + (span * movementTick) / denominator
    }

    /**
     * Asserts the invariants the streamer promises for deterministic enumeration: residents and
     * in-flight cells are sorted by `CellCoord`, and event sequences strictly increase.
     */
    private fun checkOrdering(
        streamer: WorldStreamer,
        drained: List<StreamingEvent>,
        previousSequence: Long,
    ): Long {
        val residents = streamer.residentCells()
        check(residents.zipWithNext().all { (a, b) -> a.coord < b.coord }) {
            "resident cells are not sorted: $residents"
        }
        check(streamer.visibleCells().zipWithNext().all { (a, b) -> a.coord < b.coord }) {
            "visible cells are not sorted"
        }
        val loading = streamer.loadingCells()
        check(loading.zipWithNext().all { (a, b) -> a.coord < b.coord }) {
            "loading cells are not sorted: $loading"
        }

        var sequence = previousSequence
        for (event in drained) {
            check(event.sequence > sequence) {
                "event sequence is not strictly increasing: ${event.sequence} after $sequence"
            }
            sequence = event.sequence
        }
        return sequence
    }
}
