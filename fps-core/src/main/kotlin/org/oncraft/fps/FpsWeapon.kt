package org.oncraft.fps

/** Hitscan weapon tuning. */
data class FpsWeaponConfig(
    val damage: Int = 25,
    val rangeMeters: Float = 120f,
    val fireIntervalTicks: Int = 6,
    val magazineSize: Int = 30,
    val reloadTicks: Int = 90,
) {
    init {
        require(damage > 0) { "damage must be positive" }
        require(rangeMeters.isFinite() && rangeMeters > 0f) {
            "rangeMeters must be finite and positive"
        }
        require(fireIntervalTicks >= 1) { "fireIntervalTicks must be at least one" }
        require(magazineSize > 0) { "magazineSize must be positive" }
        require(reloadTicks >= 0) { "reloadTicks must be non-negative" }
    }
}

/** Current weapon state. */
data class FpsWeaponState(
    val ammo: Int,
    val magazineSize: Int,
    val cooldownTicks: Int,
    val reloadTicksRemaining: Int,
    val shotsFired: Long,
)
