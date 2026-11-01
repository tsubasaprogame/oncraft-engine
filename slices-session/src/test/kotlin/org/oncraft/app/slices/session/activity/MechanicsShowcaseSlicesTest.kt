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
import org.oncraft.core.errors.Result
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.model.TimeHourPassedEvent
import org.oncraft.inventory.model.Inventory
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MechanicsShowcaseSlicesTest {

    @Test
    fun `mechanics showcase completes through ActivitySlices`() = runBlocking {
        val activity = loadActivity()
        val fixture = fixture(activity)

        try {
            assertTrue(fixture.slices.accept(ACTIVITY_ID))
            assertEquals("briefing", active(fixture).currentStepId)
            assertEquals(5, active(fixture).questStats["paperwork"])

            assertTrue(fixture.slices.chooseStep(ACTIVITY_ID, "ask_more"))
            assertEquals("briefing", active(fixture).currentStepId)
            assertTrue(fixture.slices.chooseStep(ACTIVITY_ID, "take_job"))
            assertEquals("safe_code", active(fixture).currentStepId)

            assertTrue(fixture.slices.submitInput(ACTIVITY_ID, "111"))
            assertEquals(111, active(fixture).questStats["safe_code"])
            assertTrue(fixture.slices.submitInput(ACTIVITY_ID, "742"))
            assertEquals(742, active(fixture).questStats["safe_code"])
            assertTrue(fixture.slices.chooseStep(ACTIVITY_ID, "open_safe"))

            assertTrue(fixture.slices.submitInput(ACTIVITY_ID, "2 3 1 2"))
            assertEquals("2-3-1-2", active(fixture).stringStat("tumblers"))
            assertTrue(fixture.slices.chooseStep(ACTIVITY_ID, "open_lock"))
            assertEquals("patrol_sync", active(fixture).currentStepId)

            fixture.slices.enqueue(TimeHourPassedEvent("sync", 0L, 1L, 1L))
            withTimeout(1_000) { fixture.slices.awaitIdle() }
            if (active(fixture).currentStepId == "warehouse_cold") {
                assertTrue(fixture.slices.chooseStep(ACTIVITY_ID, "to_warehouse"))
            }
            assertEquals("warehouse", active(fixture).currentStepId)
            assertNotNull(active(fixture).questStats["patrol_mood"])

            assertTrue(fixture.slices.completeMinigame(ACTIVITY_ID, "win"))
            assertEquals("report", active(fixture).currentStepId)
            assertEquals(2, active(fixture).questStats["evidence_score"])

            assertTrue(fixture.slices.chooseStep(ACTIVITY_ID, "hand_in"))
            assertEquals("verdict", active(fixture).currentStepId)
            assertTrue(fixture.slices.chooseStep(ACTIVITY_ID, "finish"))

            val state = player(fixture)
            assertTrue(state.activities.isCompleted(ACTIVITY_ID))
            assertFalse(state.activities.isActive(ACTIVITY_ID))
        } finally {
            fixture.slices.close()
        }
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
        val slices = ActivitySlices(
            engine = ActivityEngine(registry, emptyMap()),
            registry = registry,
            playerEngine = playerEngine,
            eventBus = eventBus,
            playerId = PLAYER_ID,
            itemChecker = ItemChecker { _, _ -> true },
            statConfigs = emptyMap(),
        )
        return Fixture(slices, playerEngine)
    }

    private suspend fun player(fixture: Fixture): PlayerState.Active =
        (fixture.playerEngine.current() as Result.Success).value as PlayerState.Active

    private suspend fun active(fixture: Fixture) =
        player(fixture).activities.active.getValue(ACTIVITY_ID)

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
        val playerEngine: PlayerEngine,
    )

    private companion object {
        const val PLAYER_ID = "player"
        const val ACTIVITY_ID = "mechanics_showcase"
    }
}
