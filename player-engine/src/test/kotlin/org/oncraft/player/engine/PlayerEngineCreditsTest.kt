package org.oncraft.player.engine

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlayerEngineCreditsTest {

    @Test
    fun `addCredits increases credits and version`() = runBlocking {
        val engine = makeEngine(credits = 1000L)
        val result = engine.addCredits(500L)

        assertTrue(result.isSuccess())
        val state = result.getOrThrow()
        assertEquals(1500L, state.credits)
        assertEquals(1L, state.version)
    }

    @Test
    fun `addCredits(0) fails`() = runBlocking {
        val engine = makeEngine()
        val result = engine.addCredits(0)

        assertTrue(result.isFailure())
    }

    @Test
    fun `addCredits(-50) fails`() = runBlocking {
        val engine = makeEngine()
        val result = engine.addCredits(-50)

        assertTrue(result.isFailure())
    }

    @Test
    fun `spendCredits(50) at balance 100`() = runBlocking {
        val engine = makeEngine(credits = 1000L)
        val result = engine.spendCredits(500L)

        assertTrue(result.isSuccess())
        assertEquals(500L, result.getOrThrow().credits)
        assertEquals(1L, result.getOrThrow().version)
    }

    @Test
    fun `spendCredits(200) at balance 100 fails`() = runBlocking {
        val engine = makeEngine(credits = 100L)
        val result = engine.spendCredits(200L)

        assertTrue(result.isFailure())
    }

    @Test
    fun `spendCredits(-10) fails`() = runBlocking {
        val engine = makeEngine(credits = 100L)
        val result = engine.spendCredits(-10)

        assertTrue(result.isFailure())
    }

    @Test
    fun `spendCredits(0) fails`() = runBlocking {
        val engine = makeEngine(credits = 100L)
        val result = engine.spendCredits(0)

        assertTrue(result.isFailure())
    }

    @Test
    fun `addCredits overflow fails`() = runBlocking {
        val engine = makeEngine(credits = Long.MAX_VALUE - 10)
        val result = engine.addCredits(100L)

        assertTrue(result.isFailure())
    }
}
