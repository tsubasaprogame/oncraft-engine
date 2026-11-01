package org.oncraft.combat.model

import org.oncraft.faction.model.Faction
import org.oncraft.faction.model.FactionRegistry

/**
 * TD-81 Step A: тестовый реестр фракций (паритет с content).
 * Используется, чтобы considerations/тесты получали data-driven враждебность.
 */
object TestFactions {

    val registry: FactionRegistry = FactionRegistry().apply {
        register(Faction(id = "pirates", name = "Pirates", hostileTo = listOf("merchants", "federation", "player")))
        register(Faction(id = "merchants", name = "Merchants", hostileTo = listOf("pirates")))
        register(Faction(id = "federation", name = "Federation", hostileTo = listOf("pirates")))
        register(Faction(id = "neutral", name = "Neutral", hostileTo = emptyList()))
    }

    /** Лямбда для NpcContext.isHostile. */
    val isHostile: (String?, String?) -> Boolean = { a, b -> registry.isHostile(a, b) }
}
