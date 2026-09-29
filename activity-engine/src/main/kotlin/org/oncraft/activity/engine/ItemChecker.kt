package org.oncraft.activity.engine

/**
 * TD-21: проверка наличия предметов у игрока.
 *
 * ActivityEngine stateless — не знает про PlayerState.
 * Slices передаёт реализацию через progress().
 */
fun interface ItemChecker {
    fun hasItem(itemId: String, count: Int): Boolean

    companion object {
        val NONE: ItemChecker = ItemChecker { _, _ -> false }
    }
}
