package org.oncraft.faction.model

/**
 * Реестр фракций. Заполняется при load.
 */
class FactionRegistry(
    private val factions: MutableMap<String, Faction> = mutableMapOf()
) {
    fun register(faction: Faction) {
        factions[faction.id] = faction
    }

    fun get(id: String): Faction? = factions[id]

    fun all(): List<Faction> = factions.values.toList()

    fun ids(): Set<String> = factions.keys.toSet()

    fun size(): Int = factions.size

    /**
     * Враждебны ли A и B? Односторонняя вражда тоже считается:
     * если A.hostileTo содержит B.id — hostile. И наоборот.
     * null → false (не hostile, безопасный дефолт).
     */
    fun isHostile(aId: String?, bId: String?): Boolean {
        if (aId == null || bId == null) return false
        if (aId == bId) return false
        val a = factions[aId] ?: return false
        val b = factions[bId] ?: return false
        return a.hostileTo.contains(bId) || b.hostileTo.contains(aId)
    }
}
