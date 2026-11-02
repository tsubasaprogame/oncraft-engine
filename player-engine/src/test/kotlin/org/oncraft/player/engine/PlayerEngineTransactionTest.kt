package org.oncraft.player.engine

import kotlinx.coroutines.runBlocking
import org.oncraft.core.errors.Result
import org.oncraft.player.model.PlayerSource
import org.oncraft.player.model.PlayerState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PlayerEngineTransactionTest {
    private class CountingSource(
        private val initial: PlayerState,
    ) : PlayerSource {
        override val id: String = "counting"
        var saves: Int = 0

        override suspend fun load(): Result<PlayerState> = Result.Success(initial)

        override suspend fun save(state: PlayerState): Result<Unit> {
            saves += 1
            return Result.Success(Unit)
        }
    }

    @Test
    fun `keep returns a value without committing`() = runBlocking {
        val initial = PlayerState.Active(playerId = "test_player", version = 7)
        val source = CountingSource(initial)
        val engine = PlayerEngine("test_player", initial, playerSource = source)

        val result = engine.updateActiveOutcome { active ->
            ActiveUpdate.Keep(active.version.toString())
        }

        assertEquals("7", result.getOrThrow())
        assertEquals(initial, engine.current().getOrThrow())
        assertEquals(0, source.saves)
    }

    @Test
    fun `commit saves once and returns the computed value`() = runBlocking {
        val initial = PlayerState.Active(playerId = "test_player", credits = 10)
        val source = CountingSource(initial)
        val engine = PlayerEngine("test_player", initial, playerSource = source)

        val result = engine.updateActiveOutcome { active ->
            val updated = active.copy(credits = 25, version = active.version + 1)
            ActiveUpdate.Commit(updated, updated.credits)
        }

        assertEquals(25L, result.getOrThrow())
        assertEquals(25L, engine.current().getOrThrow().credits)
        assertEquals(1L, engine.current().getOrThrow().version)
        assertEquals(1, source.saves)
    }

    @Test
    fun `commit rejection does not replace current state or save`() = runBlocking {
        val initial = PlayerState.Active(playerId = "test_player", credits = 10)
        val source = CountingSource(initial)
        val engine = PlayerEngine("test_player", initial, playerSource = source)

        val result = engine.updateActiveOutcome {
            ActiveUpdate.Commit(
                PlayerState.Active(playerId = "other_player"),
                "not committed",
            )
        }

        assertTrue(result.isFailure())
        assertEquals(initial, engine.current().getOrThrow())
        assertEquals(0, source.saves)
    }

    @Test
    fun `sequential transforms observe the latest state`() = runBlocking {
        val engine = PlayerEngine(
            "test_player",
            PlayerState.Active(playerId = "test_player", credits = 1),
        )

        engine.updateActiveOutcome { active ->
            ActiveUpdate.Commit(active.copy(credits = active.credits + 4), Unit)
        }.getOrThrow()
        val observed = engine.updateActiveOutcome { active ->
            ActiveUpdate.Keep(active.credits)
        }.getOrThrow()

        assertEquals(5L, observed)
    }
}
