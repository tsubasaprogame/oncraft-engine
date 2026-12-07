package org.oncraft.player.engine

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class PlayerEngineVersionTest {

    @Test
    fun `version increases on each mutation`() = runBlocking {
        val engine = makeEngine(credits = 0L)

        assertEquals(0L, engine.current().getOrThrow().version)

        engine.addCredits(100L)
        assertEquals(1L, engine.current().getOrThrow().version)

        engine.spendCredits(50L)
        assertEquals(2L, engine.current().getOrThrow().version)

        engine.addItem("iron", 5)
        assertEquals(3L, engine.current().getOrThrow().version)
    }
}
