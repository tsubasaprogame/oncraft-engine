package org.oncraft.player.engine

import org.oncraft.inventory.model.Inventory
import org.oncraft.player.model.PlayerState
import org.oncraft.player.model.PlayerState.Active

fun makeEngine(credits: Long = 1000L): PlayerEngine {
    val state = Active(
        playerId = "test_player",
        name = "Tester",
        credits = credits,
        inventory = Inventory.EMPTY,
        reputation = emptyMap(),
        shipId = "starter",
        version = 0L
    )
    return PlayerEngine("test_player", state)
}
