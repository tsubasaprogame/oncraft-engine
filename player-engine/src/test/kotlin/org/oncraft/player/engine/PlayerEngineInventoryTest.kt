package org.oncraft.player.engine

import kotlinx.coroutines.runBlocking
import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemFactory
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlayerEngineInventoryTest {

    @Test
    fun `addItem adds new item`() = runBlocking {
        val engine = makeEngine()
        val result = engine.addItem("iron", 5)

        assertTrue(result.isSuccess())
        assertEquals(5, result.getOrThrow().inventory.totalCount("iron"))
        assertEquals(1L, result.getOrThrow().version)
    }

    @Test
    fun `addItem adds to existing`() = runBlocking {
        val engine = makeEngine()
        engine.addItem("iron", 5)
        val result = engine.addItem("iron", 3)

        assertTrue(result.isSuccess())
        assertEquals(8, result.getOrThrow().inventory.totalCount("iron"))
        assertEquals(2L, result.getOrThrow().version)
    }

    @Test
    fun `removeItem reduces count`() = runBlocking {
        val engine = makeEngine()
        engine.addItem("iron", 5)
        val result = engine.removeItem("iron", 2)

        assertTrue(result.isSuccess())
        assertEquals(3, result.getOrThrow().inventory.totalCount("iron"))
    }

    @Test
    fun `removeItem(100) at count 5 fails`() = runBlocking {
        val engine = makeEngine()
        engine.addItem("iron", 5)
        val result = engine.removeItem("iron", 100)

        assertTrue(result.isFailure())
    }

    @Test
    fun `removeItem non-existent fails`() = runBlocking {
        val engine = makeEngine()
        val result = engine.removeItem("gold", 1)

        assertTrue(result.isFailure())
    }

    @Test
    fun `addItem blank id fails`() = runBlocking {
        val engine = makeEngine()
        val result = engine.addItem("", 1)

        assertTrue(result.isFailure())
    }

    @Test
    fun `addItem qty 0 fails`() = runBlocking {
        val engine = makeEngine()
        val result = engine.addItem("iron", 0)

        assertTrue(result.isFailure())
    }

    @Test
    fun `hasItem returns true`() = runBlocking {
        val engine = makeEngine()
        engine.addItem("iron", 5)
        assertTrue(engine.hasItem("iron", 3))
    }

    @Test
    fun `hasItem returns false`() = runBlocking {
        val engine = makeEngine()
        engine.addItem("iron", 3)
        assertTrue(!engine.hasItem("iron", 100))
    }
}
