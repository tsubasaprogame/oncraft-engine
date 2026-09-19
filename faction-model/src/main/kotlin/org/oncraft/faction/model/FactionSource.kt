package org.oncraft.faction.model

import org.oncraft.core.errors.Result

/**
 * Источник фракций. Реализации: FileFactionSource (JSON), InMemoryFactionSource (тесты).
 */
interface FactionSource {
    suspend fun load(): Result<List<Faction>>
}
