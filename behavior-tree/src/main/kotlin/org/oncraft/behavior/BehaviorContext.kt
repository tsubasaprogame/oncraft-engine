package org.oncraft.behavior

/**
 * Per-tick view passed to every [BehaviorNode.tick].
 *
 * The context carries the agent-local [blackboard], the explicit [tick] number owned by
 * [BehaviorTree] (first tick is `1`), and optional tracing. It also maintains a transient stack of
 * the nodes currently being ticked, which is what gives traces their root-to-node path.
 *
 * Create a context through [BehaviorTree.tick]; direct construction is intended for unit tests of
 * individual nodes and keeps `tick = 0` unless a number is supplied. No wall clock is read here.
 *
 * Thread-safety: a context is single-threaded and must not be shared between agents.
 */
class BehaviorContext internal constructor(
    val blackboard: Blackboard,
    val tick: Long,
    internal val trace: BehaviorTrace?,
) {
    constructor(
        blackboard: Blackboard = Blackboard(),
        tick: Long = 0L,
    ) : this(blackboard, tick, null)

    private val stack = ArrayList<BehaviorNode>()

    fun <T : Any> get(key: BlackboardKey<T>): T? = blackboard.get(key)

    fun <T : Any> set(key: BlackboardKey<T>, value: T): T? = blackboard.set(key, value)

    fun <T : Any> require(key: BlackboardKey<T>): T = blackboard.require(key)

    fun <T : Any> remove(key: BlackboardKey<T>): T? = blackboard.remove(key)

    fun <T : Any> contains(key: BlackboardKey<T>): Boolean = blackboard.contains(key)

    /** Current root-to-node id path, empty outside a tick. */
    fun currentPath(): List<String> = stack.map { it.id }

    internal fun enter(node: BehaviorNode) {
        stack.add(node)
    }

    internal fun exit(node: BehaviorNode) {
        val index = stack.lastIndex
        check(index >= 0 && stack[index] === node) {
            "Behavior node stack is unbalanced at '${node.id}'"
        }
        stack.removeAt(index)
    }

    internal fun record(node: BehaviorNode, status: BehaviorStatus) {
        trace?.record(tick, node.id, status, stack.map { it.id })
    }
}
