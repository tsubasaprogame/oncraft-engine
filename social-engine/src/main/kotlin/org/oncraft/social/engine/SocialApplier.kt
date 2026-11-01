package org.oncraft.social.engine

import org.oncraft.stat.engine.StatEngine
import org.oncraft.stat.engine.StatMapConverter
import org.oncraft.stat.model.StatConfig
import org.oncraft.stat.model.StatDelta
import org.oncraft.stat.model.StatId

/**
 * Применяет SocialResult к runtime-состоянию.
 *
 * Pure function. Не знает про PlayerEngine, EventBus, Activity.
 * Принимает Map-состояние, возвращает новое Map-состояние.
 *
 * Применение к PlayerState — ответственность :slices-session:
 *   playerEngine.updateActive { state ->
 *       val applied = SocialApplier.apply(result, state.questStats, state.botStats, state.flags, statConfig)
 *       state.copy(questStats = applied.playerStats, botStats = applied.botStats, flags = applied.flags)
 *   }
 */
object SocialApplier {

    data class Applied(
        val playerStats: Map<String, Int>,
        val botStats: Map<String, Map<String, Int>>,
        val flags: Set<String>
    )

    /**
     * @param result     из SocialEngine.resolve
     * @param playerStats Map<String, Int> из ActiveActivity.questStats
     * @param botStats   Map<botId, Map<String,Int>> из ActiveActivity.botStats
     * @param flags      Set<String> из PlayerState.flags
     * @param statConfig StatConfig — для bounds/clamping ресурсов (energy max 100)
     */
    fun apply(
        result: SocialResult,
        playerStats: Map<String, Int>,
        botStats: Map<String, Map<String, Int>>,
        flags: Set<String>,
        statConfig: StatConfig
    ): Applied {
        // 1. Cost + self эффекты → игроку
        val playerDeltas = result.costDeltas + result.selfEffectDeltas
        val newPlayer = if (playerDeltas.isEmpty()) playerStats else {
            val statIdMap = StatMapConverter.toStatId(playerStats)
            val applied = StatEngine.applyDeltas(statIdMap, playerDeltas, statConfig)
            StatMapConverter.toRaw(applied)
        }

        // 2. Target эффекты → боту (если target есть)
        val newBots = if (
            result.targetId != null &&
            result.targetEffectDeltas.isNotEmpty()
        ) {
            val oldBot = botStats[result.targetId] ?: emptyMap()
            val applied = StatEngine.applyDeltas(
                StatMapConverter.toStatId(oldBot),
                result.targetEffectDeltas,
                statConfig
            )
            botStats + (result.targetId to StatMapConverter.toRaw(applied))
        } else {
            botStats
        }

        // 3. Caught flag → флаги актора
        val newFlags = if (result.wasCaught && result.caughtFlag != null) {
            flags + result.caughtFlag
        } else {
            flags
        }

        return Applied(newPlayer, newBots, newFlags)
    }
}
