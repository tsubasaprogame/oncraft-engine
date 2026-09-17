package org.oncraft.blueprint.engine

import org.oncraft.blueprint.model.LootEntry
import org.oncraft.item.model.ItemFactory
import org.oncraft.item.model.ItemInstance
import kotlin.random.Random

/**
 * Генерирует лут по таблице.
 * chance — вероятность выпадения.
 * min/max ИЛИ count ("5-15") — количество.
 */
class LootRoller {

    fun roll(entries: List<LootEntry>, rng: Random): List<ItemInstance> {
        return entries.mapNotNull { entry ->
            if (rng.nextDouble() > entry.chance) return@mapNotNull null

            val count = rollCount(entry, rng)
            if (count <= 0) return@mapNotNull null

            ItemInstance(
                id = ItemFactory.newInstanceId(),
                templateId = entry.templateId,
                customName = null,
                count = count,
                customStats = emptyMap(),
                durability = null
            )
        }
    }

    private fun rollCount(entry: LootEntry, rng: Random): Int {
        entry.count?.let { countStr ->
            val parts = countStr.split("-").map { it.trim() }
            return when (parts.size) {
                1 -> parts[0].toIntOrNull() ?: 0
                2 -> {
                    val min = parts[0].toIntOrNull() ?: 0
                    val max = parts[1].toIntOrNull() ?: min
                    if (min >= max) min else rng.nextInt(min, max + 1)
                }
                else -> 0
            }
        }
        if (entry.max > entry.min) {
            return rng.nextInt(entry.min, entry.max + 1)
        }
        return if (entry.min > 0) entry.min else 1
    }
}
