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
}
