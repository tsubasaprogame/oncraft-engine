package org.oncraft.app.slices.session.quest

import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.activity.engine.ItemChecker
import org.oncraft.activity.model.ActiveActivity
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.app.source.FileActivitySource
import org.oncraft.app.slices.session.activity.ActivitySlices
import org.oncraft.core.errors.Result
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.inventory.model.Inventory
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.session.api.quest.QuestCommand
import org.oncraft.session.api.quest.QuestOutcome
import org.oncraft.session.api.quest.QuestRejection
import org.oncraft.session.api.quest.QuestSession
import org.oncraft.session.api.quest.QuestStatus
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuestSessionContractTest {

    @Test
    fun `commands revisions duplicates and snapshots share one boundary`() = runBlocking {
        val fixture = fixture(loadActivity())

        try {
            val initial = fixture.quests.snapshot(ACTIVITY_ID)
            assertEquals(0L, initial.revision)
            assertEquals(QuestStatus.NOT_STARTED, initial.status)
            assertNull(initial.currentStepId)
            assertTrue(initial.choices.isEmpty())

            val accept = QuestCommand.Accept(
                commandId = "accept-1",
                activityId = ACTIVITY_ID,
                expectedRevision = initial.revision,
            )
            val accepted = dispatch(fixture.quests, accept)
            assertNull(accepted.rejection)
            assertTrue(accepted.revision > initial.revision)

            val afterAccept = fixture.quests.snapshot(ACTIVITY_ID)
            assertEquals(accepted.revision, afterAccept.revision)
            assertEquals(QuestStatus.ACTIVE, afterAccept.status)
            assertEquals("briefing", afterAccept.currentStepId)
            assertEquals(5, afterAccept.questStats["paperwork"])
            val askMore = afterAccept.choices.first { it.id == "ask_more" }
            assertEquals("AUTO", askMore.kind)
            assertTrue(askMore.available)
            assertFalse(askMore.hideIfLocked)

            assertEquals(accepted, fixture.quests.dispatch(accept))
            assertEquals(afterAccept, fixture.quests.snapshot(ACTIVITY_ID))

            val stale = fixture.quests.dispatch(
                QuestCommand.Choose(
                    commandId = "stale-choice",
                    activityId = ACTIVITY_ID,
                    expectedRevision = initial.revision,
                    choiceId = "take_job",
                )
            )
            assertFalse(stale.accepted)
            assertEquals(QuestRejection.STALE_REVISION, stale.rejection)
            assertEquals(afterAccept.revision, stale.revision)
            assertEquals(afterAccept, fixture.quests.snapshot(ACTIVITY_ID))

            val conflict = fixture.quests.dispatch(
                QuestCommand.Choose(
                    commandId = accept.commandId,
                    activityId = ACTIVITY_ID,
                    expectedRevision = accepted.revision,
                    choiceId = "take_job",
                )
            )
            assertFalse(conflict.accepted)
            assertEquals(QuestRejection.DUPLICATE_CONFLICT, conflict.rejection)
            assertEquals(afterAccept, fixture.quests.snapshot(ACTIVITY_ID))

            val chosen = dispatch(
                fixture.quests,
                QuestCommand.Choose(
                    commandId = "choose-ask-more",
                    activityId = ACTIVITY_ID,
                    expectedRevision = accepted.revision,
                    choiceId = "ask_more",
                ),
            )
            assertTrue(chosen.revision > accepted.revision)
            val afterChoice = fixture.quests.snapshot(ACTIVITY_ID)
            assertEquals(chosen.revision, afterChoice.revision)
            assertEquals("briefing", afterChoice.currentStepId)

            val rejected = fixture.quests.dispatch(
                QuestCommand.Choose(
                    commandId = "missing-choice",
                    activityId = ACTIVITY_ID,
                    expectedRevision = chosen.revision,
                    choiceId = "does_not_exist",
                )
            )
            assertFalse(rejected.accepted)
            assertEquals(QuestRejection.COMMAND_REJECTED, rejected.rejection)
            assertEquals(afterChoice, fixture.quests.snapshot(ACTIVITY_ID))
        } finally {
            fixture.slices.close()
        }
    }

    @Test
    fun `lifecycle commands preserve revision and snapshot guarantees`() = runBlocking {
        val fixture = fixture(loadActivity())
        try {
            val initial = fixture.quests.snapshot(ACTIVITY_ID)
            dispatch(
                fixture.quests,
                QuestCommand.Accept("lifecycle-accept", ACTIVITY_ID, initial.revision),
            )
            val accepted = fixture.quests.snapshot(ACTIVITY_ID)
            assertTrue(accepted.tracked)
            assertFalse(accepted.readyToTurnIn)

            val tracked = dispatch(
                fixture.quests,
                QuestCommand.ToggleTracked("lifecycle-track", ACTIVITY_ID, accepted.revision),
            )
            assertTrue(tracked.revision > accepted.revision)
            assertFalse(fixture.quests.snapshot(ACTIVITY_ID).tracked)

            val abandoned = dispatch(
                fixture.quests,
                QuestCommand.Abandon("lifecycle-abandon", ACTIVITY_ID, tracked.revision),
            )
            assertTrue(abandoned.revision > tracked.revision)
            assertEquals(QuestStatus.NOT_STARTED, fixture.quests.snapshot(ACTIVITY_ID).status)

            val restarted = dispatch(
                fixture.quests,
                QuestCommand.Restart("lifecycle-restart", ACTIVITY_ID, abandoned.revision),
            )
            val afterRestart = fixture.quests.snapshot(ACTIVITY_ID)
            assertTrue(restarted.revision > abandoned.revision)
            assertEquals(QuestStatus.ACTIVE, afterRestart.status)
            assertFalse(afterRestart.tracked)

            val rejected = fixture.quests.dispatch(
                QuestCommand.CompleteTurnIn(
                    commandId = "lifecycle-turn-in-too-early",
                    activityId = ACTIVITY_ID,
                    expectedRevision = afterRestart.revision,
                )
            )
            assertFalse(rejected.accepted)
            assertEquals(QuestRejection.COMMAND_REJECTED, rejected.rejection)
            assertEquals(afterRestart, fixture.quests.snapshot(ACTIVITY_ID))
        } finally {
            fixture.slices.close()
        }
    }

    @Test
    fun `toggle tracking preserves an interleaved write and advances its revision`() = runBlocking {
        val fixture = fixture(loadActivity())
        try {
            val initial = fixture.quests.snapshot(ACTIVITY_ID)
            dispatch(
                fixture.quests,
                QuestCommand.Accept("interleaved-accept", ACTIVITY_ID, initial.revision),
            )
            val accepted = fixture.quests.snapshot(ACTIVITY_ID)
            val interleavedFlag = "interleaved-write"
            var interleaved = false

            // Interleave after toggleTracked captures currentState, before its updateActive transform.
            fixture.playerEngine.updateActive { state ->
                val active = state.activities.active
                val interleavingActive = object : Map<String, ActiveActivity> by active {
                    override fun get(key: String): ActiveActivity? {
                        if (!interleaved) {
                            interleaved = true
                            runBlocking {
                                fixture.playerEngine.updateActive { latest ->
                                    latest.copy(
                                        flags = latest.flags + interleavedFlag,
                                        version = latest.version + 1,
                                    )
                                }
                            }
                        }
                        return active[key]
                    }
                }
                state.copy(activities = state.activities.copy(active = interleavingActive))
            }

            val tracked = dispatch(
                fixture.quests,
                QuestCommand.ToggleTracked("interleaved-track", ACTIVITY_ID, accepted.revision),
            )
            val afterToggle = fixture.quests.snapshot(ACTIVITY_ID)
            assertTrue(interleaved)
            assertEquals(accepted.revision + 2, tracked.revision)
            assertEquals(tracked.revision, afterToggle.revision)
            assertTrue(interleavedFlag in afterToggle.flags)
            assertFalse(afterToggle.tracked)
        } finally {
            fixture.slices.close()
        }
    }

    private suspend fun dispatch(quests: QuestSession, command: QuestCommand): QuestOutcome {
        val outcome = quests.dispatch(command)
        assertTrue(outcome.accepted, "команда отклонена: $outcome")
        return outcome
    }

    private fun fixture(activity: Activity): Fixture {
        val registry = ActivityRegistry().also { it.register(activity) }
        val eventBus = InMemoryEventBus()
        val playerEngine = PlayerEngine(
            PLAYER_ID,
            PlayerState.Active(
                playerId = PLAYER_ID,
                credits = 0L,
                inventory = Inventory.EMPTY,
            ),
            eventBus,
        )
        val itemChecker = ItemChecker { _, _ -> true }
        val engine = ActivityEngine(registry, emptyMap())
        val slices = ActivitySlices(
            engine = engine,
            registry = registry,
            playerEngine = playerEngine,
            eventBus = eventBus,
            playerId = PLAYER_ID,
            itemChecker = itemChecker,
            statConfigs = emptyMap(),
        )
        val quests = QuestSessionImpl(
            activities = slices,
            activityEngine = engine,
            registry = registry,
            playerEngine = playerEngine,
            playerId = PLAYER_ID,
            itemChecker = itemChecker,
        )
        return Fixture(slices, quests, playerEngine)
    }

    private fun projectRoot(): Path {
        var dir = Path.of("").toAbsolutePath()
        while (!Files.exists(dir.resolve("settings.gradle.kts"))) {
            dir = dir.parent ?: error("project root not found")
        }
        return dir
    }

    private fun loadActivity(): Activity {
        val result = FileActivitySource(
            projectRoot().resolve("content/activities"),
        ).load()
        check(result is Result.Success) { "activities load failed: $result" }
        return result.value.firstOrNull { it.id == ACTIVITY_ID }
            ?: error("$ACTIVITY_ID not found in real content")
    }

    private data class Fixture(
        val slices: ActivitySlices,
        val quests: QuestSession,
        val playerEngine: PlayerEngine,
    )

    private companion object {
        const val PLAYER_ID = "player"
        const val ACTIVITY_ID = "mechanics_showcase"
    }
}
