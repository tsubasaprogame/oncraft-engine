package org.oncraft.world.model

/**
 * Причина стыковки NPC со станцией.
 * TD-78 Step 1.
 */
enum class DockReason {
    REPAIR,
    REFUEL,
    TRADE,
    WAIT,
    FLEE  // TD-81 (Фикс Landing Bug): посадка при побеге
}
