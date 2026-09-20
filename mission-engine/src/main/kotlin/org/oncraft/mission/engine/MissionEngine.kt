package org.oncraft.mission.engine

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.event.model.FacilityEnteredEvent
import org.oncraft.event.model.GameEvent
import org.oncraft.event.model.ItemAddedEvent
import org.oncraft.event.model.PlanetLandedEvent
import org.oncraft.event.model.QuestCompletedEvent
import org.oncraft.event.model.SystemJumpedEvent
import org.oncraft.mission.model.Mission
import org.oncraft.mission.model.MissionLog
import org.oncraft.mission.model.MissionObjective
import org.oncraft.mission.model.MissionState

/**
 * Движок миссий.
 *
 * Управляет MissionLog, подписывается на события через progress().
 * Проверка prerequisites — через PlayerProgress (абстракция).
 *
 * Иммутабельный: каждый вызов progress/accept/complete обновляет
 * внутренний log и возвращает новый.
 */
class MissionEngine(
    private val registry: MissionRegistry
) : MissionEngineAPI {

    private var currentLog: MissionLog = MissionLog.EMPTY

    override fun log(): MissionLog = currentLog

    override fun restore(log: MissionLog) {
        currentLog = log
    }

    override fun availableAt(
        systemId: String,
        planetId: String,
        facilityId: String,
        progress: PlayerProgress
    ): List<Mission> {
        return registry.byGiver(systemId, planetId, facilityId).filter { mission ->
            !currentLog.isActive(mission.id)
                && (mission.repeatable || !currentLog.isCompleted(mission.id))
                && canAccept(mission, progress)
        }
    }

    override fun accept(missionId: String, progress: PlayerProgress): Result<MissionLog> {
        val mission = registry.get(missionId)
            ?: return Result.Failure(OnCraftError.MissionNotFound("Mission not found: $missionId"))

        if (currentLog.isActive(missionId)) {
            return Result.Failure(
                OnCraftError.MissionAlreadyAccepted("Mission already active: $missionId")
            )
        }
        if (currentLog.isCompleted(missionId)) {
            return Result.Failure(
                OnCraftError.MissionAlreadyAccepted("Mission already completed: $missionId")
            )
        }
        if (!canAccept(mission, progress)) {
            return Result.Failure(
                OnCraftError.MissionPrerequisiteNotMet(
                    "Prerequisites not met for: $missionId"
                )
            )
        }

        currentLog = currentLog.withActive(MissionState.Active(mission))
        return Result.Success(currentLog)
    }

    override fun progress(event: GameEvent): MissionLog {
        var updated = currentLog

        currentLog.active.forEach { active ->
            val newActive = applyEventToActive(active, event)
            if (newActive != null) {
                updated = updated.updateActive(newActive)
            }
        }

        currentLog = updated
        return currentLog
    }

    override fun complete(missionId: String): Result<MissionLog> {
        val active = currentLog.findActive(missionId)
            ?: return Result.Failure(
                OnCraftError.MissionNotFound("Mission not active: $missionId")
            )

        if (!active.allObjectivesDone) {
            return Result.Failure(
                OnCraftError.MissionNotComplete(
                    "Mission $missionId: not all objectives done"
                )
            )
        }

        currentLog = currentLog.complete(missionId)
        return Result.Success(currentLog)
    }

    // ---- private ----

    /**
     * Objectives должны выполняться последовательно.
     * Все objectives ДО указанного должны быть done.
     */
    private fun canMarkObjective(
        active: MissionState.Active,
        obj: MissionObjective
    ): Boolean {
        val idx = active.mission.objectives.indexOf(obj)
        if (idx <= 0) return true
        return active.mission.objectives.subList(0, idx).all { it.done }
    }

    private fun canAccept(mission: Mission, progress: PlayerProgress): Boolean {
        return mission.prerequisites.all { prereq ->
            when (prereq) {
                is org.oncraft.mission.model.MissionPrerequisite.HasItem -> {
                    (progress.items[prereq.templateId] ?: 0) >= prereq.count
                }
                is org.oncraft.mission.model.MissionPrerequisite.HasReputation -> {
                    (progress.reputation[prereq.factionId] ?: 0) >= prereq.minValue
                }
                is org.oncraft.mission.model.MissionPrerequisite.CompletedMission -> {
                    prereq.missionId in progress.completedMissionIds
                }
            }
        }
    }

    /**
     * Применить событие к одному Active. Возвращает обновлённый Active
     * или null если изменений нет.
     */
    private fun applyEventToActive(
        active: MissionState.Active,
        event: GameEvent
    ): MissionState.Active? {
        return when (event) {
            is SystemJumpedEvent -> {
                val obj = active.mission.objectives.firstOrNull {
                    it is MissionObjective.VisitSystem
                        && it.systemId == event.toSystemId
                        && !it.done
                        && canMarkObjective(active, it)
                }
                if (obj != null) active.markObjectiveDone(obj.id) else null
            }
            is PlanetLandedEvent -> {
                val obj = active.mission.objectives.firstOrNull {
                    it is MissionObjective.VisitPlanet
                        && it.planetId == event.planetId
                        && !it.done
                        && canMarkObjective(active, it)
                }
                if (obj != null) active.markObjectiveDone(obj.id) else null
            }
            is FacilityEnteredEvent -> {
                val obj = active.mission.objectives.firstOrNull {
                    it is MissionObjective.VisitFacility
                        && it.facilityId == event.facilityId
                        && !it.done
                        && canMarkObjective(active, it)
                }
                if (obj != null) active.markObjectiveDone(obj.id) else null
            }
            is ItemAddedEvent -> {
                val obj = active.mission.objectives.firstOrNull {
                    it is MissionObjective.CollectItem
                        && it.templateId == event.itemId
                        && event.newTotal >= it.count
                        && !it.done
                        && canMarkObjective(active, it)
                }
                if (obj != null) active.markObjectiveDone(obj.id) else null
            }
            is QuestCompletedEvent -> {
                val obj = active.mission.objectives.firstOrNull {
                    ((it is MissionObjective.CompleteQuest && it.questId == event.questId)
                        || (it is MissionObjective.CompleteQuestChain && it.questIds.contains(event.questId)))
                        && !it.done
                        && canMarkObjective(active, it)
                }
                if (obj != null) active.markQuestObjectiveDone(event.questId)
                    .takeIf { it != active }
                else null
            }
            else -> null
        }
    }
}
