package org.oncraft.forza.telemetry

import java.nio.file.Files
import java.nio.file.Path

/** A frame plus the monotonic session time used by derivative-based estimators. */
data class ForzaSessionFrame(
    val frame: ForzaFrame,
    val timeMs: Double,
    val sourceIndex: Int,
) {
    val timeSeconds: Double
        get() = timeMs / 1_000.0
}

/** Consecutive frames carrying the same lap number. */
data class ForzaLap(
    val number: Int,
    val timedFrames: List<ForzaSessionFrame>,
) {
    val frames: List<ForzaFrame>
        get() = timedFrames.map { it.frame }

    val durationSeconds: Double
        get() = if (timedFrames.size < 2) {
            0.0
        } else {
            (timedFrames.last().timeMs - timedFrames.first().timeMs) / 1_000.0
        }
}

/**
 * A sorted recording with warmup frames removed from the analysable view.
 *
 * `frames` contains every valid frame from the file, sorted by effective timestamp. Each frame's
 * time is `ts_ms`, else `t * 1000`, else a synthetic 60 Hz index. Warmup filtering drops frames
 * before the first timestamp plus `warmupMillis`; the estimator only sees
 * [analysableTimedFrames]. Laps are grouped by the recorded `lap` value (0 when absent).
 */
data class ForzaSession(
    val sourceName: String,
    val frames: List<ForzaFrame>,
    val timedFrames: List<ForzaSessionFrame>,
    val analysableTimedFrames: List<ForzaSessionFrame>,
    val laps: List<ForzaLap>,
    val analysableLaps: List<ForzaLap>,
    val droppedWarmupFrames: Int,
    val outOfOrderFrames: Int,
    val durationSeconds: Double,
) {
    val analysedFrameCount: Int
        get() = analysableTimedFrames.size

    val game: String?
        get() = frames.firstNotNullOfOrNull { it.game }

    /**
     * A moving frame is the best source for car identity: idle/menu frames often report ordinal 0
     * and class 0 while the active session still carries the real car metadata.
     */
    private val representative: ForzaFrame?
        get() = frames.firstOrNull { (it.speedMs ?: 0.0) > 1.0 && it.ordinal != null }
            ?: frames.firstOrNull { (it.speedMs ?: 0.0) > 1.0 }
            ?: frames.firstOrNull()

    val carClass: Int?
        get() = representative?.carClass
            ?: frames.firstNotNullOfOrNull { it.carClass }

    val performanceIndex: Int?
        get() = representative?.performanceIndex
            ?: frames.firstNotNullOfOrNull { it.performanceIndex }

    val carOrdinal: Int?
        get() = representative?.ordinal
            ?: frames.firstNotNullOfOrNull { it.ordinal }

    val drivetrain: Int?
        get() = representative?.drivetrain
            ?: frames.firstNotNullOfOrNull { it.drivetrain }
}

/** JSONL reader for the coach format. Also has an in-memory entry point for tests. */
object ForzaSessionReader {
    const val DEFAULT_WARMUP_MS: Long = 2_000L

    fun read(
        path: Path,
        warmupMillis: Long = DEFAULT_WARMUP_MS,
    ): ForzaSession {
        if (!Files.isRegularFile(path)) {
            throw ForzaTelemetryException("session file does not exist: $path")
        }
        val frames = ArrayList<ForzaFrame>()
        try {
            Files.newBufferedReader(path).use { reader ->
                var lineNumber = 0
                while (true) {
                    val line = reader.readLine() ?: break
                    lineNumber++
                    val trimmed = line.trim()
                    if (trimmed.isEmpty()) continue
                    try {
                        frames += ForzaFrameParser.parse(trimmed)
                    } catch (error: ForzaTelemetryException) {
                        throw ForzaTelemetryException(
                            "session line $lineNumber: ${error.message}",
                            error,
                        )
                    }
                }
            }
        } catch (error: ForzaTelemetryException) {
            throw error
        } catch (error: Exception) {
            throw ForzaTelemetryException("cannot read session $path: ${error.message}", error)
        }
        return fromFrames(frames, sourceName = path.fileName?.toString() ?: path.toString(), warmupMillis)
    }

    fun readLines(
        lines: Iterable<String>,
        sourceName: String = "<memory>",
        warmupMillis: Long = 0L,
    ): ForzaSession {
        val frames = lines.mapIndexedNotNull { index, line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                null
            } else {
                try {
                    ForzaFrameParser.parse(trimmed)
                } catch (error: ForzaTelemetryException) {
                    throw ForzaTelemetryException("session line ${index + 1}: ${error.message}", error)
                }
            }
        }
        return fromFrames(frames, sourceName, warmupMillis)
    }

    fun fromFrames(
        frames: List<ForzaFrame>,
        sourceName: String = "<memory>",
        warmupMillis: Long = 0L,
    ): ForzaSession {
        require(warmupMillis >= 0L) { "warmupMillis must be non-negative" }
        if (frames.isEmpty()) {
            return ForzaSession(
                sourceName = sourceName,
                frames = emptyList(),
                timedFrames = emptyList(),
                analysableTimedFrames = emptyList(),
                laps = emptyList(),
                analysableLaps = emptyList(),
                droppedWarmupFrames = 0,
                outOfOrderFrames = 0,
                durationSeconds = 0.0,
            )
        }

        val original = frames.mapIndexed { index, frame ->
            ForzaSessionFrame(frame, frame.effectiveTimeMs(index), index)
        }
        val sorted = original.sortedWith(compareBy({ it.timeMs }, { it.sourceIndex }))
        val outOfOrder = original.indices.count { original[it].sourceIndex != sorted[it].sourceIndex }

        val startMs = sorted.first().timeMs
        val cutoff = startMs + warmupMillis.toDouble()
        val analysable = sorted.filter { it.timeMs >= cutoff }

        return ForzaSession(
            sourceName = sourceName,
            frames = sorted.map { it.frame },
            timedFrames = sorted,
            analysableTimedFrames = analysable,
            laps = splitLaps(sorted),
            analysableLaps = splitLaps(analysable),
            droppedWarmupFrames = sorted.size - analysable.size,
            outOfOrderFrames = outOfOrder,
            durationSeconds = (sorted.last().timeMs - sorted.first().timeMs) / 1_000.0,
        )
    }

    private fun splitLaps(frames: List<ForzaSessionFrame>): List<ForzaLap> {
        val grouped = LinkedHashMap<Int, MutableList<ForzaSessionFrame>>()
        for (frame in frames) {
            val lap = frame.frame.lap ?: 0
            grouped.getOrPut(lap) { ArrayList() } += frame
        }
        return grouped.entries
            .sortedBy { it.key }
            .map { (number, lapFrames) -> ForzaLap(number, lapFrames) }
    }
}
