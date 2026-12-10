package org.oncraft.behavior

import java.util.TreeMap
import kotlin.collections.ArrayDeque

/**
 * Append-only (bounded) diagnostic record of node results.
 *
 * Tracing is opt-in through [BehaviorTree]. Every built-in node records one [Entry] per tick:
 * the tick number, node id, returned status and the id path from the root to that node. The buffer
 * keeps the newest [capacity] entries; [lastStatuses] always reflects the newest result per node
 * even after older entries were evicted.
 *
 * Everything is deterministic: entries are in tick/visit order, `last` views are sorted by node id,
 * and [toText] contains no time, address or identity hash. Tracing is diagnostic only; it never
 * changes evaluation results.
 */
class BehaviorTrace(
    /** Maximum number of retained [Entry] records. Must be positive. */
    val capacity: Int = DEFAULT_CAPACITY,
) {
    data class Entry(
        val tick: Long,
        val nodeId: String,
        val status: BehaviorStatus,
        val path: List<String>,
    )

    private val buffer = ArrayDeque<Entry>()
    private val lastById = TreeMap<String, BehaviorStatus>()

    /** Total number of records ever accepted, including evicted ones. */
    var recorded: Long = 0L
        private set

    init {
        if (capacity <= 0) {
            throw BehaviorException(
                BehaviorErrorCode.INVALID_NODE,
                "BehaviorTrace capacity must be positive, got $capacity",
            )
        }
    }

    internal fun record(
        tick: Long,
        nodeId: String,
        status: BehaviorStatus,
        path: List<String>,
    ) {
        if (buffer.size == capacity) buffer.removeFirst()
        buffer.addLast(Entry(tick, nodeId, status, path.toList()))
        lastById[nodeId] = status
        recorded += 1
    }

    /** Retained entries in recording order. */
    fun entries(): List<Entry> = buffer.toList()

    /** Newest status per node, sorted by node id. */
    fun lastStatuses(): Map<String, BehaviorStatus> = TreeMap(lastById)

    fun lastStatus(nodeId: String): BehaviorStatus? = lastById[nodeId]

    /** Tick of the newest retained entry, or `null` when nothing was recorded. */
    fun lastTick(): Long? = buffer.lastOrNull()?.tick

    /** Number of retained entries. */
    val size: Int
        get() = buffer.size

    /**
     * Distinct maximal root-to-node paths that ended in [BehaviorStatus.RUNNING] during the newest
     * tick, sorted lexicographically. Ancestor paths are omitted when a deeper running path already
     * contains them, so a `Sequence -> ... -> leaf` chain produces one path ending at the leaf.
     * Several paths occur with [Parallel] running branches.
     */
    fun runningPaths(): List<List<String>> {
        val tick = lastTick() ?: return emptyList()
        val paths = buffer
            .asSequence()
            .filter { it.tick == tick && it.status == BehaviorStatus.RUNNING }
            .map { it.path }
            .distinct()
            .toList()
        return paths
            .filter { candidate ->
                paths.none { other ->
                    other.size > candidate.size &&
                        other.subList(0, candidate.size) == candidate
                }
            }
            .sortedBy { it.joinToString("/") }
    }

    /** First [runningPaths] entry in stable order, or `null` when nothing is running. */
    fun runningPath(): List<String>? = runningPaths().firstOrNull()

    fun clear() {
        buffer.clear()
        lastById.clear()
        recorded = 0L
    }

    /** Stable multi-line diagnostic dump suitable for tests and logs. */
    fun toText(): String {
        val builder = StringBuilder()
        builder.append("trace: recorded=").append(recorded)
        builder.append(" buffered=").append(buffer.size)
        builder.append(" lastTick=").append(lastTick() ?: "-")

        builder.append("\nlast:")
        if (lastById.isEmpty()) {
            builder.append(" -")
        } else {
            for ((nodeId, status) in lastById) {
                builder.append('\n').append("  ").append(nodeId).append('=').append(status)
            }
        }

        val path = runningPath()
        builder.append("\nrunningPath: ")
        builder.append(path?.joinToString(" > ") ?: "-")
        return builder.toString()
    }

    companion object {
        const val DEFAULT_CAPACITY: Int = 1024
    }
}
