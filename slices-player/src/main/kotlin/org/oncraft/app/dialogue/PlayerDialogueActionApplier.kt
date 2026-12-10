package org.oncraft.app.dialogue

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.dialogue.engine.DialogueActionApplier
import org.oncraft.dialogue.model.DialogueAction
import org.oncraft.player.engine.PlayerEngineAPI

/**
 * Применяет DialogueAction к PlayerEngine.
 * 
 * После удаления mission-model:
 * - StartMission/CompleteMission возвращают Success (no-op)
 * - FailMission возвращает Failure
 */
class PlayerDialogueActionApplier(
    private val playerEngine: PlayerEngineAPI
) : DialogueActionApplier {

    override suspend fun apply(action: DialogueAction, tick: Long): Result<Unit> {
        return when (action) {
            is DialogueAction.GiveCredits ->
                playerEngine.addCredits(action.amount, tick).map { }

            is DialogueAction.TakeCredits ->
                playerEngine.spendCredits(action.amount, tick).map { }

            is DialogueAction.GiveItem ->
                playerEngine.addItem(action.templateId, action.count, tick).map { }

            is DialogueAction.TakeItem ->
                playerEngine.removeItem(action.templateId, action.count, tick).map { }

            is DialogueAction.AddReputation ->
                playerEngine.addReputation(action.factionId, action.delta, tick).map { }

            // Старые миссии удалены — no-op
            is DialogueAction.StartMission ->
                Result.Success(Unit)

            is DialogueAction.CompleteMission ->
                Result.Success(Unit)

            // TODO: ждут инфраструктуры
            is DialogueAction.SetFlag ->
                Result.Success(Unit)   // TODO: flag storage

            is DialogueAction.FailMission ->
                Result.Failure(OnCraftError.DialogueActionFailed(
                    "FailMission not implemented"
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
                Result.Success(Unit)
            }

            is DialogueAction.CompleteActivity -> {
                // TD-21.6-e: склейка через activitySlices.completeTurnIn в Main.kt.
                Result.Success(Unit)
            }
        }
    }
}
