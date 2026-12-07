package org.oncraft.social.engine

import kotlin.random.Random
import org.oncraft.event.model.CaughtLyingEvent
import org.oncraft.event.model.CaughtStealingEvent
import org.oncraft.event.model.EventBus
import org.oncraft.event.model.SocialActionAppliedEvent
import org.oncraft.social.model.SocialActionSpec
import org.oncraft.social.model.SocialConfig
import org.oncraft.stat.model.StatId

/**
 * Оркестратор social-действия.
 *
 * Связывает :social-engine с :event-model:
 *   - собирает candidateIds через provider (актуальный список каждый раз);
 *   - вызывает SocialEngine.resolve;
 *   - публикует события (action_applied всегда, caught_* при поимке);
 *   - возвращает SocialResult вызывающему.
 *
 * НЕ применяет дельты к PlayerState — это ответственность слоя
 * :slices-session. Adapter не знает, где хранятся questStats/botStats/flags.
 *
 * Stateless. EventBus передаётся в конструктор, не подписывается на него.
 * Публикует синхронно — по правилам InMemoryEventBus.
 */
class SocialAdapter(
    private val eventBus: EventBus,
    private val candidateProvider: () -> List<String>
) {

    /**
     * Разрешить действие и опубликовать события.
     *
     * @param action      spec действия из SocialConfig
     * @param actorId     кто выполняет
     * @param targetId    на кого (null для target-free действий)
     * @param activeStats активные параметры в детерминированном порядке
     * @param config      полный SocialConfig
     * @param systemId    система (для событий reputation)
     * @param tick        игровой тик
     * @param rng         seeded RNG
     *
     * @return SocialResult — применяет caller
     */
    fun resolve(
        action: SocialActionSpec,
        actorId: String,
        targetId: String?,
        activeStats: List<StatId>,
        config: SocialConfig,
        systemId: String?,
        tick: Long,
        rng: Random
    ): SocialResult {
        val candidates = candidateProvider()
        val result = SocialEngine.resolve(
            action = action,
            config = config,
            activeStats = activeStats,
            candidateWitnessIds = candidates,
            actorId = actorId,
            targetId = targetId,
            systemId = systemId,
            atTick = tick,
            rng = rng
        )

        // Всегда: applied
        eventBus.publish(
            SocialActionAppliedEvent(
                eventId = org.oncraft.event.model.EventFactory.nextId(),
                timestampMs = org.oncraft.event.model.EventFactory.at(tick),
                actorId = result.actorId,
                targetId = result.targetId,
                actionId = result.action.raw,
                systemId = systemId,
                atTick = result.atTick,
                wasCaught = result.wasCaught,
                caughtFlag = result.caughtFlag
            )
        )

        // При поимке: специфичное событие
        if (result.wasCaught) {
            when (result.caughtFlag) {
                "caught_lying" -> eventBus.publish(
                    CaughtLyingEvent(
                        eventId = org.oncraft.event.model.EventFactory.nextId(),
                        timestampMs = org.oncraft.event.model.EventFactory.at(tick),
                        actorId = result.actorId,
                        targetId = result.targetId,
                        systemId = systemId,
                        atTick = result.atTick,
                        witnesses = result.witnesses
                    )
                )
                "caught_stealing" -> eventBus.publish(
                    CaughtStealingEvent(
                        eventId = org.oncraft.event.model.EventFactory.nextId(),
                        timestampMs = org.oncraft.event.model.EventFactory.at(tick),
                        actorId = result.actorId,
                        targetId = result.targetId,
                        systemId = systemId,
                        atTick = result.atTick,
                        witnesses = result.witnesses
                    )
                )
                else -> {
                    // Неизвестный caughtFlag — это конфиг-ошибка.
                    // Событие applied уже опубликовано, специфичного нет.
                    // Не крашим (правило проекта): пусть диагностика ловит.
                }
            }
        }

        return result
    }
}
