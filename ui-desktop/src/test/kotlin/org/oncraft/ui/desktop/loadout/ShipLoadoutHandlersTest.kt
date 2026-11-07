package org.oncraft.ui.desktop.loadout

import org.oncraft.app.ship.LoadoutEditOutcome
import org.oncraft.app.ship.LoadoutEditRejection
import org.oncraft.player.model.PlayerState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ShipLoadoutHandlersTest {
    @Test
    fun `successful unlock outcomes clear stale error and insufficient credits preserves it`() {
        val player = PlayerState.Active(playerId = "test_player")
        var unlockError: String? = null
        val onPaidNotEnough = { cost: Long -> unlockError = "Мало кредитов: нужно $cost" }
        val clearError = { unlockError = null }

        ShipLoadoutHandlers.handleUnlockOutcome(
            LoadoutEditOutcome.Rejected(LoadoutEditRejection.InsufficientCredits(500, 100)),
            onPaidNotEnough,
            clearError,
        )
        assertEquals("Мало кредитов: нужно 500", unlockError)

        ShipLoadoutHandlers.handleUnlockOutcome(
            LoadoutEditOutcome.Committed(player),
            onPaidNotEnough,
            clearError,
        )
        assertNull(unlockError)

        unlockError = "stale"
        ShipLoadoutHandlers.handleUnlockOutcome(
            LoadoutEditOutcome.Unchanged(player),
            onPaidNotEnough,
            clearError,
        )
        assertNull(unlockError)
    }
}
