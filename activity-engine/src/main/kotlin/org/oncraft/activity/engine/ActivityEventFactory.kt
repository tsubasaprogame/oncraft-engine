package org.oncraft.activity.engine

import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.Reward
import org.oncraft.event.model.ActivityAbandonedEvent
import org.oncraft.event.model.ActivityCompletedEvent
import org.oncraft.event.model.ActivityReadyToTurnInEvent
import org.oncraft.event.model.ActivityStartedEvent
import org.oncraft.event.model.ActivityStepCompletedEvent
import org.oncraft.event.model.EventFactory

/**
 * TD-21: фабрика Activity-событий.
 *
 * Pure factory — без side effects. ActivityEngine использует
 * для формирования publishedEvents.
 */
object ActivityEventFactory {

    fun started(
        playerId: String,
        activity: Activity,
        tick: Long,
    ): ActivityStartedEvent = ActivityStartedEvent(
        eventId = EventFactory.nextId(),
        timestampMs = EventFactory.at(tick),
        playerId = playerId,
        activityId = activity.id,
        title = activity.title,
    )

    fun stepCompleted(
        playerId: String,
        activityId: String,
        stepId: String,
        nextStepId: String?,
        tick: Long,
    ): ActivityStepCompletedEvent = ActivityStepCompletedEvent(
        eventId = EventFactory.nextId(),
        timestampMs = EventFactory.at(tick),
        playerId = playerId,
        activityId = activityId,
        stepId = stepId,
        nextStepId = nextStepId,
    )

    fun completed(
        playerId: String,
        activity: Activity,
        reward: Reward,
        tick: Long,
    ): ActivityCompletedEvent = ActivityCompletedEvent(
        eventId = EventFactory.nextId(),
        timestampMs = EventFactory.at(tick),
        playerId = playerId,
        activityId = activity.id,
        creditsReward = reward.credits,
    )

    fun abandoned(
        playerId: String,
        activityId: String,
        tick: Long,
    ): ActivityAbandonedEvent = ActivityAbandonedEvent(
        eventId = EventFactory.nextId(),
        timestampMs = EventFactory.at(tick),
        playerId = playerId,
        activityId = activityId,
    )

    fun readyToTurnIn(
        playerId: String,
        activityId: String,
        giverId: String?,
        tick: Long,
    ): ActivityReadyToTurnInEvent = ActivityReadyToTurnInEvent(
        eventId = EventFactory.nextId(),
        timestampMs = EventFactory.at(tick),
        playerId = playerId,
        activityId = activityId,
        giverId = giverId,
    )

    /**
     * TD-21.2: activity предложена игроку (source PLANET / EVENT).
     * Публикуется при auto-accept из события.
     */
    fun offered(
        playerId: String,
        activity: Activity,
        sourceId: String? = null,
        tick: Long,
    ): org.oncraft.event.model.ActivityOfferedEvent =
        org.oncraft.event.model.ActivityOfferedEvent(
            eventId = org.oncraft.event.model.EventFactory.nextId(),
            timestampMs = org.oncraft.event.model.EventFactory.at(tick),
            playerId = playerId,
            activityId = activity.id,
            source = activity.source.name,
            sourceId = sourceId,
        )
}
