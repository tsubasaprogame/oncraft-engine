package org.oncraft.world.model

/**
 * TD-78 Step 6 (MVP): статическая таблица отношений фракций.
 *
 * Основной путь — по строкам фракций (реальный контент: "pirates", "merchants",
 * "federation", "neutral"). Если комбинация не найдена — fallback на роли
 * (NpcRole.PIRATE vs NpcRole.TRADER / PATROL / ALLY).
 *
 * // TODO: TD-80 reputation — replace static FactionRelations with
 * //   Reputation.get(actorId, targetFaction) < HOSTILE_THRESHOLD
 * //   (per-trader, per-faction, persistent, changes over time).
 */
object FactionRelations {

    /** Фракция пиратов (контент). */
    const val PIRATES = "pirates"

    /** Фракция торговцев (контент). */
    const val MERCHANTS = "merchants"

    /** Фракция патруля/федерации (контент). */
    const val FEDERATION = "federation"

    /** Нейтральная фракция (контент). */
    const val NEUTRAL = "neutral"

    /**
     * Враждебны ли A и B.
     *
     * @param factionA фракция первого корабля (blueprint.faction, может быть null)
     * @param factionB фракция второго корабля
     * @param roleA роль первого (fallback, если строки не в таблице)
     * @param roleB роль второго
     */
    fun isHostile(
        factionA: String?,
        factionB: String?,
        roleA: NpcRole,
        roleB: NpcRole
    ): Boolean {
        val a = factionA?.lowercase()
        val b = factionB?.lowercase()

        // 0. Если обе фракции известны и СОВПАДАЮТ — точно дружественные (роль не важна).
        if (a != null && b != null && a == b) return false

        // 1. Основной путь: по строкам фракций.
        if (a != null && b != null && a != b) {
            if (isPirate(a) && isFederationOrMerchant(b)) return true
            if (isPirate(b) && isFederationOrMerchant(a)) return true
        }

        // 2. Fallback: по ролям, если строки фракций не дали ответа.
        if (roleA != roleB) {
            if (roleA == NpcRole.PIRATE && isHostileRole(roleB)) return true
            if (roleB == NpcRole.PIRATE && isHostileRole(roleA)) return true
        }

        return false
    }

    private fun isPirate(faction: String): Boolean =
        faction == PIRATES || faction.contains("pirate")

    private fun isFederationOrMerchant(faction: String): Boolean =
        faction == MERCHANTS || faction == FEDERATION ||
            faction.contains("merchant") || faction.contains("federation")

    private fun isHostileRole(role: NpcRole): Boolean =
        role == NpcRole.TRADER || role == NpcRole.PATROL || role == NpcRole.ALLY
}
