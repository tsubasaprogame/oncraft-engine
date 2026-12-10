package org.oncraft.app.slices.session.quest

import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.activity.engine.ItemChecker
import org.oncraft.activity.model.ActiveActivity
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ActivityState
import org.oncraft.activity.model.Chat
import org.oncraft.activity.model.GroupActivity
import org.oncraft.activity.model.ItemReward
import org.oncraft.activity.model.Reward
import org.oncraft.app.source.FileActivitySource
import org.oncraft.app.slices.session.activity.ActivitySlices
import org.oncraft.core.errors.Result
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.model.ActivityCompletedEvent
import org.oncraft.event.model.GameEvent
import org.oncraft.inventory.model.Inventory
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerSource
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

    @org.junit.jupiter.api.BeforeEach
    fun requireContent() {
        org.junit.jupiter.api.Assumptions.assumeTrue(
            java.io.File(System.getProperty("oncraft.projectRoot") ?: ".", "content/activities").isDirectory,
            "private content/activities is not present",
        )
    }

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
    fun `toggle tracking preserves an interleaved chat write and advances its revision`() = runBlocking {
        val saveStarted = CompletableDeferred<Unit>()
        val releaseSave = CompletableDeferred<Unit>()
        var blockSaves = false
        val source = object : PlayerSource {
            override val id: String = PLAYER_ID
            override suspend fun load(): Result<PlayerState> = error("load is not used")
            override suspend fun save(state: PlayerState): Result<Unit> {
                if (blockSaves) {
                    saveStarted.complete(Unit)
                    releaseSave.await()
                }
                return Result.Success(Unit)
            }
        }
        val fixture = fixture(loadActivity(), playerSource = source)
        try {
            val initial = fixture.quests.snapshot(ACTIVITY_ID)
            dispatch(
                fixture.quests,
                QuestCommand.Accept("interleaved-accept", ACTIVITY_ID, initial.revision),
            )
            val accepted = fixture.quests.snapshot(ACTIVITY_ID)

            // Hold the commit lock, then queue both writers while their order is deterministic.
            blockSaves = true
            val blocker = launch(start = CoroutineStart.UNDISPATCHED) {
                fixture.playerEngine.restore(fixture.playerEngine.current().getOrThrow())
            }
            saveStarted.await()
            val tracked = async(start = CoroutineStart.UNDISPATCHED) {
                dispatch(
                    fixture.quests,
                    QuestCommand.ToggleTracked("interleaved-track", ACTIVITY_ID, accepted.revision),
                )
            }
            val message = Chat.player(day = 0, text = "interleaved")
            val chatWrite = launch(start = CoroutineStart.UNDISPATCHED) {
                fixture.playerEngine.updateActive { latest ->
                    val active = latest.activities.active.getValue(ACTIVITY_ID)
                    latest.copy(
                        activities = latest.activities.withActive(
                            active.copy(chatLog = active.chatLog + message),
                        ),
                        version = latest.version + 1,
                    )
                }
            }
            releaseSave.complete(Unit)
            val trackedOutcome = withTimeout(5_000) {
                blocker.join()
                chatWrite.join()
                tracked.await()
            }

            val afterToggle = fixture.quests.snapshot(ACTIVITY_ID)
            val player = fixture.playerEngine.current().getOrThrow() as PlayerState.Active
            assertEquals(accepted.revision + 1, trackedOutcome.revision)
            assertEquals(accepted.revision + 2, afterToggle.revision)
            assertEquals(
                listOf(message),
                player.activities.active.getValue(ACTIVITY_ID).chatLog,
            )
            assertFalse(afterToggle.tracked)
        } finally {
            releaseSave.complete(Unit)
            fixture.slices.close()
        }
    }

    @Test
    fun `snapshot exposes activity progress`() = runBlocking {
        val fixture = coopFixture(ActivityState.EMPTY.withActive(activeActivity(progress = 7)))
        try {
            assertEquals(7, fixture.quests.snapshot(ACTIVITY_ID).progress)
        } finally {
            fixture.slices.close()
        }
    }

    @Test
    fun `coop abandon updates the group board`() = runBlocking {
        val fixture = coopFixture(ActivityState.EMPTY.withActive(activeActivity()))
        try {
            val before = fixture.quests.snapshot(ACTIVITY_ID)
            val abandoned = dispatch(
                fixture.quests,
                QuestCommand.Abandon("coop-abandon", ACTIVITY_ID, before.revision),
            )

            assertTrue(abandoned.revision > before.revision)
            assertEquals(QuestStatus.NOT_STARTED, fixture.quests.snapshot(ACTIVITY_ID).status)
            assertGroupMirror(fixture)
        } finally {
            fixture.slices.close()
        }
    }

    @Test
    fun `coop restart updates the group board`() = runBlocking {
        val fixture = coopFixture(ActivityState.EMPTY.copy(completed = setOf(ACTIVITY_ID)))
        try {
            val before = fixture.quests.snapshot(ACTIVITY_ID)
            val restarted = dispatch(
                fixture.quests,
                QuestCommand.Restart("coop-restart", ACTIVITY_ID, before.revision),
            )

            val after = fixture.quests.snapshot(ACTIVITY_ID)
            assertTrue(restarted.revision > before.revision)
            assertEquals(QuestStatus.ACTIVE, after.status)
            assertEquals("briefing", after.currentStepId)
            assertFalse(after.tracked)
            assertFalse(after.readyToTurnIn)
            assertGroupMirror(fixture)
        } finally {
            fixture.slices.close()
        }
    }

    @Test
    fun `coop toggle tracking updates the group board`() = runBlocking {
        val fixture = coopFixture(ActivityState.EMPTY.withActive(activeActivity(tracked = true)))
        try {
            val before = fixture.quests.snapshot(ACTIVITY_ID)
            assertTrue(before.tracked)
            val tracked = dispatch(
                fixture.quests,
                QuestCommand.ToggleTracked("coop-track", ACTIVITY_ID, before.revision),
            )

            assertTrue(tracked.revision > before.revision)
            assertFalse(fixture.quests.snapshot(ACTIVITY_ID).tracked)
            assertGroupMirror(fixture)
        } finally {
            fixture.slices.close()
        }
    }

    @Test
    fun `coop turn in completes the group board`() = runBlocking {
        val fixture = coopFixture(
            ActivityState.EMPTY.withActive(activeActivity(readyToTurnIn = true)),
        )
        try {
            val before = fixture.quests.snapshot(ACTIVITY_ID)
            assertTrue(before.readyToTurnIn)
            val completed = dispatch(
                fixture.quests,
                QuestCommand.CompleteTurnIn("coop-turn-in", ACTIVITY_ID, before.revision),
            )

            val after = fixture.quests.snapshot(ACTIVITY_ID)
            assertTrue(completed.revision > before.revision)
            assertEquals(QuestStatus.COMPLETED, after.status)
            assertFalse(after.tracked)
            assertFalse(after.readyToTurnIn)
            assertEquals(300L, after.credits)
            assertGroupMirror(fixture)
        } finally {
            fixture.slices.close()
        }
    }

    @Test
    fun `restart invalidates turn in before rewards are granted`() = runBlocking {
        val saveStarted = CompletableDeferred<Unit>()
        val releaseSave = CompletableDeferred<Unit>()
        var blockSaves = false
        val source = object : PlayerSource {
            override val id: String = PLAYER_ID
            override suspend fun load(): Result<PlayerState> = error("load is not used")
            override suspend fun save(state: PlayerState): Result<Unit> {
                if (blockSaves) {
                    saveStarted.complete(Unit)
                    releaseSave.await()
                }
                return Result.Success(Unit)
            }
        }
        val activity = loadActivity().copy(
            reward = Reward(
                credits = 300,
                items = listOf(ItemReward("iron", 2)),
                reputation = mapOf("faction" to 5),
            ),
        )
        val fixture = fixture(
            activity = activity,
            initialState = PlayerState.Active(
                playerId = PLAYER_ID,
                credits = 0L,
                inventory = Inventory.EMPTY,
                activities = ActivityState.EMPTY.withActive(activeActivity(readyToTurnIn = true)),
            ),
            playerSource = source,
        )
        try {
            blockSaves = true
            val blocker = launch(start = CoroutineStart.UNDISPATCHED) {
                fixture.playerEngine.restore(fixture.playerEngine.current().getOrThrow())
            }
            saveStarted.await()
            val restarted = async(start = CoroutineStart.UNDISPATCHED) {
                fixture.slices.restart(ACTIVITY_ID, activity)
            }
            val turnedIn = async(start = CoroutineStart.UNDISPATCHED) {
                fixture.slices.completeTurnIn(ACTIVITY_ID)
            }
            releaseSave.complete(Unit)
            withTimeout(5_000) {
                blocker.join()
                assertTrue(restarted.await())
                assertFalse(turnedIn.await())
            }

            val after = fixture.quests.snapshot(ACTIVITY_ID)
            val player = fixture.playerEngine.current().getOrThrow() as PlayerState.Active
            assertEquals(QuestStatus.ACTIVE, after.status)
            assertEquals("briefing", after.currentStepId)
            assertFalse(after.readyToTurnIn)
            assertEquals(0L, player.credits)
            assertEquals(0, fixture.playerEngine.itemCount("iron"))
            assertNull(player.reputation["faction"])
            assertFalse(player.hasFlag("turn_in_action_sentinel"))
            assertTrue(fixture.events.filterIsInstance<ActivityCompletedEvent>().isEmpty())
        } finally {
            releaseSave.complete(Unit)
            fixture.slices.close()
        }
    }

    private suspend fun dispatch(quests: QuestSession, command: QuestCommand): QuestOutcome {
        val outcome = quests.dispatch(command)
        assertTrue(outcome.accepted, "команда отклонена: $outcome")
        return outcome
    }

    private fun fixture(
        activity: Activity,
        initialState: PlayerState.Active = PlayerState.Active(
            playerId = PLAYER_ID,
            credits = 0L,
            inventory = Inventory.EMPTY,
        ),
        playerSource: PlayerSource? = null,
    ): Fixture {
        val registry = ActivityRegistry().also { it.register(activity) }
        val eventBus = InMemoryEventBus()
        val events = mutableListOf<GameEvent>()
        eventBus.subscribe { event -> events.add(event) }
        val playerEngine = PlayerEngine(
            PLAYER_ID,
            initialState,
            eventBus,
            playerSource,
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
        return Fixture(slices, quests, playerEngine, events)
    }

    private fun coopFixture(board: ActivityState): Fixture {
        val group = GroupActivity()
            .withStateOf(PLAYER_ID, board, forceCoop = true)
            .withStateOf("partner", ActivityState.EMPTY, forceCoop = true)
        return fixture(
            activity = loadActivity(),
            initialState = PlayerState.Active(
                playerId = PLAYER_ID,
                credits = 0L,
                inventory = Inventory.EMPTY,
                activities = board,
                group = group,
            ),
        )
    }

    private fun activeActivity(
        tracked: Boolean = true,
        readyToTurnIn: Boolean = false,
        progress: Int = 0,
    ): ActiveActivity = ActiveActivity(
        activityId = ACTIVITY_ID,
        currentStepId = "briefing",
        tracked = tracked,
        readyToTurnIn = readyToTurnIn,
        progress = progress,
    )

    private suspend fun assertGroupMirror(fixture: Fixture) {
        val player = fixture.playerEngine.current().getOrThrow() as PlayerState.Active
        val group = player.group ?: error("co-op fixture must have a group")
        assertEquals(player.activities, group.stateOf(PLAYER_ID))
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
        val events: List<GameEvent>,
    )

    private companion object {
        const val PLAYER_ID = "player"
        const val ACTIVITY_ID = "mechanics_showcase"
    }
}
