package org.oncraft.app.slices.session

import kotlin.random.Random
import org.oncraft.event.model.EventBus
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.social.engine.SocialAdapter
import org.oncraft.social.engine.SocialApplier
import org.oncraft.social.engine.SocialResult
import org.oncraft.social.model.SocialActionId
import org.oncraft.social.model.SocialConfig
import org.oncraft.stat.model.StatDelta
import org.oncraft.stat.model.StatId
import org.oncraft.stat.model.StatConfig

/**
 * Оркестратор социального действия в :slices-session.
 *
 * Связывает три слоя:
 *   - SocialAdapter (resolve + publish)
 *   - SocialApplier (pure apply)
 *   - PlayerEngine (атомарная запись)
 *
 * Suspend: playerEngine.updateActive suspend (Mutex).
 *
 * ДОЛГ: candidateProvider = константа в solo. Заменить на session.players
 * в TD-35 (coop). InstanceRegistry для social-witness НЕ использовать —
 * там NPC-корабли (пираты, торговцы), не члены команды.
 */
class SocialSessionOrchestrator(
    private val playerEngine: PlayerEngine,
    eventBus: EventBus,
    // Выносим в публичное поле для UI
    val socialCandidates: List<String> = DEFAULT_SOLO_BOTS
) {
    companion object {
        val DEFAULT_SOLO_BOTS: List<String> = listOf("bot_1", "bot_2", "bot_3")
    }

    private val socialAdapter = SocialAdapter(eventBus) { socialCandidates }

    /**
     * Разрешить, применить и опубликовать социальное действие.
     *
     * @param actionId       id действия из SocialConfig
     * @param socialConfig   полный SocialConfig (из RegistrySlices.socialConfigs)
     * @param statConfig     полный StatConfig (из RegistrySlices.statConfigs)
     * @param actorId        кто выполняет (= playerId в solo)
     * @param activityId     id активности (для атомарного обновления questStats/botStats)
     * @param targetId       на кого (null для silent)
     * @param currentDay     текущий день квеста (для защиты от спама)
     * @param systemId       текущая система
     * @param tick           игровой тик
     * @param rng            seeded RNG
     *
     * @return SocialResult или ошибка, если actionId не найден в config.
     */
    suspend fun applySocialAction(
        actionId: SocialActionId,
        socialConfig: SocialConfig,
        statConfig: StatConfig,
        actorId: String,
        activityId: String,
        targetId: String?,
        currentDay: Int,
        systemId: String?,
        tick: Long,
        rng: Random
    ): Result<SocialResult> {
        val usedKey = "social_used_day_$currentDay"
        
        val playerState = playerEngine.current().getOrNull()
            ?: return Result.failure(IllegalStateException("Player state unavailable"))
            
        val activeState = playerState as? org.oncraft.player.model.PlayerState.Active
            ?: return Result.failure(IllegalStateException("Player is not active"))

        val currentActivity = activeState.activities.active[activityId]
            ?: return Result.failure(IllegalStateException("Activity $activityId is not active"))

        if (currentActivity.questStats[usedKey] == 1) {
            return Result.failure(IllegalStateException("Social action already used today"))
        }

        val action = socialConfig.schema.findAction(actionId)
            ?: return Result.failure(
                IllegalArgumentException("no action $actionId in SocialConfig")
            )

        val activeStats = statConfig.schema.activeParameters().map { it.id }

        val result = try {
            socialAdapter.resolve(
                action = action,
                actorId = actorId,
                targetId = targetId,
                activeStats = activeStats,
                config = socialConfig,
                systemId = systemId,
                tick = tick,
                rng = rng
            )
        } catch (e: Exception) {
            return Result.failure(e)
        }

        var applied = false
        try {
            playerEngine.updateActive { state ->
                val act = state.activities.active[activityId] ?: return@updateActive state
                
                val socialApplied = SocialApplier.apply(
                    result = result,
                    playerStats = act.questStats,
                    botStats = act.botStats,
                    flags = state.flags,
                    statConfig = statConfig
                )
                
                // TD-126: поймали с поличным — штраф +20 выгорания
                val caughtBurnout = if (result.wasCaught) {
                    mapOf("burnout" to ((act.questStats["burnout"] ?: 0) + 20))
                } else {
                    emptyMap()
                }
                
                // TD-127: скрытые флаги — запоминаем факт действия (даже если не поймали)
                val extraFlags = mutableSetOf<String>()
                if (result.action == SocialActionId.STEAL) extraFlags.add("stole_something")
                if (result.action == SocialActionId.LIE) extraFlags.add("lied_something")
                
                // TD-124: сообщения в чат при социальном действии
                val playerMessage = "[player] \"@${targetId ?: "всем"} ${result.action.raw}\""

                val botReactions = mutableListOf<String>()
                if (kotlin.random.Random.nextInt(100) < 20) {
                    val reply = when (result.action.raw) {
                        "help" -> "Спасибо за помощь. Записал в лог."
                        "lie" -> "Ты что-то недоговариваешь? Ладно."
                        "steal" -> "У меня странное чувство, что мой код уменьшился..."
                        else -> "Принято."
                    }
                    botReactions += "[$targetId] \"$reply\""
                }
                
                val newQuestStats = socialApplied.playerStats + (usedKey to 1) + caughtBurnout
                val newChatLog = (act.botActionsLog + playerMessage + botReactions).takeLast(50)

                val updatedActivity = act.copy(
                    questStats = newQuestStats,
                    botStats = socialApplied.botStats,
                    botActionsLog = newChatLog
                )

                applied = true
                state.copy(
                    flags = socialApplied.flags + extraFlags,
                    activities = state.activities.copy(
                        active = state.activities.active + (activityId to updatedActivity)
                    )
                )
            }
        } catch (e: Exception) {
            return Result.failure(e)
        }

        return if (applied) Result.success(result) else Result.failure(IllegalStateException("Failed to update activity"))
    }
}
