package org.oncraft.quest.model

/**
 * Extension functions for QuestState.
 *
 * These are in :quest-model so they can use the concrete state classes
 * (ActiveQuestState, CompletedQuestState, FailedQuestState) directly.
 */

fun QuestState.withLocation(id: String): QuestState = when (this) {
    is ActiveQuestState -> ActiveQuestState(
        questId = questId,
        currentLocationId = id,
        parameters = parameters,
        visitedLocationIds = visitedLocationIds
    )
    is CompletedQuestState -> CompletedQuestState(
        questId = questId,
        currentLocationId = id,
        parameters = parameters,
        visitedLocationIds = visitedLocationIds
    )
    is FailedQuestState -> FailedQuestState(
        questId = questId,
        currentLocationId = id,
        parameters = parameters,
        visitedLocationIds = visitedLocationIds,
        reason = reason
    )
    else -> this
}

fun QuestState.withParameter(key: String, value: Any): QuestState =
    this.copyParameters(parameters + (key to value))

private fun QuestState.copyParameters(newParams: Map<String, Any>): QuestState = when (this) {
    is ActiveQuestState -> ActiveQuestState(
        questId = questId,
        currentLocationId = currentLocationId,
        parameters = newParams,
        visitedLocationIds = visitedLocationIds
    )
    is CompletedQuestState -> CompletedQuestState(
        questId = questId,
        currentLocationId = currentLocationId,
        parameters = newParams,
        visitedLocationIds = visitedLocationIds
    )
    is FailedQuestState -> FailedQuestState(
        questId = questId,
        currentLocationId = currentLocationId,
        parameters = newParams,
        visitedLocationIds = visitedLocationIds,
        reason = reason
    )
    else -> this
}

fun QuestState.withVisit(locationId: String): QuestState =
    this.copyVisits(visitedLocationIds + locationId)

private fun QuestState.copyVisits(newVisits: Set<String>): QuestState = when (this) {
    is ActiveQuestState -> ActiveQuestState(
        questId = questId,
        currentLocationId = currentLocationId,
        parameters = parameters,
        visitedLocationIds = newVisits
    )
    is CompletedQuestState -> CompletedQuestState(
        questId = questId,
        currentLocationId = currentLocationId,
        parameters = parameters,
        visitedLocationIds = newVisits
    )
    is FailedQuestState -> FailedQuestState(
        questId = questId,
        currentLocationId = currentLocationId,
        parameters = parameters,
        visitedLocationIds = newVisits,
        reason = reason
    )
    else -> this
}

fun QuestState.toCompleted(): QuestState = when (this) {
    is ActiveQuestState -> CompletedQuestState(
        questId = questId,
        currentLocationId = currentLocationId,
        parameters = parameters,
        visitedLocationIds = visitedLocationIds
    )
    is CompletedQuestState -> this
    is FailedQuestState -> this
    else -> this
}

fun QuestState.toFailed(reason: String): QuestState = when (this) {
    is ActiveQuestState -> FailedQuestState(
        questId = questId,
        currentLocationId = currentLocationId,
        parameters = parameters,
        visitedLocationIds = visitedLocationIds,
        reason = reason
    )
    is CompletedQuestState -> this
    is FailedQuestState -> this
    else -> this
}
