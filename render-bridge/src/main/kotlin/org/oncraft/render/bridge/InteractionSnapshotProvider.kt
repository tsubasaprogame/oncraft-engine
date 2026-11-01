package org.oncraft.render.bridge

import kotlinx.coroutines.CancellationException
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ActivityState
import org.oncraft.activity.model.Reward
import org.oncraft.app.slices.session.activity.ActivitySlices
import org.oncraft.app.slices.session.interaction.ActivityEligibility
import org.oncraft.app.slices.session.interaction.InteractionSession
import org.oncraft.dialogue.engine.DialogueEngineAPI
import org.oncraft.galaxy.engine.GalaxyEngineAPI
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.render.api.RenderActivityStatus
import org.oncraft.render.api.RenderActivitySummary
import org.oncraft.render.api.RenderChoice
import org.oncraft.render.api.RenderDialogue
import org.oncraft.render.api.RenderInteraction
import org.oncraft.render.api.RenderItemReward
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderReward

class InteractionSnapshotProvider(
    private val interactions: InteractionSession,
    private val activities: ActivitySlices,
    private val players: PlayerEngine,
    private val dialogues: DialogueEngineAPI,
    private val galaxy: GalaxyEngineAPI,
    private val activityRegistry: ActivityRegistry,
) {
    private val activityEngine = ActivityEngine(activityRegistry, emptyMap())
    private var cached = RenderInteraction(credits = 0)

    suspend fun refresh(sessionId: String? = null): RenderProtocolError? = try {
        activities.awaitIdle()
        val player = players.current().getOrThrow() as? PlayerState.Active
            ?: error("Player is not active")
        val location = galaxy.current().getOrThrow()
        val activityState = player.group?.stateOf(player.playerId) ?: player.activities
        val dialogue = sessionId?.let(dialogues::getSession)?.let { session ->
            val node = session.dialogue.findNode(session.state.currentNodeId)
                ?: error("Dialogue node not found: ${session.state.currentNodeId}")
            RenderDialogue(
                sessionId = session.sessionId,
                dialogueId = session.dialogueId,
                npcId = session.npcId,
                title = session.dialogue.title,
                speaker = node.speaker,
                body = node.text,
                imageId = null,
                choices = interactions.dialogueChoices(session.sessionId).getOrThrow().map { choice ->
                    RenderChoice(choice.id, choice.text)
                },
                terminal = node.isTerminal,
            )
        }
        val projectedActivities = activityRegistry.all()
            .filter { activity ->
                !activity.hidden && isMember(activity, activityState, location.currentFacilityId)
            }
            .map { activity ->
                projectActivity(activity, activityState, player)
            }
        cached = RenderInteraction(
            credits = player.credits,
            dialogue = dialogue,
            activities = projectedActivities,
        )
        null
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        RenderProtocolError(
            code = "INTERACTION_REFRESH_FAILED",
            message = error.message ?: "Failed to refresh interaction",
        )
    }

    fun current(): RenderInteraction = cached

    private fun isMember(
        activity: Activity,
        state: ActivityState,
        currentFacilityId: String?,
    ): Boolean {
        if (state.isActive(activity.id)) return true
        if (activity.giverFacilityId == null || activity.giverFacilityId != currentFacilityId) return false
        return activity.repeatable || !state.isCompleted(activity.id)
    }

    private suspend fun projectActivity(
        activity: Activity,
        state: ActivityState,
        player: PlayerState.Active,
    ): RenderActivitySummary {
        val active = state.findActive(activity.id)
        val step = active?.let { activity.stepById(it.currentStepId) }
        val eligibility = interactions.activityEligibility(activity.id)
        val choices = if (active == null || step == null) {
            emptyList()
        } else {
            step.choices.mapNotNull { choice ->
                val enabled = activityEngine.isChoiceAvailable(
                    activity = activity,
                    active = active,
                    choice = choice,
                    playerFlags = player.flags,
                    visitedStepsProvider = { stepId -> active.visitCount(stepId) > 0 },
                )
                if (choice.hideIfLocked && !enabled) {
                    null
                } else {
                    RenderChoice(id = choice.id, text = choice.text, enabled = enabled)
                }
            }
        }
        return RenderActivitySummary(
            activityId = activity.id,
            title = activity.title,
            body = activity.description,
            objective = step?.objective?.text,
            status = eligibility.status.toRenderStatus(),
            readyToTurnIn = active?.readyToTurnIn ?: false,
            canAccept = eligibility.canAccept,
            canTurnIn = eligibility.canTurnIn,
            currentStepId = active?.currentStepId,
            progress = active?.progress ?: 0,
            imageId = step?.imageId,
            choices = choices,
            reward = activity.reward.toRenderReward(),
        )
    }

    private fun ActivityEligibility.Status.toRenderStatus(): RenderActivityStatus = when (this) {
        ActivityEligibility.Status.AVAILABLE -> RenderActivityStatus.AVAILABLE
        ActivityEligibility.Status.ACTIVE -> RenderActivityStatus.ACTIVE
        ActivityEligibility.Status.READY_TO_TURN_IN -> RenderActivityStatus.READY_TO_TURN_IN
    }

    private fun Reward.toRenderReward(): RenderReward = RenderReward(
        credits = credits,
        items = items.map { RenderItemReward(it.itemId, it.count) },
        reputation = reputation,
        unlocks = unlocks,
        nextActivityIds = nextActivities,
    )
}
