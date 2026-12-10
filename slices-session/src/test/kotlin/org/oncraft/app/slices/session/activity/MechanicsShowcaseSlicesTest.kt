package org.oncraft.app.slices.session.activity

import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.activity.engine.ItemChecker
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.app.source.FileActivitySource
import org.oncraft.app.slices.session.quest.QuestSessionImpl
import org.oncraft.core.errors.Result
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.inventory.model.Inventory
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.session.api.quest.QuestCommand
import org.oncraft.session.api.quest.QuestOutcome
import org.oncraft.session.api.quest.QuestSession
import org.oncraft.session.api.quest.QuestSnapshot
import org.oncraft.session.api.quest.QuestStatus
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MechanicsShowcaseSlicesTest {

    @org.junit.jupiter.api.BeforeEach
    fun requireContent() {
        org.junit.jupiter.api.Assumptions.assumeTrue(
            java.io.File(System.getProperty("oncraft.projectRoot") ?: ".", "content/activities").isDirectory,
            "private content/activities is not present",
        )
    }

    @Test
    fun `mechanics showcase completes through QuestSession`() = runBlocking {
        val activity = loadActivity()
        val fixture = fixture(activity)

        try {
            var revision = snapshot(fixture).revision
            revision = dispatch(
                fixture,
                QuestCommand.Accept("accept", ACTIVITY_ID, revision),
            ).revision
            assertEquals("briefing", snapshot(fixture).currentStepId)
            assertEquals(5, snapshot(fixture).questStats["paperwork"])

            revision = dispatch(
                fixture,
                QuestCommand.Choose("ask-more", ACTIVITY_ID, revision, "ask_more"),
            ).revision
            assertEquals("briefing", snapshot(fixture).currentStepId)
            revision = dispatch(
                fixture,
                QuestCommand.Choose("take-job", ACTIVITY_ID, revision, "take_job"),
            ).revision
            assertEquals("safe_code", snapshot(fixture).currentStepId)

            revision = dispatch(
                fixture,
                QuestCommand.SubmitInput("safe-code-wrong", ACTIVITY_ID, revision, "111"),
            ).revision
            assertEquals(111, snapshot(fixture).questStats["safe_code"])
            revision = dispatch(
                fixture,
                QuestCommand.SubmitInput("safe-code-right", ACTIVITY_ID, revision, "742"),
            ).revision
            assertEquals(742, snapshot(fixture).questStats["safe_code"])
            revision = dispatch(
                fixture,
                QuestCommand.Choose("open-safe", ACTIVITY_ID, revision, "open_safe"),
            ).revision

            revision = dispatch(
                fixture,
                QuestCommand.SubmitInput("tumblers", ACTIVITY_ID, revision, "2 3 1 2"),
            ).revision
            assertEquals("2-3-1-2", snapshot(fixture).stringStats["tumblers"])
            revision = dispatch(
                fixture,
                QuestCommand.Choose("open-lock", ACTIVITY_ID, revision, "open_lock"),
            ).revision
            assertEquals("patrol_sync", snapshot(fixture).currentStepId)

            revision = withTimeout(1_000) {
                dispatch(
                    fixture,
                    QuestCommand.AdvanceHour("advance-hour", ACTIVITY_ID, revision, 1L),
                ).revision
            }
            if (snapshot(fixture).currentStepId == "warehouse_cold") {
                revision = dispatch(
                    fixture,
                    QuestCommand.Choose("to-warehouse", ACTIVITY_ID, revision, "to_warehouse"),
                ).revision
            }
            assertEquals("warehouse", snapshot(fixture).currentStepId)
            assertNotNull(snapshot(fixture).questStats["patrol_mood"])

            revision = dispatch(
                fixture,
                QuestCommand.CompleteMinigame("minigame-win", ACTIVITY_ID, revision, "win"),
            ).revision
            assertEquals("report", snapshot(fixture).currentStepId)
            assertEquals(2, snapshot(fixture).questStats["evidence_score"])

            revision = dispatch(
                fixture,
                QuestCommand.Choose("hand-in", ACTIVITY_ID, revision, "hand_in"),
            ).revision
            assertEquals("verdict", snapshot(fixture).currentStepId)
            dispatch(
                fixture,
                QuestCommand.Choose("finish", ACTIVITY_ID, revision, "finish"),
            )

            assertEquals(QuestStatus.COMPLETED, snapshot(fixture).status)
        } finally {
            fixture.slices.close()
        }
    }

    private suspend fun dispatch(fixture: Fixture, command: QuestCommand): QuestOutcome {
        val outcome = fixture.quests.dispatch(command)
        assertTrue(outcome.accepted, "команда отклонена: $outcome")
        return outcome
    }

    private suspend fun snapshot(fixture: Fixture): QuestSnapshot =
        fixture.quests.snapshot(ACTIVITY_ID)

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
        return Fixture(slices, quests)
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
    )

    private companion object {
        const val PLAYER_ID = "player"
        const val ACTIVITY_ID = "mechanics_showcase"
    }
}
