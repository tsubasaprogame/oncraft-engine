package org.oncraft.physics

class UniformHashGridBroadphase(
    private val cellSize: Float,
) {
    private var cellX = IntArray(INITIAL_CELL_CAPACITY)
    private var cellY = IntArray(INITIAL_CELL_CAPACITY)
    private var cellHead = IntArray(INITIAL_CELL_CAPACITY) { EMPTY }
    private var cellCount = 0

    private var entryBody = IntArray(INITIAL_ENTRY_CAPACITY)
    private var entryNext = IntArray(INITIAL_ENTRY_CAPACITY)
    private var entryCount = 0

    private var pairFirst = arrayOfNulls<String>(INITIAL_PAIR_CAPACITY)
    private var pairSecond = arrayOfNulls<String>(INITIAL_PAIR_CAPACITY)

    var pairCount: Int = 0
        private set

    init {
        require(cellSize.isFinite() && cellSize > 0f) {
            "Cell size must be finite and positive"
        }
    }

    fun rebuild(bodies: List<PhysicsBody>) {
        pairCount = 0
        cellCount = 0
        entryCount = 0
        cellHead.fill(EMPTY)
        rejectDuplicateIds(bodies)

        for (bodyIndex in bodies.indices) {
            insertBody(bodies, bodyIndex)
        }
        collectPairs(bodies)
        sortPairs()
    }

    fun firstEntityId(index: Int): String {
        checkPairIndex(index)
        return pairFirst[index]!!
    }

    fun secondEntityId(index: Int): String {
        checkPairIndex(index)
        return pairSecond[index]!!
    }

    private fun rejectDuplicateIds(bodies: List<PhysicsBody>) {
        for (firstIndex in bodies.indices) {
            val firstId = bodies[firstIndex].entityId
            for (secondIndex in firstIndex + 1 until bodies.size) {
                require(firstId != bodies[secondIndex].entityId) {
                    "Duplicate physics entity ID: $firstId"
                }
            }
        }
    }

    private fun insertBody(bodies: List<PhysicsBody>, bodyIndex: Int) {
        val aabb = bodies[bodyIndex].aabb
        val minCellX = PhysicsMath.cellCoordinate(aabb.minX, cellSize)
        val minCellY = PhysicsMath.cellCoordinate(aabb.minY, cellSize)
        val maxCellX = PhysicsMath.cellCoordinate(aabb.maxX, cellSize)
        val maxCellY = PhysicsMath.cellCoordinate(aabb.maxY, cellSize)

        for (x in minCellX..maxCellX) {
            for (y in minCellY..maxCellY) {
                insertIntoCell(bodyIndex, x, y)
            }
        }
    }

    private fun insertIntoCell(bodyIndex: Int, x: Int, y: Int) {
        var slot = findCellSlot(x, y)
        if (cellHead[slot] == EMPTY) {
            if ((cellCount + 1) * 2 > cellHead.size) {
                growCells()
                slot = findCellSlot(x, y)
            }
            cellX[slot] = x
            cellY[slot] = y
            cellCount++
        }

        ensureEntryCapacity(entryCount + 1)
        entryBody[entryCount] = bodyIndex
        entryNext[entryCount] = cellHead[slot]
        cellHead[slot] = entryCount
        entryCount++
    }

    private fun findCellSlot(x: Int, y: Int): Int {
        var slot = (x * 31 + y and Int.MAX_VALUE) % cellHead.size
        while (cellHead[slot] != EMPTY) {
            if (cellX[slot] == x && cellY[slot] == y) return slot
            slot++
            if (slot == cellHead.size) slot = 0
        }
        return slot
    }

    private fun growCells() {
        val oldX = cellX
        val oldY = cellY
        val oldHead = cellHead
        cellX = IntArray(oldHead.size * 2)
        cellY = IntArray(oldHead.size * 2)
        cellHead = IntArray(oldHead.size * 2) { EMPTY }

        for (oldSlot in oldHead.indices) {
            if (oldHead[oldSlot] == EMPTY) continue
            val newSlot = findCellSlot(oldX[oldSlot], oldY[oldSlot])
            cellX[newSlot] = oldX[oldSlot]
            cellY[newSlot] = oldY[oldSlot]
            cellHead[newSlot] = oldHead[oldSlot]
        }
    }

    private fun ensureEntryCapacity(required: Int) {
        if (required <= entryBody.size) return
        var newSize = entryBody.size
        while (newSize < required) newSize *= 2
        entryBody = entryBody.copyOf(newSize)
        entryNext = entryNext.copyOf(newSize)
    }

    private fun collectPairs(bodies: List<PhysicsBody>) {
        for (cellSlot in cellHead.indices) {
            var firstEntry = cellHead[cellSlot]
            while (firstEntry != EMPTY) {
                var secondEntry = entryNext[firstEntry]
                while (secondEntry != EMPTY) {
                    val firstBody = bodies[entryBody[firstEntry]]
                    val secondBody = bodies[entryBody[secondEntry]]
                    if (overlaps(firstBody.aabb, secondBody.aabb)) {
                        addPair(firstBody.entityId, secondBody.entityId)
                    }
                    secondEntry = entryNext[secondEntry]
                }
                firstEntry = entryNext[firstEntry]
            }
        }
    }

    private fun overlaps(first: Aabb, second: Aabb): Boolean =
        first.minX <= second.maxX && first.maxX >= second.minX &&
            first.minY <= second.maxY && first.maxY >= second.minY

    private fun addPair(firstId: String, secondId: String) {
        val canonicalFirst: String
        val canonicalSecond: String
        if (firstId < secondId) {
            canonicalFirst = firstId
            canonicalSecond = secondId
        } else {
            canonicalFirst = secondId
            canonicalSecond = firstId
        }

        for (index in 0 until pairCount) {
            if (pairFirst[index] == canonicalFirst && pairSecond[index] == canonicalSecond) {
                return
            }
        }
        ensurePairCapacity(pairCount + 1)
        pairFirst[pairCount] = canonicalFirst
        pairSecond[pairCount] = canonicalSecond
        pairCount++
    }

    private fun ensurePairCapacity(required: Int) {
        if (required <= pairFirst.size) return
        var newSize = pairFirst.size
        while (newSize < required) newSize *= 2
        pairFirst = pairFirst.copyOf(newSize)
        pairSecond = pairSecond.copyOf(newSize)
    }

    private fun sortPairs() {
        for (index in 1 until pairCount) {
            val first = pairFirst[index]!!
            val second = pairSecond[index]!!
            var insertion = index
            while (insertion > 0) {
                val previousFirst = pairFirst[insertion - 1]!!
                val previousSecond = pairSecond[insertion - 1]!!
                if (comparePairs(previousFirst, previousSecond, first, second) <= 0) break
                pairFirst[insertion] = previousFirst
                pairSecond[insertion] = previousSecond
                insertion--
            }
            pairFirst[insertion] = first
            pairSecond[insertion] = second
        }
    }

    private fun comparePairs(
        firstA: String,
        secondA: String,
        firstB: String,
        secondB: String,
    ): Int {
        val firstComparison = firstA.compareTo(firstB)
        return if (firstComparison != 0) firstComparison else secondA.compareTo(secondB)
    }

    private fun checkPairIndex(index: Int) {
        if (index < 0 || index >= pairCount) {
            throw IndexOutOfBoundsException("Pair index $index out of bounds for $pairCount pairs")
        }
    }

    private companion object {
        const val EMPTY = -1
        const val INITIAL_CELL_CAPACITY = 16
        const val INITIAL_ENTRY_CAPACITY = 32
        const val INITIAL_PAIR_CAPACITY = 16
    }
}
