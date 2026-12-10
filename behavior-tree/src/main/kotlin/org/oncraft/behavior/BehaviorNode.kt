package org.oncraft.behavior

import java.util.Collections

/**
 * A single node of a behavior tree.
 *
 * `tick` is synchronous and returns exactly one [BehaviorStatus]. A node may keep runtime state
 * (for example "my child is running") between ticks, but the tree's *structure* is immutable:
 * children are copied at construction time and are never replaced.
 *
 * [id] must be non-blank and stable for the lifetime of the node. It is used by diagnostics and
 * [BehaviorTrace]; ids should be unique within one tree so traces are unambiguous. [description]
 * is a free-form human label and defaults to [id].
 *
 * [reset] clears runtime state recursively. The built-in nodes implement deterministic
 * propagation: a composite resets every child, a decorator resets its child. Custom nodes that hold
 * state must override it.
 *
 * Thread-safety: nodes are **not** thread-safe. One tree (and therefore its nodes) is driven by one
 * thread, the agent/game tick. There is no global mutable state.
 */
interface BehaviorNode {
    val id: String

    /** Human-readable label; defaults to [id]. */
    val description: String
        get() = id

    fun tick(context: BehaviorContext): BehaviorStatus

    /** Clears runtime state so the node behaves as if it had never been ticked. */
    fun reset() {}
}

/**
 * Base class for the built-in nodes.
 *
 * It validates [id], maintains the context node stack for diagnostics, and records every result in
 * [BehaviorContext.trace] when tracing is enabled. Custom nodes may implement [BehaviorNode]
 * directly; those nodes are still ticked, but their per-node status is not recorded automatically.
 */
abstract class BaseNode(
    final override val id: String,
    description: String = "",
) : BehaviorNode {
    final override val description: String = description.ifEmpty { id }

    init {
        if (id.isBlank()) {
            throw BehaviorException(BehaviorErrorCode.INVALID_NODE, "Behavior node id must not be blank")
        }
    }

    final override fun tick(context: BehaviorContext): BehaviorStatus {
        context.enter(this)
        try {
            val status = doTick(context)
            context.record(this, status)
            return status
        } finally {
            context.exit(this)
        }
    }

    protected abstract fun doTick(context: BehaviorContext): BehaviorStatus
}

/** Shared validation and child storage for [Sequence], [Selector] and [Parallel]. */
abstract class CompositeNode(
    id: String,
    description: String,
    children: List<BehaviorNode>,
) : BaseNode(id, description) {
    val children: List<BehaviorNode> = Collections.unmodifiableList(children.toList())

    init {
        if (this.children.isEmpty()) {
            throw BehaviorException(
                BehaviorErrorCode.INVALID_NODE,
                "Composite node '$id' must have at least one child",
            )
        }
    }
}

/** Shared child handling for decorators. */
abstract class DecoratorNode(
    id: String,
    description: String,
    val child: BehaviorNode,
) : BaseNode(id, description) {
    override fun reset() {
        child.reset()
    }
}
