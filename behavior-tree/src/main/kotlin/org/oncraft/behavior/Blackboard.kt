package org.oncraft.behavior

import java.util.Collections
import java.util.TreeMap

/**
 * Typed, agent-local state shared by the nodes of one behavior tree.
 *
 * Values are addressed by [BlackboardKey]. Reads and writes are checked against the key type at
 * runtime, so a value stored under `BlackboardKey<Int>` cannot be read through an unrelated forged
 * key. Access is deterministic: [keys] and [toText] iterate in ascending key-name order, never in
 * hash order.
 *
 * A blackboard is plain mutable state. It is **not** thread-safe and must be driven by one thread
 * (the game/agent tick). It is runtime state, not part of the immutable tree definition, and it is
 * never serialized by this module.
 */
class Blackboard {
    private data class Entry(
        val key: BlackboardKey<*>,
        val value: Any,
    )

    private val entries = TreeMap<String, Entry>()

    /** Number of stored values. */
    val size: Int
        get() = entries.size

    val isEmpty: Boolean
        get() = entries.isEmpty()

    /** Stores [value] under [key] and returns the previous value, if any. */
    fun <T : Any> set(key: BlackboardKey<T>, value: T): T? {
        if (!key.type.isInstance(value)) {
            throw BehaviorException(
                BehaviorErrorCode.INVALID_BLACKBOARD_TYPE,
                "Blackboard key '${key.name}' cannot hold ${value::class.java.name}",
            )
        }
        val previous = entries.put(key.name, Entry(key, value))
        return previous?.let { read(key, it) }
    }

    /** Returns the value for [key], or `null` when absent. */
    fun <T : Any> get(key: BlackboardKey<T>): T? {
        val entry = entries[key.name] ?: return null
        return read(key, entry)
    }

    /**
     * Returns the value for [key].
     *
     * @throws BehaviorException with [BehaviorErrorCode.MISSING_BLACKBOARD_VALUE] when absent.
     */
    fun <T : Any> require(key: BlackboardKey<T>): T {
        val entry = entries[key.name]
            ?: throw BehaviorException(
                BehaviorErrorCode.MISSING_BLACKBOARD_VALUE,
                "Blackboard has no value for '${key.name}'",
            )
        return read(key, entry)
    }

    /** Returns the previous value for [key], or `null` when absent. */
    fun <T : Any> remove(key: BlackboardKey<T>): T? {
        val previous = entries.remove(key.name) ?: return null
        return read(key, previous)
    }

    fun <T : Any> contains(key: BlackboardKey<T>): Boolean = entries.containsKey(key.name)

    /** Immutable snapshot of all keys in stable ascending `name` order. */
    fun keys(): List<BlackboardKey<*>> =
        Collections.unmodifiableList(entries.values.map { it.key })

    /** Immutable snapshot of keys and values in stable ascending `name` order. */
    fun snapshot(): Map<String, Any> {
        val copy = LinkedHashMap<String, Any>(entries.size)
        for ((name, entry) in entries) {
            copy[name] = entry.value
        }
        return Collections.unmodifiableMap(copy)
    }

    fun clear() {
        entries.clear()
    }

    /**
     * Stable multi-line diagnostic dump. Ordering is by key name; values use their `toString()`.
     * Callers that store objects with identity-based `toString()` should provide their own view.
     */
    fun toText(): String {
        val builder = StringBuilder()
        builder.append("blackboard: ").append(entries.size)
        for ((name, entry) in entries) {
            builder.append('\n').append("  ").append(name).append(" = ").append(entry.value)
        }
        return builder.toString()
    }

    private fun <T : Any> read(key: BlackboardKey<T>, entry: Entry): T {
        if (!key.type.isInstance(entry.value)) {
            throw BehaviorException(
                BehaviorErrorCode.INVALID_BLACKBOARD_TYPE,
                "Blackboard key '${key.name}' points to ${entry.value::class.java.name}",
            )
        }
        @Suppress("UNCHECKED_CAST")
        return entry.value as T
    }
}
