package org.oncraft.player.engine

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlayerEngineReputationTest {

    @Test
    fun `addReputation +10`() = runBlocking {
        val engine = makeEngine()
        val result = engine.addReputation("pirates", 10)

        assertTrue(result.isSuccess())
        assertEquals(10, result.getOrThrow().reputation["pirates"])
        assertEquals(1L, result.getOrThrow().version)
    }

    @Test
    fun `addReputation -5`() = runBlocking {
        val engine = makeEngine()
        engine.addReputation("pirates", 10)
        val result = engine.addReputation("pirates", -5)

        assertTrue(result.isSuccess())
        assertEquals(5, result.getOrThrow().reputation["pirates"])
    }

    @Test
    fun `addReputation blank faction fails`() = runBlocking {
        val engine = makeEngine()
        val result = engine.addReputation("", 1)

        assertTrue(result.isFailure())
    }
}
