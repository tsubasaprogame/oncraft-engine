package org.oncraft.ui.desktop.uitest

import org.oncraft.player.model.PlayerState
import org.oncraft.ship.model.ShipInstance

/**
 * Игрок для UI-тестов (TD-211).
 *
 * Минимальный валидный `PlayerState.Active`: только то, что читает UI.
 * Создаётся в коде, а не из JSON, чтобы тест не зависел от формата сейва —
 * он проверяет экран, а не парсер.
 */
object TestPlayer {

    fun state(
        credits: Long = 1000L,
        reputation: Int = 0,
        hullId: String? = "hull_mk1",
    ): PlayerState.Active {
        val ship = ShipInstance(
            id = "test-ship",
            templateId = "starter_ship",
            name = "Test Ship",
            hullId = hullId,
        )
        return PlayerState.Active(
            playerId = "test-player",
            credits = credits,
            ships = listOf(ship),
            activeShipId = ship.id,
            reputation = mapOf("federation" to reputation),
        )
    }
}
