package org.oncraft.app.slices.session.activity

import kotlinx.coroutines.runBlocking
import org.oncraft.activity.engine.ItemChecker
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState

/**
 * TD-21: реализация ItemChecker через PlayerEngine.
 *
 * Синхронный интерфейс (ItemChecker) + suspend (PlayerEngine).
 * runBlocking оправдан — вызывается из actor-корутины, не в hot path.
 */
class PlayerItemChecker(
    private val playerEngine: PlayerEngine,
) : ItemChecker {

    override fun hasItem(itemId: String, count: Int): Boolean {
        return runBlocking {
            playerEngine.hasItem(itemId, count)
        }
    }
}
