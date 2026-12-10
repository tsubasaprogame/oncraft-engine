package org.oncraft.pathfinding

/**
 * Deterministic binary min-heap over primitive arrays.
 *
 * Entries are ordered by, in order:
 * 1. `f` (primary priority), ascending;
 * 2. `g` (cost so far), ascending;
 * 3. insertion sequence, ascending;
 * 4. caller tie-break `tieA` (grid: `y`, hex: `r`), ascending;
 * 5. caller tie-break `tieB` (grid: `x`, hex: `q`), ascending.
 *
 * The insertion sequence is unique per search, so the order is total and no two entries can
 * compare equal. There is no hashing, wall clock or RNG involved; equal-cost searches therefore
 * expand nodes in exactly the same order on every machine.
 */
internal class SearchHeap(initialCapacity: Int = 16) {
    private var capacity: Int = initialCapacity
    private var f: DoubleArray = DoubleArray(initialCapacity)
    private var g: DoubleArray = DoubleArray(initialCapacity)
    private var sequence: LongArray = LongArray(initialCapacity)
    private var node: IntArray = IntArray(initialCapacity)
    private var tieA: IntArray = IntArray(initialCapacity)
    private var tieB: IntArray = IntArray(initialCapacity)

    var size: Int = 0
        private set

    /** Primary priority of the last popped entry. */
    var lastF: Double = 0.0
        private set

    /** Cost-so-far of the last popped entry. */
    var lastG: Double = 0.0
        private set

    init {
        require(initialCapacity > 0) { "initialCapacity must be positive, was $initialCapacity" }
    }

    fun isEmpty(): Boolean = size == 0

    fun push(
        fValue: Double,
        gValue: Double,
        insertionSequence: Long,
        nodeIndex: Int,
        tieFirst: Int,
        tieSecond: Int,
    ) {
        if (size == capacity) grow()
        val index = size
        f[index] = fValue
        g[index] = gValue
        sequence[index] = insertionSequence
        node[index] = nodeIndex
        tieA[index] = tieFirst
        tieB[index] = tieSecond
        size++
        siftUp(index)
    }

    /** Removes and returns the node index of the minimum entry. */
    fun pop(): Int {
        check(size > 0) { "cannot pop from an empty heap" }
        val result = node[0]
        lastF = f[0]
        lastG = g[0]
        size--
        if (size > 0) {
            move(size, 0)
            siftDown(0)
        }
        return result
    }

    private fun siftUp(start: Int) {
        var index = start
        while (index > 0) {
            val parent = (index - 1) / 2
            if (!less(index, parent)) break
            swap(index, parent)
            index = parent
        }
    }

    private fun siftDown(start: Int) {
        var index = start
        while (true) {
            val left = index * 2 + 1
            if (left >= size) break
            val right = left + 1
            var smallest = left
            if (right < size && less(right, left)) smallest = right
            if (!less(smallest, index)) break
            swap(index, smallest)
            index = smallest
        }
    }

    private fun less(a: Int, b: Int): Boolean {
        if (f[a] != f[b]) return f[a] < f[b]
        if (g[a] != g[b]) return g[a] < g[b]
        if (sequence[a] != sequence[b]) return sequence[a] < sequence[b]
        if (tieA[a] != tieA[b]) return tieA[a] < tieA[b]
        return tieB[a] < tieB[b]
    }

    private fun swap(a: Int, b: Int) {
        if (a == b) return
        val fValue = f[a]; f[a] = f[b]; f[b] = fValue
        val gValue = g[a]; g[a] = g[b]; g[b] = gValue
        val sequenceValue = sequence[a]; sequence[a] = sequence[b]; sequence[b] = sequenceValue
        val nodeValue = node[a]; node[a] = node[b]; node[b] = nodeValue
        val aValue = tieA[a]; tieA[a] = tieA[b]; tieA[b] = aValue
        val bValue = tieB[a]; tieB[a] = tieB[b]; tieB[b] = bValue
    }

    private fun move(from: Int, to: Int) {
        f[to] = f[from]
        g[to] = g[from]
        sequence[to] = sequence[from]
        node[to] = node[from]
        tieA[to] = tieA[from]
        tieB[to] = tieB[from]
    }

    private fun grow() {
        check(capacity < Int.MAX_VALUE / 2) { "search heap capacity overflow" }
        val newCapacity = capacity * 2
        f = f.copyOf(newCapacity)
        g = g.copyOf(newCapacity)
        sequence = sequence.copyOf(newCapacity)
        node = node.copyOf(newCapacity)
        tieA = tieA.copyOf(newCapacity)
        tieB = tieB.copyOf(newCapacity)
        capacity = newCapacity
    }
}
