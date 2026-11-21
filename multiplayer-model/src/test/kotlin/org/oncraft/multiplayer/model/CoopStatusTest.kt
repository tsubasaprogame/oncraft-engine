package org.oncraft.multiplayer.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Сетевой статус для интерфейса.
 *
 * ## Что здесь на самом деле проверяется
 *
 * Не «рисуется ли панель», а **может ли панель соврать**. Статус —
 * единственный источник, по которому UI решает, активна кнопка или нет.
 * Если `canAct` окажется истинным в чужой ход, игрок нажмёт кнопку
 * и получит отказ из глубины правил вместо понятной причины.
 */
class CoopStatusTest {

    private fun player(id: String, connected: Boolean = true) =
        PlayerRef(id = id, name = id, connected = connected)

    @Test
    fun `no state means solo`() {
        val status = CoopStatus.of(null)

        assertTrue(status.isSolo)
        assertFalse(status.connected)
        assertTrue(status.canAct)
        assertNull(status.blockedReason)
    }

    @Test
    fun `single mode allows acting`() {
        val state = MultiplayerState.Single(listOf(player("me")), "me")

        val status = CoopStatus.of(state, connected = true)

        assertTrue(status.isSolo)
        assertTrue(status.canAct)
        assertEquals("me", status.localPlayerId)
    }

    @Test
    fun `turn based blocks on someone else's turn`() {
        val state = MultiplayerState.TurnBased(
            players = listOf(player("me"), player("bob")),
            localPlayerId = "me",
            currentTurnPlayerId = "bob",
        )

        val status = CoopStatus.of(state, connected = true)

        assertFalse(status.canAct)
        assertTrue(status.blockedReason!!.contains("bob"))
        assertEquals(1, status.othersOnline)
        assertFalse(status.isSolo)
    }

    @Test
    fun `turn based allows acting on own turn`() {
        val state = MultiplayerState.TurnBased(
            players = listOf(player("me"), player("bob")),
            localPlayerId = "me",
            currentTurnPlayerId = "me",
        )

        assertTrue(CoopStatus.of(state).canAct)
    }

    @Test
    fun `bg3 blocks while paused`() {
        val state = MultiplayerState.Bg3(
            players = listOf(player("me"), player("bob")),
            localPlayerId = "me",
            initiative = listOf(InitiativeEntry("me", 10, 1), InitiativeEntry("bob", 5, 2)),
            currentInitiativeIndex = 0,
            paused = true,
        )

        val status = CoopStatus.of(state)

        assertFalse(status.canAct)
        assertEquals("Бой на паузе", status.blockedReason)
    }

    @Test
    fun `bg3 blocks when initiative belongs to another`() {
        val state = MultiplayerState.Bg3(
            players = listOf(player("me"), player("bob")),
            localPlayerId = "me",
            initiative = listOf(InitiativeEntry("bob", 10, 1), InitiativeEntry("me", 5, 2)),
            currentInitiativeIndex = 0,
            paused = false,
        )

        val status = CoopStatus.of(state)

        assertFalse(status.canAct)
        assertTrue(status.blockedReason!!.contains("bob"))
    }

    @Test
    fun `bg3 allows acting on own initiative`() {
        val state = MultiplayerState.Bg3(
            players = listOf(player("me"), player("bob")),
            localPlayerId = "me",
            initiative = listOf(InitiativeEntry("me", 10, 1), InitiativeEntry("bob", 5, 2)),
            currentInitiativeIndex = 0,
            paused = false,
        )

        assertTrue(CoopStatus.of(state).canAct)
    }

    @Test
    fun `async blocks after the local player submitted`() {
        val state = MultiplayerState.Async(
            players = listOf(player("me"), player("bob")),
            localPlayerId = "me",
            submittedPlayerIds = listOf("me"),
        )

        val status = CoopStatus.of(state)

        assertFalse(status.canAct)
        assertTrue(status.blockedReason!!.contains("сдан"))
    }

    @Test
    fun `offline participants stay in the session but drop from online`() {
        val state = MultiplayerState.TurnBased(
            players = listOf(player("me"), player("bob")),
            localPlayerId = "me",
            currentTurnPlayerId = "me",
        )

        val status = CoopStatus.of(state, connected = true, onlineIds = setOf("me"))

        assertEquals(2, status.participants.size, "отключённый остаётся участником")
        assertEquals(listOf("me"), status.online)
        assertEquals(0, status.othersOnline)
    }

    @Test
    fun `connection flag is independent of act permission`() {
        val state = MultiplayerState.TurnBased(
            players = listOf(player("me"), player("bob")),
            localPlayerId = "me",
            currentTurnPlayerId = "me",
        )

        val status = CoopStatus.of(state, connected = false)

        assertFalse(status.connected, "связи нет")
        assertTrue(status.canAct, "но правило хода не запрещает действовать")
    }
}
