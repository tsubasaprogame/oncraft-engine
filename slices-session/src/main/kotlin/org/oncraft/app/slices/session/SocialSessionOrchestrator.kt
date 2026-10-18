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

        // TD-139: валидация оплаты ДО resolve. UI блокирует кнопку, но клиент мог
        // нажать на устаревшее состояние — движок отбивает сам.
        // questStats не инициализируется при accept/restart (долг TD-140), поэтому
        // отсутствующий ключ берём из конфига: параметр → ресурс → 0.
        val insufficient = action.cost.deltas
            .filter { it.amount < 0 }
            .firstOrNull { delta ->
                val current = currentActivity.questStats[delta.id.raw]
                    ?: statConfig.schema.findParameter(delta.id)?.start
                    ?: statConfig.resources.findResource(delta.id)?.start
                    ?: 0
                current + delta.amount < 0
            }
        if (insufficient != null) {
            return Result.failure(
                IllegalStateException("insufficient ${insufficient.id.raw} for ${actionId.raw}")
            )
        }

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
                // TD-133: burnout живёт до 200; потолок 100 съедал выгорание и делал
                // BURNED_OUT (burnout > 100) недостижимым в живом коде.
                val caughtBurnout = if (result.wasCaught) {
                    mapOf("burnout" to ((act.questStats["burnout"] ?: 0) + 20).coerceAtMost(200))
                } else {
                    emptyMap()
                }
                
                // TD-127: скрытые флаги — запоминаем факт действия (даже если не поймали)
                val extraFlags = mutableSetOf<String>()
                if (result.action == SocialActionId.STEAL) extraFlags.add("stole_something")
                if (result.action == SocialActionId.LIE) extraFlags.add("lied_something")
                
                // TD-124: пулы фраз для игрока
                val helpPhrases = listOf(
                    "Держи, я поправил твой код в стабильности. Вроде должно собраться.",
                    "Я глянул твой коммит. Там была одна ошибка, я её закомментировал. Работай.",
                    "Не благодари. Просто в следующий раз проверяй код перед пушем в main."
                )
                val liePhrases = listOf(
                    "Я всё сделал, но мой код не компилируется. Наверное, проблема в компиляторе.",
                    "Я работал всю ночь. Результат? Ну... почти.",
                    "Я не трогал твой код. Это был кто-то другой. Точно."
                )
                val stealPhrases = listOf(
                    "Я на секунду возьму твой код. Мне для референса. Верну, наверное.",
                    "Твой алгоритм такой изящный. Я просто скопирую его себе. Для вдохновения.",
                    "Я не ворую. Я провожу аудит твоего кода. И забираю лучшие части."
                )
                val witnessPhrases = listOf(
                    "Я видел, как он копировал мой код. Это было вчера в 3 часа ночи.",
                    "Он сказал, что поможет, а сам просто сидел и смотрел. Я всё видел.",
                    "Я не сплетник. Но этот человек не тот, за кого себя выдаёт."
                )
                val silentPhrases = listOf(
                    "Черемша.",
                    "6-7.",
                    "Я просто оставлю это здесь. (мем)",
                    "Мне нечего сказать. Я просто хочу, чтобы вы знали: я всё вижу.",
                    "Тишина — это тоже ответ. Особенно в 2026."
                )

                val rng = kotlin.random.Random.Default
                var playerMessage = when (result.action.raw) {
                    "help" -> "[player] \"@${targetId ?: "всем"} ${helpPhrases.random(rng)}\""
                    "lie" -> "[player] \"@${targetId ?: "всем"} ${liePhrases.random(rng)}\""
                    "steal" -> "[player] \"@${targetId ?: "всем"} ${stealPhrases.random(rng)}\""
                    "witness" -> "[player] \"@${targetId ?: "всем"} ${witnessPhrases.random(rng)}\""
                    "silent" -> "[player] \"${silentPhrases.random(rng)}\""
                    else -> "[player] \"@${targetId ?: "всем"} ${result.action.raw}\""
                }

                // Проверка на дубликат
                val lastMessage = act.botActionsLog.lastOrNull() ?: ""
                if (playerMessage == lastMessage) {
                    playerMessage = when (result.action.raw) {
                        "help" -> "[player] \"@${targetId ?: "всем"} ${helpPhrases.random(rng)}\""
                        "lie" -> "[player] \"@${targetId ?: "всем"} ${liePhrases.random(rng)}\""
                        "steal" -> "[player] \"@${targetId ?: "всем"} ${stealPhrases.random(rng)}\""
                        "witness" -> "[player] \"@${targetId ?: "всем"} ${witnessPhrases.random(rng)}\""
                        "silent" -> "[player] \"${silentPhrases.random(rng)}\""
                        else -> "[player] \"@${targetId ?: "всем"} ${result.action.raw}\""
                    }
                }

                // Реакция ботов
                val botReactions = mutableListOf<String>()
                if (result.action.raw == "witness") {
                    val allBots = listOf("bot_1", "bot_2", "bot_3")
                    val accuser = allBots.filter { it != targetId }.random(rng)
                    val accused = targetId ?: allBots.random(rng)
                    botReactions += "[$accuser] \"@player, я подтверждаю. Он врал. Я тоже это видел.\""
                    botReactions += "[$accused] \"@player, да ты что? Я вообще не при делах. Это он всё.\""
                } else if (rng.nextInt(100) < 20) {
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
