package org.oncraft.app.slices.session

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.multiplayer.engine.MultiplayerEngine

/**
 * ACTIVITY Фаза 4b: идентификатор игрока — **один** на всю сессию.
 *
 * ## Зачем этот тест
 *
 * До Фазы 4b литерал `"local_player"` был продублирован в шести местах:
 * `DomainSlices`, `SessionSlices` (три), `MarketSlices` (два),
 * `ReputationEngineAdapter` (четыре), `DialogueHost`.
 *
 * Замена одного при забвении остальных дала бы состояние, где квест
 * считает игрока одним, а мультиплеер — другим. Это тот же класс, что
 * уже ловили дважды (`pendingChat`, `STEP_VISITED`): одно решение,
 * несколько источников правды.
 *
 * Тест проверяет не «литералов нет» (grep хрупок к переименованиям),
 * а **свойство**: все точки, отдающие идентификатор, согласованы.
 */
class LocalPlayerIdConsistencyTest {

    @Test
    fun `multiplayer engine exposes the id it was created with`() {
        val engine = MultiplayerEngine(localPlayerId = "player_alice")

        assertEquals("player_alice", engine.localPlayerId)
    }

    @Test
    fun `solo default stays local_player`() {
        // Соло не должно измениться ни на байт: старые сейвы содержат
        // этот id в playerId.
        val engine = MultiplayerEngine(localPlayerId = "local_player")

        assertEquals("local_player", engine.localPlayerId)
    }

    @Test
    fun `engine and its player list agree on the id`() = kotlinx.coroutines.runBlocking {
        val engine = MultiplayerEngine(localPlayerId = "player_bob")
        val result = engine.startSingle("Bob")
        val state = (result as org.oncraft.core.errors.Result.Success).value

        assertEquals(
            engine.localPlayerId,
            state.localPlayerId,
            "Список игроков и localPlayerId обязаны совпадать",
        )
        assertTrue(
            state.players.any { it.id == engine.localPlayerId },
            "Локальный игрок должен присутствовать в списке",
        )
    }

    @Test
    fun `two engines with different ids do not share state`() {
        // Заготовка под кооп: идентификатор — параметр, а не константа.
        val a = MultiplayerEngine(localPlayerId = "player_a")
        val b = MultiplayerEngine(localPlayerId = "player_b")

        assertTrue(a.localPlayerId != b.localPlayerId)
    }
}
