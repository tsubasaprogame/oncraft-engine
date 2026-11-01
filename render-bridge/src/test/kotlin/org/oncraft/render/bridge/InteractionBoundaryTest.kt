package org.oncraft.render.bridge

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.core.errors.Result
import org.oncraft.render.api.RenderActivityStatus
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InteractionBoundaryTest {
    @Test
    fun `activity command duplicate conflict does not mutate quest state`() = runBlocking {
        val fixture = interactionFixture()
        val boundary = fixture.boundary
        try {
            val accept = RenderCommand(
                commandId = "boundary-accept",
                kind = RenderCommandKind.ACCEPT_ACTIVITY,
                targetId = INTERACTION_QUEST,
            )
            assertIs<Result.Success<*>>(boundary.dispatch(accept))

            val conflict = accept.copy(
                kind = RenderCommandKind.CHOOSE_ACTIVITY,
                choiceId = "go",
            )
            assertIs<Result.Failure>(boundary.dispatch(conflict))
            assertNull(boundary.refresh())

            val quest = boundary.current().activities.single { it.activityId == INTERACTION_QUEST }
            assertEquals("choose", quest.currentStepId)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `activity lifecycle completes through quest session boundary`() = runBlocking {
        val fixture = interactionFixture()
        val boundary = fixture.boundary
        try {
            assertIs<Result.Success<*>>(
                boundary.dispatch(
                    RenderCommand(
                        commandId = "boundary-accept-talk",
                        kind = RenderCommandKind.ACCEPT_ACTIVITY,
                        targetId = INTERACTION_TALK,
                    ),
                ),
            )
            assertIs<Result.Success<*>>(
                boundary.dispatch(
                    RenderCommand(
                        commandId = "boundary-start-dialogue",
                        kind = RenderCommandKind.START_HUB_DIALOGUE,
                    ),
                ),
            )
            assertNull(boundary.refresh())
            val sessionId = assertNotNull(boundary.current().dialogue?.sessionId)
            assertIs<Result.Success<*>>(
                boundary.dispatch(
                    RenderCommand(
                        commandId = "boundary-close-dialogue",
                        kind = RenderCommandKind.CLOSE_DIALOGUE,
                        sessionId = sessionId,
                    ),
                ),
            )
            assertNull(boundary.refresh())
            val ready = boundary.current().activities.single { it.activityId == INTERACTION_TALK }
            assertEquals(RenderActivityStatus.READY_TO_TURN_IN, ready.status)
            assertTrue(ready.canTurnIn)

            assertIs<Result.Success<*>>(
                boundary.dispatch(
                    RenderCommand(
                        commandId = "boundary-turn-in",
                        kind = RenderCommandKind.TURN_IN_ACTIVITY,
                        targetId = INTERACTION_TALK,
                    ),
                ),
            )
            assertNull(boundary.refresh())

            assertTrue(boundary.current().activities.none { it.activityId == INTERACTION_TALK })
            assertEquals(100, boundary.current().credits)
            assertTrue(fixture.player().activities.isCompleted(INTERACTION_TALK))
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `wrong facility rejects quest command without mutation`() = runBlocking {
        val fixture = interactionFixture(initialFacilityId = INTERACTION_OTHER_FACILITY)
        val boundary = fixture.boundary
        try {
            val rejected = boundary.dispatch(
                RenderCommand(
                    commandId = "boundary-wrong-facility",
                    kind = RenderCommandKind.ACCEPT_ACTIVITY,
                    targetId = INTERACTION_QUEST,
                ),
            )

            assertIs<Result.Failure>(rejected)
            assertNull(boundary.refresh())
            assertFalse(fixture.player().activities.isActive(INTERACTION_QUEST))
            assertTrue(boundary.current().activities.none { it.activityId == INTERACTION_QUEST })
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `dialogue identity and projection have one owner`() = runBlocking {
        val fixture = interactionFixture()
        val boundary = fixture.boundary
        try {
            val start = RenderCommand(
                commandId = "boundary-start",
                kind = RenderCommandKind.START_HUB_DIALOGUE,
            )
            assertIs<Result.Success<*>>(boundary.dispatch(start))
            assertNull(boundary.refresh())
            val sessionId = assertNotNull(boundary.current().dialogue?.sessionId)

            assertIs<Result.Success<*>>(
                boundary.dispatch(start.copy(commandId = "boundary-start-again")),
            )
            assertNull(boundary.refresh())
            assertEquals(sessionId, boundary.current().dialogue?.sessionId)

            assertIs<Result.Success<*>>(
                boundary.dispatch(
                    RenderCommand(
                        commandId = "boundary-choose",
                        kind = RenderCommandKind.CHOOSE_DIALOGUE,
                        sessionId = sessionId,
                        choiceId = "advance",
                    ),
                ),
            )
            assertNull(boundary.refresh())
            assertEquals("After", boundary.current().dialogue?.body)

            boundary.invalidateDialogue()
            assertNull(boundary.refresh())
            assertNull(boundary.current().dialogue)
            assertTrue(fixture.dialogues.activeSessions().isEmpty())
        } finally {
            fixture.close()
        }
    }
}
