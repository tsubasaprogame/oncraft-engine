package org.oncraft.app.slices.session.activity

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.activity.engine.ItemChecker
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ActivitySource
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.Step
import org.oncraft.core.errors.Result
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.model.DialogueCompletedEvent
import org.oncraft.inventory.model.Inventory
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import kotlin.test.assertTrue

class ActivitySlicesTest {

    @Test
    fun `awaitIdle returns after an earlier queued event is applied`() = runBlocking {
        val f = fixture()
        try {
            assertTrue(f.slices.accept(ACTIVITY_ID))
            f.slices.enqueue(dialogueCompleted())

            withTimeout(1_000) { f.slices.awaitIdle() }

            val active = f.player().activities.findActive(ACTIVITY_ID)
            assertTrue(active?.readyToTurnIn == true)
        } finally {
            f.slices.close()
        }
    }

    @Test
    fun `awaitIdle after close does not leave the caller waiting`() = runBlocking {
        val f = fixture()
        f.slices.close()

        withTimeout(1_000) { f.slices.awaitIdle() }
    }

    private fun fixture(): Fixture {
        val registry = ActivityRegistry()
        registry.register(
            Activity(
                id = ACTIVITY_ID,
                kind = ActivityKind.WORK,
                title = "Talk",
                source = ActivitySource.STATION,
                returnToGiver = true,
                steps = listOf(
                    Step(
                        id = "talk",
                        condition = Condition(
                            type = ConditionType.TALK_TO,
                            npcId = NPC_ID,
                            dialogueId = DIALOGUE_ID,
                        ),
                    ),
                ),
            ),
        )
        val eventBus = InMemoryEventBus()
        val playerEngine = PlayerEngine(
            PLAYER_ID,
            PlayerState.Active(playerId = PLAYER_ID, credits = 0, inventory = Inventory.EMPTY),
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

    private suspend fun Fixture.player(): PlayerState.Active =
        (playerEngine.current() as Result.Success).value as PlayerState.Active

    private fun dialogueCompleted() = DialogueCompletedEvent(
        eventId = "dialogue-complete",
        timestampMs = 1,
        playerId = PLAYER_ID,
        npcId = NPC_ID,
        dialogueId = DIALOGUE_ID,
    )

    private data class Fixture(
        val slices: ActivitySlices,
        val playerEngine: PlayerEngine,
    )

    private companion object {
        const val PLAYER_ID = "player"
        const val ACTIVITY_ID = "quest"
        const val NPC_ID = "hub-npc"
        const val DIALOGUE_ID = "hub-dialogue"
    }
}
