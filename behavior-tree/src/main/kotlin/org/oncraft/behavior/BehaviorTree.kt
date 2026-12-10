package org.oncraft.behavior

/**
 * Tickable owner of a tree root, one [Blackboard] and an explicit tick counter.
 *
 * The tree advances only when [tick] is called: the counter starts at `0`, the first tick is `1`,
 * and the same number is exposed to every node through [BehaviorContext.tick]. No wall clock or
 * random source is used. Calling [reset] resets the node runtime, clears the counter back to `0`
 * and clears diagnostics; it does not clear the blackboard, because the blackboard is game state
 * owned by the caller, not tree runtime.
 *
 * Structure is immutable after construction. Runtime state lives in the nodes and the blackboard,
 * so a tree instance is a per-agent runtime: do not tick the same instance for two agents at the
 * same time, and build a separate instance (or use [reset] between agents) when reusing a tree
 * definition. Everything is single-threaded.
 *
 * Tracing is opt-in with [tracing]. When enabled, [trace] keeps the newest [traceCapacity] node
 * results, the latest status per node and the running path.
 */
class BehaviorTree(
    val root: BehaviorNode,
    val blackboard: Blackboard = Blackboard(),
    tracing: Boolean = false,
    traceCapacity: Int = BehaviorTrace.DEFAULT_CAPACITY,
) {
    /** Diagnostic recorder, or `null` when tracing is disabled. */
    val trace: BehaviorTrace? = if (tracing) BehaviorTrace(traceCapacity) else null

    /** Number of completed [tick] calls; `0` before the first tick and after [reset]. */
    var tickCount: Long = 0L
        private set

    /** Status returned by the most recent [tick], or `null` before the first tick / after [reset]. */
    var lastStatus: BehaviorStatus? = null
        private set

    /** Advances the tree by exactly one tick and returns the root status. */
    fun tick(): BehaviorStatus {
        tickCount += 1
        val context = BehaviorContext(blackboard, tickCount, trace)
        val status = root.tick(context)
        lastStatus = status
        return status
    }

    /** Resets node runtime, tick counter and diagnostics. The blackboard is left untouched. */
    fun reset() {
        root.reset()
        tickCount = 0L
        lastStatus = null
        trace?.clear()
    }

    /** Stable diagnostic dump; includes [Trace][BehaviorTrace.toText] output when tracing. */
    fun toText(): String {
        val builder = StringBuilder()
        builder.append("behavior tree: ").append(root.id)
        builder.append("\ntick: ").append(tickCount)
        builder.append("\nlast: ").append(lastStatus ?: "-")
        builder.append('\n')
        val trace = trace
        if (trace == null) {
            builder.append("trace: disabled")
        } else {
            builder.append(trace.toText())
        }
        return builder.toString()
    }
}
