package org.oncraft.behavior

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BlackboardTest {

    @Test
    fun `typed get set require remove and contains`() {
        val board = Blackboard()
        val hp = BlackboardKey.of<Int>()

        assertNull(board.get(hp))
        assertFalse(board.contains(hp))
        assertEquals(0, board.size)
        assertTrue(board.isEmpty)

        assertNull(board.set(hp, 10))
        assertEquals(10, board.get(hp))
        assertEquals(10, board.require(hp))
        assertTrue(board.contains(hp))
        assertEquals(1, board.size)

        assertEquals(10, board.set(hp, 20))
        assertEquals(20, board.get(hp))
        assertEquals(1, board.size)

        assertEquals(20, board.remove(hp))
        assertNull(board.get(hp))
        assertNull(board.remove(hp))
        assertEquals(0, board.size)
    }

    @Test
    fun `named keys separate values of the same erased type`() {
        val board = Blackboard()
        val plain = BlackboardKey.of<Int>()
        val enemy = BlackboardKey.named<Int>("enemy")
        val ally = BlackboardKey.named<Int>("ally")

        board.set(plain, 1)
        board.set(enemy, 2)
        board.set(ally, 3)

        assertEquals(1, board.get(plain))
        assertEquals(2, board.get(enemy))
        assertEquals(3, board.get(ally))
        assertEquals(3, board.size)
        assertTrue(enemy.name.endsWith("#enemy"))
        assertFalse(enemy == ally)
    }

    @Test
    fun `unqualified keys of the same type share a slot and named keys separate them`() {
        assertEquals(BlackboardKey.of<Int>(), BlackboardKey.of<Int>())

        val board = Blackboard()
        val first = BlackboardKey.of<Int>()
        val second = BlackboardKey.of<Int>()
        board.set(first, 1)
        board.set(second, 2)

        assertEquals(1, board.size)
        assertEquals(2, board.get(first))

        board.set(BlackboardKey.named<Int>("other"), 3)
        assertEquals(2, board.size)
        assertEquals(3, board.get(BlackboardKey.named<Int>("other")))
    }

    @Test
    fun `require reports a stable missing value code`() {
        val board = Blackboard()
        assertBehaviorError(BehaviorErrorCode.MISSING_BLACKBOARD_VALUE) {
            board.require(BlackboardKey.of<Long>())
        }
    }

    @Test
    fun `blank key qualifier is rejected`() {
        assertBehaviorError(BehaviorErrorCode.INVALID_BLACKBOARD) {
            BlackboardKey.named<Int>("   ")
        }
    }

    @Test
    fun `runtime value type must match the key`() {
        val board = Blackboard()

        @Suppress("UNCHECKED_CAST")
        val forged = BlackboardKey.of<String>() as BlackboardKey<Any>

        assertBehaviorError(BehaviorErrorCode.INVALID_BLACKBOARD_TYPE) {
            board.set(forged, 42)
        }
        assertEquals(0, board.size)
    }

    @Test
    fun `diagnostics iterate by key name and are stable across insertion order`() {
        val first = Blackboard()
        first.set(BlackboardKey.named<Int>("b"), 2)
        first.set(BlackboardKey.named<Int>("a"), 1)

        val second = Blackboard()
        second.set(BlackboardKey.named<Int>("a"), 1)
        second.set(BlackboardKey.named<Int>("b"), 2)

        assertEquals(first.toText(), second.toText())
        assertTrue(first.toText().indexOf("#a") < first.toText().indexOf("#b"))
    }

    @Test
    fun `keys and snapshot are immutable copies`() {
        val board = Blackboard()
        val hp = BlackboardKey.of<Int>()
        board.set(hp, 10)

        val keys = board.keys()
        val snapshot = board.snapshot()
        board.set(BlackboardKey.of<String>(), "later")

        assertEquals(1, keys.size)
        assertEquals(1, snapshot.size)
        assertEquals(2, board.size)

        assertFailsWith<UnsupportedOperationException> {
            (keys as MutableList<BlackboardKey<*>>).clear()
        }
        @Suppress("UNCHECKED_CAST")
        assertFailsWith<UnsupportedOperationException> {
            (snapshot as MutableMap<String, Any>)["x"] = 1
        }
    }
}
