package org.oncraft.app.dialogue

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.dialogue.engine.DialogueActionApplier
import org.oncraft.dialogue.model.DialogueAction
import org.oncraft.mission.engine.MissionEngine
import org.oncraft.mission.engine.PlayerProgress
import org.oncraft.player.engine.PlayerEngineAPI

/**
 * Применяет DialogueAction к PlayerEngine + MissionEngine.
 *
 * Реализовано 8 из 13 типов. Остальные (SetFlag, FailMission, TriggerEvent,
 * ModifyShipStat, AddSkill, UnlockSystem) — TODO, ждут своей инфраструктуры.
 */
class PlayerDialogueActionApplier(
    private val playerEngine: PlayerEngineAPI,
    private val missionEngine: MissionEngine
) : DialogueActionApplier {

    override suspend fun apply(action: DialogueAction): Result<Unit> {
        return when (action) {
            is DialogueAction.GiveCredits ->
                playerEngine.addCredits(action.amount).map { }

            is DialogueAction.TakeCredits ->
                playerEngine.spendCredits(action.amount).map { }

            is DialogueAction.GiveItem ->
                playerEngine.addItem(action.templateId, action.count).map { }

            is DialogueAction.TakeItem ->
                playerEngine.removeItem(action.templateId, action.count).map { }

            is DialogueAction.AddReputation ->
                playerEngine.addReputation(action.factionId, action.delta).map { }

            is DialogueAction.StartMission ->
                missionEngine.accept(action.missionId, PlayerProgress.EMPTY).map { }

            is DialogueAction.CompleteMission ->
                missionEngine.complete(action.missionId).map { }

            // TODO: ждут инфраструктуры
            is DialogueAction.SetFlag ->
                Result.Success(Unit)   // TODO: flag storage

            is DialogueAction.FailMission ->
                Result.Failure(OnCraftError.DialogueActionFailed(
                    "FailMission not implemented yet: ${action.missionId}"
                ))

            is DialogueAction.TriggerEvent ->
                Result.Success(Unit)   // TODO: custom GameEvent

            is DialogueAction.ModifyShipStat ->
                Result.Success(Unit)   // TODO: ship stats

            is DialogueAction.AddSkill ->
                Result.Success(Unit)   // TODO: skills

            is DialogueAction.UnlockSystem ->
                Result.Success(Unit)   // TODO: galaxy unlock

            is DialogueAction.StartActivity -> {
                // TD-21.6-e: склейка через activitySlices.accept в Main.kt.
                // Applier намеренно не обрабатывает — граница слоёв.
                Result.Success(Unit)
            }

            is DialogueAction.CompleteActivity -> {
                // TD-21.6-e: склейка через activitySlices.completeTurnIn в Main.kt.
                Result.Success(Unit)
            }
        }
    }
}
