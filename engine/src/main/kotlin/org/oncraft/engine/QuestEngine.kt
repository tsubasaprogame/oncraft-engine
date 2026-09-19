package org.oncraft.engine

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.engine.action.EngineException
import org.oncraft.engine.action.QuestActionRegistry
import org.oncraft.engine.executor.ConditionChecker
import org.oncraft.engine.executor.TransitionExecutor
import org.oncraft.engine.formula.StateFormulaContext
import org.oncraft.formula.Formula
import org.oncraft.formula.FormulaContext
import org.oncraft.formula.Value
import org.oncraft.engine.loader.QuestLoader
import org.oncraft.quest.model.ActiveQuestState
import org.oncraft.quest.model.toCompleted
import org.oncraft.quest.model.toFailed
import org.oncraft.quest.model.withVisit
import org.oncraft.quest.model.Quest
import org.oncraft.quest.model.QuestEngineAPI
import org.oncraft.quest.model.QuestState
import org.oncraft.quest.model.Transition
import org.oncraft.event.model.EventBus
import org.oncraft.event.model.EventFactory
import org.oncraft.event.model.QuestStartedEvent
import org.oncraft.event.model.QuestCompletedEvent
import org.oncraft.event.model.QuestFailedEvent
import org.oncraft.event.model.LocationEnteredEvent
import org.oncraft.event.model.TransitionChosenEvent

/**
 * QuestEngine — реализация QuestEngineAPI.
 *
 * NOTE: currentState как var не потокобезопасно. Для CLI ок, для сети/ИИ
 * позже заменим на Mutex из корутин.
 */
class QuestEngine(
    private val loader: QuestLoader,
    private val registry: QuestActionRegistry,
    private val formulaFacade: (String, FormulaContext) -> Value,
    private val eventBus: EventBus? = null
) : QuestEngineAPI {

    private var currentQuest: Quest? = null
    private var currentState: QuestState? = null

    private val conditionChecker = ConditionChecker(formulaFacade)
    private val executor = TransitionExecutor(registry, conditionChecker, formulaFacade)

    override fun currentQuestSync(): Quest? = currentQuest

    override suspend fun start(quest: Quest): Result<QuestState> {
        val startLocation = quest.locations[quest.startLocationId]
            ?: return Result.Failure(EngineException("Start location not found"))

        val initialParams = quest.parameters.associate { it.id to it.initialValue }

        val state: QuestState = ActiveQuestState(
            questId = quest.id,
            currentLocationId = startLocation.id,
            parameters = initialParams,
            visitedLocationIds = setOf(startLocation.id)
        )

        // onEnterActions стартовой локации
        var s = state
        startLocation.onEnterActions.forEach { actionId ->
            s = registry.execute(actionId, s)
        }

        currentQuest = quest
        currentState = s

        eventBus?.publish(QuestStartedEvent(
            eventId = EventFactory.nextId(),
            timestampMs = EventFactory.now(),
            questId = quest.id,
            title = quest.title
        ))
        eventBus?.publish(LocationEnteredEvent(
            eventId = EventFactory.nextId(),
            timestampMs = EventFactory.now(),
            questId = quest.id,
            locationId = startLocation.id,
            locationTitle = startLocation.title
        ))

        return Result.Success(s)
    }

    override suspend fun current(): Result<QuestState> =
        currentState?.let { Result.Success(it) }
            ?: Result.Failure(EngineException("No active quest"))

    override suspend fun currentQuest(): Result<Quest?> =
        Result.Success(currentQuest)

    override suspend fun availableTransitions(): Result<List<Transition>> {
        val state = currentState ?: return Result.Failure(EngineException("No active quest"))
        val quest = currentQuest ?: return Result.Failure(EngineException("No active quest"))

        val loc = quest.locations[state.currentLocationId]
            ?: return Result.Failure(EngineException("Location not found"))

        val ctx = StateFormulaContext(state)
        val available = loc.transitions.filter { t ->
            !t.hidden && try {
                conditionChecker.checkAll(t.conditions, ctx)
            } catch (e: OnCraftError) {
                false
            }
        }
        return Result.Success(available)
    }

    override suspend fun choose(transitionId: String): Result<QuestState> {
        val state = currentState ?: return Result.Failure(EngineException("No active quest"))
        val quest = currentQuest ?: return Result.Failure(EngineException("No active quest"))

        if (state !is ActiveQuestState) {
            return Result.Failure(EngineException("Quest is not active"))
        }

        val loc = quest.locations[state.currentLocationId]
            ?: return Result.Failure(EngineException("Location not found"))

        val transition = loc.transitions.find { it.id == transitionId }
            ?: return Result.Failure(EngineException("Transition not found: $transitionId"))

        val targetLocation = quest.locations[transition.targetLocationId]
            ?: return Result.Failure(EngineException("Target location not found"))

        return try {
            val oldLocationId = state.currentLocationId
            val newState = executor.execute(state, quest, transition, targetLocation)
            currentState = newState

            eventBus?.publish(TransitionChosenEvent(
                eventId = EventFactory.nextId(),
                timestampMs = EventFactory.now(),
                questId = quest.id,
                transitionId = transitionId,
                fromLocationId = oldLocationId,
                toLocationId = newState.currentLocationId
            ))
            eventBus?.publish(LocationEnteredEvent(
                eventId = EventFactory.nextId(),
                timestampMs = EventFactory.now(),
                questId = quest.id,
                locationId = newState.currentLocationId,
                locationTitle = targetLocation.title
            ))

            when (newState) {
                is org.oncraft.quest.model.CompletedQuestState -> {
                    eventBus?.publish(QuestCompletedEvent(
                        eventId = EventFactory.nextId(),
                        timestampMs = EventFactory.now(),
                        questId = quest.id,
                        locationCount = (currentState as? org.oncraft.quest.model.ActiveQuestState)
                            ?.visitedLocationIds?.size ?: 0
                    ))
                }
                is org.oncraft.quest.model.FailedQuestState -> {
                    eventBus?.publish(QuestFailedEvent(
                        eventId = EventFactory.nextId(),
                        timestampMs = EventFactory.now(),
                        questId = quest.id,
                        reason = newState.reason
                    ))
                }
                is org.oncraft.quest.model.ActiveQuestState -> { /* ongoing */ }
            }

            Result.Success(newState)
        } catch (e: EngineException) {
            Result.Failure(e)
        }
    }

    override suspend fun restore(quest: Quest, state: QuestState): Result<QuestState> {
        currentQuest = quest
        currentState = state
        return Result.Success(state)
    }
}
