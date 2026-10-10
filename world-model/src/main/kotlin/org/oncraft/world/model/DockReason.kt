package org.oncraft.world.model

/**
 * Причина стыковки NPC со станцией.
 * TD-78 Step 1.
 */
enum class DockReason {
    REPAIR,
    REFUEL,
    TRADE,
    WAIT
}
