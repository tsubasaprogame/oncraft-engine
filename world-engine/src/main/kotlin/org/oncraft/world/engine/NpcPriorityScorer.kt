package org.oncraft.world.engine

import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.GridNavigator
import org.oncraft.world.model.InstanceLocation
import org.oncraft.world.model.NpcFlag
import org.oncraft.world.model.PersistentInstance
import org.oncraft.world.model.WorldTier

/**
 * Relevance-based LOD. Считает priority score NPC для выбора тира симуляции.
 *
 * Логика:
 * - Player-driven флаги (Targeted/Attacked/Helped) — высокий вес.
 * - World-driven (QuestTarget/StoryFlag) — средний.
 * - PlayerNearby — зависит от расстояния.
 * - Флаги с временем жизни снимаются через decay().
 */
class NpcPriorityScorer(
    private val attackMemoryTicks: Long = 600L,
    private val interactionMemoryTicks: Long = 5000L,
    private val nearbyDistance: Double = 500.0
) {

    fun score(
        instance: PersistentInstance,
        playerCoordinates: Coordinates?,
        currentTick: Long
    ): Float {
        var s = 0f
        val flags = instance.flags

        // Player-driven
        if (NpcFlag.PlayerTargeted in flags) s += 2.0f
        if (NpcFlag.PlayerAttacked in flags) {
            val last = instance.lastAttackTick
            if (last != null && currentTick - last < attackMemoryTicks) s += 1.5f
        }
        if (NpcFlag.PlayerHelped in flags) s += 1.2f
        if (NpcFlag.PlayerMet in flags) s += 0.3f
        if (NpcFlag.PlayerOwes in flags) s += 1.0f
        if (NpcFlag.PlayerHuntedBy in flags) s += 1.5f

        // World-driven
        if (NpcFlag.QuestTarget in flags) s += 2.0f
        if (NpcFlag.QuestGiver in flags) s += 1.0f
        if (NpcFlag.StoryFlag in flags) s += 1.5f
        if (NpcFlag.FactionCritical in flags) s += 1.0f
        if (NpcFlag.DirectorFocus in flags) s += 1.5f

        // Temporal
        if (NpcFlag.RecentlyActive in flags) s += 0.5f
        if (NpcFlag.InTransit in flags) s += 0.3f

        // Distance-based
        val loc = instance.location
        if (loc is InstanceLocation.InSystem && playerCoordinates != null) {
            val dist = GridNavigator.distance(loc.coordinates, playerCoordinates)
            if (dist <= nearbyDistance) {
                // Чем ближе, тем больше вклад (max 1.0 при dist=0)
                s += (1.0 - dist / nearbyDistance).toFloat()
            }
        }

        return s
    }

    fun tierFor(score: Float): WorldTier = when {
        score >= 3.0f -> WorldTier.NEAR
        score >= 1.5f -> WorldTier.MID
        score >= 0.5f -> WorldTier.FAR
        else -> WorldTier.DORMANT
    }

    /**
     * Снимает флаги с истёкшим сроком. Возвращает новый instance или тот же, если изменений нет.
     */
    fun decay(instance: PersistentInstance, currentTick: Long): PersistentInstance {
        var result = instance

        // PlayerAttacked снимается, если атака была > attackMemoryTicks назад
        if (NpcFlag.PlayerAttacked in result.flags) {
            val last = result.lastAttackTick
            if (last == null || currentTick - last >= attackMemoryTicks) {
                result = result.withoutFlag(NpcFlag.PlayerAttacked)
            }
        }

        // PlayerMet снимается по interactionMemoryTicks
        if (NpcFlag.PlayerMet in result.flags) {
            val last = result.lastInteractionTick
            if (last == null || currentTick - last >= interactionMemoryTicks) {
                result = result.withoutFlag(NpcFlag.PlayerMet)
            }
        }

        // PlayerNearby всегда пересчитывается — снимаем, чтобы установить заново
        if (NpcFlag.PlayerNearby in result.flags) {
            result = result.withoutFlag(NpcFlag.PlayerNearby)
        }

        return result
    }
}
