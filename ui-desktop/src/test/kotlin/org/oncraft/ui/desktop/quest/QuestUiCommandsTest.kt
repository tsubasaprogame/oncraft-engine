package org.oncraft.ui.desktop.quest

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.session.api.quest.QuestCommand
import org.oncraft.session.api.quest.QuestOutcome
import org.oncraft.session.api.quest.QuestRejection
import org.oncraft.session.api.quest.QuestSession
import org.oncraft.session.api.quest.QuestSnapshot
import org.oncraft.session.api.quest.QuestStatus
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QuestUiCommandsTest {

    @Test
    fun `helper reads current revision and creates accept command`() = runBlocking {
        val session = FakeQuestSession(revision = 41L)
        val outcome = session.dispatchAtCurrentRevision("corelib") { id, activity, revision ->
            QuestCommand.Accept(id, activity, revision)
        }
        assertTrue(outcome.accepted)
        val command = session.commands.single() as QuestCommand.Accept
        assertEquals("corelib", command.activityId)
        assertEquals(41L, command.expectedRevision)
        assertTrue(command.commandId.startsWith("evt-"))
    }

    @Test
    fun `helper returns stale rejection without retrying command`() = runBlocking {
        val session = FakeQuestSession(
            revision = 7L,
            outcome = QuestOutcome("stale", false, 8L, QuestRejection.STALE_REVISION),
        )
        val outcome = session.dispatchAtCurrentRevision("corelib") { id, activity, revision ->
            QuestCommand.Abandon(id, activity, revision)
        }
        assertFalse(outcome.accepted)
        assertEquals(QuestRejection.STALE_REVISION, outcome.rejection)
        assertEquals(1, session.commands.size)
    }

    private class FakeQuestSession(
        revision: Long,
        private val outcome: QuestOutcome = QuestOutcome("ok", true, revision + 1),
    ) : QuestSession {
        private val current = QuestSnapshot(
            activityId = "corelib",
            revision = revision,
            status = QuestStatus.ACTIVE,
            currentStepId = "d0_prologue",
            questStats = emptyMap(),
            stringStats = emptyMap(),
            flags = emptySet(),
            credits = 0L,
            choices = emptyList(),
        )
        val commands = mutableListOf<QuestCommand>()

        override suspend fun dispatch(command: QuestCommand): QuestOutcome {
            commands += command
            return outcome.copy(commandId = command.commandId)
        }

        override suspend fun snapshot(activityId: String): QuestSnapshot =
            current.copy(activityId = activityId)
    }
}
