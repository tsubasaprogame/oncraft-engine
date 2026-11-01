package org.oncraft.app.slices.session.interaction

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.activity.engine.ItemChecker
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ActivitySource
import org.oncraft.activity.model.Choice
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.Reward
import org.oncraft.activity.model.Step
import org.oncraft.app.dialogue.PlayerDialogueActionApplier
import org.oncraft.app.slices.session.activity.ActivitySlices
import org.oncraft.core.errors.Result
import org.oncraft.dialogue.engine.DialogueEngine
import org.oncraft.dialogue.engine.DialogueRegistry
import org.oncraft.dialogue.model.Dialogue
import org.oncraft.dialogue.model.DialogueAction
import org.oncraft.dialogue.model.DialogueChoice
import org.oncraft.dialogue.model.DialogueCondition
import org.oncraft.dialogue.model.DialogueNode
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.engine.InMemoryEventStore
import org.oncraft.event.model.ActivityCompletedEvent
import org.oncraft.event.model.ActivityStartedEvent
import org.oncraft.event.model.DialogueCompletedEvent
import org.oncraft.galaxy.engine.GalaxyEngine
import org.oncraft.galaxy.model.Galaxy
import org.oncraft.inventory.model.Inventory
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.space.model.Facility
import org.oncraft.space.model.FacilityType
import org.oncraft.space.model.Planet
import org.oncraft.space.model.StarSystem
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InteractionSessionTest {

    @Test
    fun `startDialogue accepts only the exact hub dialogue and NPC of the current facility`() = runBlocking {
        val f = fixture(dialogues = listOf(dialogue("start")))
        try {
            val session = f.interactions.startDialogue(DIALOGUE_ID, NPC_ID).getOrThrow()
            assertEquals(NPC_ID, session.npcId)
            assertIs<Result.Failure>(f.interactions.startDialogue("wrong-dialogue", NPC_ID))
            assertIs<Result.Failure>(f.interactions.startDialogue(DIALOGUE_ID, "wrong-npc"))
            assertEquals(1, f.dialogues.activeSessions().size)
        } finally {
            f.close()
        }
    }

    @Test
    fun `startDialogue rejects a remote hub and closeDialogue closes the session`() = runBlocking<Unit> {
        val remote = fixture(dialogues = listOf(dialogue("start")), initialFacilityId = null)
        try {
            assertIs<Result.Failure>(remote.interactions.startDialogue(DIALOGUE_ID, NPC_ID))
            assertTrue(remote.dialogues.activeSessions().isEmpty())
        } finally {
            remote.close()
        }

        val f = fixture(dialogues = listOf(dialogue("start")))
        try {
            val session = f.interactions.startDialogue(DIALOGUE_ID, NPC_ID).getOrThrow()
            f.interactions.closeDialogue(session.sessionId).getOrThrow()
            assertNull(f.dialogues.getSession(session.sessionId))
            assertIs<Result.Failure>(f.interactions.closeDialogue(session.sessionId))
        } finally {
            f.close()
        }
    }

    @Test
    fun `dialogueChoices sees activity state changed by an earlier queued event`() = runBlocking {
        val dialogue = Dialogue(
            id = DIALOGUE_ID,
            title = "Hub",
            startNodeId = "start",
            nodes = mapOf(
                "start" to DialogueNode(
                    id = "start",
                    text = "Choose",
                    choices = listOf(
                        DialogueChoice(
                            id = "active",
                            text = "Active",
                            conditions = listOf(DialogueCondition("activity.active.$ACTIVITY_ID")),
                            nextNodeId = "end",
                        ),
                        DialogueChoice(
                            id = "ready",
                            text = "Ready",
                            conditions = listOf(DialogueCondition("activity.ready.$ACTIVITY_ID")),
                            nextNodeId = "end",
                        ),
                    ),
                ),
                "end" to DialogueNode(id = "end", text = "End"),
            ),
        )
        val f = fixture(dialogues = listOf(dialogue))
        try {
            f.interactions.acceptActivity(ACTIVITY_ID).getOrThrow()
            val session = f.interactions.startDialogue(DIALOGUE_ID, NPC_ID).getOrThrow()
            assertEquals(listOf("active"), f.interactions.dialogueChoices(session.sessionId).getOrThrow().map { it.id })

            f.activities.enqueue(dialogueCompleted())

            assertEquals(
                listOf("active", "ready"),
                f.interactions.dialogueChoices(session.sessionId).getOrThrow().map { it.id },
            )
        } finally {
            f.close()
        }
    }

    @Test
    fun `dialogue start and complete activity run once without nested deadlock`() = runBlocking {
        val dialogue = Dialogue(
            id = DIALOGUE_ID,
            title = "Hub",
            startNodeId = "start",
            nodes = mapOf(
                "start" to DialogueNode(
                    id = "start",
                    text = "Start",
                    choices = listOf(
                        DialogueChoice(
                            id = "accept",
                            text = "Accept",
                            actions = listOf(DialogueAction.StartActivity(ACTIVITY_ID)),
                            nextNodeId = "finish",
                        ),
                    ),
                ),
                "finish" to DialogueNode(
                    id = "finish",
                    text = "Finish",
                    choices = listOf(
                        DialogueChoice(
                            id = "complete",
                            text = "Complete",
                            actions = listOf(DialogueAction.CompleteActivity(ACTIVITY_ID)),
                        ),
                    ),
                ),
            ),
        )
        val f = fixture(dialogues = listOf(dialogue))
        try {
            val session = f.interactions.startDialogue(DIALOGUE_ID, NPC_ID).getOrThrow()
            withTimeout(1_000) { f.interactions.chooseDialogue(session.sessionId, "accept").getOrThrow() }
            assertTrue(f.player().activities.isActive(ACTIVITY_ID))

            f.activities.enqueue(dialogueCompleted())
            f.interactions.dialogueChoices(session.sessionId).getOrThrow()
            withTimeout(1_000) { f.interactions.chooseDialogue(session.sessionId, "complete").getOrThrow() }

            assertTrue(f.player().activities.isCompleted(ACTIVITY_ID))
            assertEquals(100, f.player().credits)
            assertEquals(1, f.eventStore.all().filterIsInstance<ActivityStartedEvent>().size)
            assertEquals(1, f.eventStore.all().filterIsInstance<ActivityCompletedEvent>().size)
            assertNull(f.dialogues.getSession(session.sessionId))

            assertIs<Result.Failure>(f.interactions.chooseDialogue(session.sessionId, "complete"))
            assertEquals(100, f.player().credits)
            assertEquals(1, f.eventStore.all().filterIsInstance<ActivityStartedEvent>().size)
            assertEquals(1, f.eventStore.all().filterIsInstance<ActivityCompletedEvent>().size)
        } finally {
            f.close()
        }
    }

    @Test
    fun `terminal action failure stops later actions closes session and never retries the choice`() = runBlocking {
        val dialogue = Dialogue(
            id = DIALOGUE_ID,
            title = "Hub",
            startNodeId = "start",
            nodes = mapOf(
                "start" to DialogueNode(
                    id = "start",
                    text = "Start",
                    choices = listOf(
                        DialogueChoice(
                            id = "pay",
                            text = "Pay",
                            actions = listOf(
                                DialogueAction.GiveCredits(10),
                                DialogueAction.TakeCredits(9_999),
                                DialogueAction.GiveCredits(100),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val f = fixture(dialogues = listOf(dialogue))
        try {
            val session = f.interactions.startDialogue(DIALOGUE_ID, NPC_ID).getOrThrow()

            assertIs<Result.Failure>(f.interactions.chooseDialogue(session.sessionId, "pay"))
            assertEquals(10, f.player().credits)
            assertNull(f.dialogues.getSession(session.sessionId))

            assertIs<Result.Failure>(f.interactions.chooseDialogue(session.sessionId, "pay"))
            assertEquals(10, f.player().credits)
        } finally {
            f.close()
        }
    }

    @Test
    fun `nonterminal action failure leaves the advanced node without automatic retry`() = runBlocking {
        val dialogue = Dialogue(
            id = DIALOGUE_ID,
            title = "Hub",
            startNodeId = "start",
            nodes = mapOf(
                "start" to DialogueNode(
                    id = "start",
                    text = "Start",
                    choices = listOf(
                        DialogueChoice(
                            id = "fail",
                            text = "Fail",
                            actions = listOf(
                                DialogueAction.TakeCredits(100),
                                DialogueAction.GiveCredits(100),
                            ),
                            nextNodeId = "after",
                        ),
                    ),
                ),
                "after" to DialogueNode(
                    id = "after",
                    text = "After",
                    choices = listOf(
                        DialogueChoice(
                            id = "continue",
                            text = "Continue",
                            actions = listOf(DialogueAction.GiveCredits(5)),
                        ),
                    ),
                ),
            ),
        )
        val f = fixture(dialogues = listOf(dialogue))
        try {
            val session = f.interactions.startDialogue(DIALOGUE_ID, NPC_ID).getOrThrow()

            assertIs<Result.Failure>(f.interactions.chooseDialogue(session.sessionId, "fail"))
            assertEquals("after", f.dialogues.getSession(session.sessionId)?.state?.currentNodeId)
            assertEquals(0, f.player().credits)

            assertIs<Result.Failure>(f.interactions.chooseDialogue(session.sessionId, "fail"))
            assertEquals(0, f.player().credits)

            f.interactions.chooseDialogue(session.sessionId, "continue").getOrThrow()
            assertEquals(5, f.player().credits)
        } finally {
            f.close()
        }
    }

    @Test
    fun `acceptActivity enforces the giver facility`() = runBlocking {
        val f = fixture(initialFacilityId = OTHER_FACILITY_ID)
        try {
            assertIs<Result.Failure>(f.interactions.acceptActivity(ACTIVITY_ID))
            assertFalse(f.player().activities.isActive(ACTIVITY_ID))

            f.galaxy.exitFacility().getOrThrow()
            f.galaxy.enterFacility(HUB_FACILITY_ID).getOrThrow()
            f.interactions.acceptActivity(ACTIVITY_ID).getOrThrow()
            assertTrue(f.player().activities.isActive(ACTIVITY_ID))
        } finally {
            f.close()
        }
    }

    @Test
    fun `turnInActivity enforces the giver facility when returnToGiver is set`() = runBlocking {
        val f = fixture()
        try {
            f.interactions.acceptActivity(ACTIVITY_ID).getOrThrow()
            f.activities.enqueue(dialogueCompleted())
            f.activities.awaitIdle()

            f.galaxy.exitFacility().getOrThrow()
            f.galaxy.enterFacility(OTHER_FACILITY_ID).getOrThrow()
            assertIs<Result.Failure>(f.interactions.turnInActivity(ACTIVITY_ID))
            assertTrue(f.player().activities.isActive(ACTIVITY_ID))

            f.galaxy.exitFacility().getOrThrow()
            f.galaxy.enterFacility(HUB_FACILITY_ID).getOrThrow()
            f.interactions.turnInActivity(ACTIVITY_ID).getOrThrow()
            assertTrue(f.player().activities.isCompleted(ACTIVITY_ID))
            assertEquals(100, f.player().credits)
            assertIs<Result.Failure>(f.interactions.turnInActivity(ACTIVITY_ID))
            assertEquals(100, f.player().credits)
        } finally {
            f.close()
        }
    }

    @Test
    fun `turnInFacilityId overrides the giver facility`() = runBlocking {
        val activity = questActivity().copy(turnInFacilityId = OTHER_FACILITY_ID)
        val f = fixture(activities = listOf(activity))
        try {
            f.interactions.acceptActivity(ACTIVITY_ID).getOrThrow()
            f.activities.enqueue(dialogueCompleted())
            f.activities.awaitIdle()

            assertIs<Result.Failure>(f.interactions.turnInActivity(ACTIVITY_ID))

            f.galaxy.exitFacility().getOrThrow()
            f.galaxy.enterFacility(OTHER_FACILITY_ID).getOrThrow()
            f.interactions.turnInActivity(ACTIVITY_ID).getOrThrow()
            assertTrue(f.player().activities.isCompleted(ACTIVITY_ID))
        } finally {
            f.close()
        }
    }

    @Test
    fun `chooseActivity works outside a facility`() = runBlocking<Unit> {
        val activity = Activity(
            id = ACTIVITY_ID,
            kind = ActivityKind.STORY,
            title = "Choice",
            source = ActivitySource.EVENT,
            steps = listOf(
                Step(
                    id = "choice",
                    condition = Condition(ConditionType.CHOICE),
                    choices = listOf(Choice(id = "done", text = "Done")),
                ),
            ),
        )
        val f = fixture(activities = listOf(activity), initialFacilityId = null)
        try {
            f.interactions.acceptActivity(ACTIVITY_ID).getOrThrow()
            f.interactions.chooseActivity(ACTIVITY_ID, "done").getOrThrow()
            assertTrue(f.player().activities.isCompleted(ACTIVITY_ID))
            assertIs<Result.Failure>(f.interactions.chooseActivity(ACTIVITY_ID, "done"))
        } finally {
            f.close()
        }
    }

    @Test
    fun `interaction calls are serialized by the supplied transition mutex`() = runBlocking {
        val mutex = Mutex()
        val f = fixture(transitionMutex = mutex)
        try {
            val pending = mutex.withLock {
                val call = async(start = CoroutineStart.UNDISPATCHED) {
                    f.interactions.acceptActivity(ACTIVITY_ID)
                }
                assertFalse(call.isCompleted)
                call
            }
            withTimeout(1_000) { pending.await().getOrThrow() }
            assertTrue(f.player().activities.isActive(ACTIVITY_ID))
        } finally {
            f.close()
        }
    }

    @Test
    fun `activity eligibility mirrors command side accept readiness turn in and completion`() = runBlocking {
        val f = fixture()
        try {
            assertEquals(
                ActivityEligibility(ActivityEligibility.Status.AVAILABLE, canAccept = true, canTurnIn = false),
                f.interactions.activityEligibility(ACTIVITY_ID),
            )

            f.interactions.acceptActivity(ACTIVITY_ID).getOrThrow()
            assertEquals(
                ActivityEligibility(ActivityEligibility.Status.ACTIVE, canAccept = false, canTurnIn = false),
                f.interactions.activityEligibility(ACTIVITY_ID),
            )

            f.activities.enqueue(dialogueCompleted())
            assertEquals(
                ActivityEligibility(ActivityEligibility.Status.READY_TO_TURN_IN, canAccept = false, canTurnIn = true),
                f.interactions.activityEligibility(ACTIVITY_ID),
            )

            f.galaxy.exitFacility().getOrThrow()
            f.galaxy.enterFacility(OTHER_FACILITY_ID).getOrThrow()
            assertEquals(
                ActivityEligibility(ActivityEligibility.Status.READY_TO_TURN_IN, canAccept = false, canTurnIn = false),
                f.interactions.activityEligibility(ACTIVITY_ID),
            )

            f.galaxy.exitFacility().getOrThrow()
            f.galaxy.enterFacility(HUB_FACILITY_ID).getOrThrow()
            f.interactions.turnInActivity(ACTIVITY_ID).getOrThrow()
            assertEquals(
                ActivityEligibility(ActivityEligibility.Status.AVAILABLE, canAccept = false, canTurnIn = false),
                f.interactions.activityEligibility(ACTIVITY_ID),
            )
        } finally {
            f.close()
        }
    }

    @Test
    fun `activity eligibility includes completed repeatable and rejects remote offers`() = runBlocking<Unit> {
        val remote = fixture(initialFacilityId = OTHER_FACILITY_ID)
        try {
            assertEquals(
                ActivityEligibility(ActivityEligibility.Status.AVAILABLE, canAccept = false, canTurnIn = false),
                remote.interactions.activityEligibility(ACTIVITY_ID),
            )
        } finally {
            remote.close()
        }

        val repeatable = fixture(activities = listOf(questActivity().copy(repeatable = true)))
        try {
            repeatable.interactions.acceptActivity(ACTIVITY_ID).getOrThrow()
            repeatable.activities.enqueue(dialogueCompleted())
            repeatable.interactions.activityEligibility(ACTIVITY_ID)
            repeatable.interactions.turnInActivity(ACTIVITY_ID).getOrThrow()

            assertEquals(
                ActivityEligibility(ActivityEligibility.Status.AVAILABLE, canAccept = true, canTurnIn = false),
                repeatable.interactions.activityEligibility(ACTIVITY_ID),
            )
        } finally {
            repeatable.close()
        }
    }

    private fun fixture(
        activities: List<Activity> = listOf(questActivity()),
        dialogues: List<Dialogue> = emptyList(),
        initialFacilityId: String? = HUB_FACILITY_ID,
        transitionMutex: Mutex = Mutex(),
    ): Fixture {
        val activityRegistry = ActivityRegistry()
        activities.forEach(activityRegistry::register)
        val dialogueRegistry = DialogueRegistry()
        dialogues.forEach(dialogueRegistry::register)
        val eventStore = InMemoryEventStore()
        val eventBus = InMemoryEventBus(eventStore)
        val galaxy = GalaxyEngine(eventBus)
        val system = StarSystem(
            id = SYSTEM_ID,
            name = "Sol",
            planets = listOf(
                Planet(
                    id = PLANET_ID,
                    name = "Earth",
                    facilities = listOf(
                        Facility(
                            id = HUB_FACILITY_ID,
                            name = "Hub",
                            type = FacilityType.SPACEPORT,
                            hubDialogueId = DIALOGUE_ID,
                            hubNpcId = NPC_ID,
                        ),
                        Facility(OTHER_FACILITY_ID, "Other", FacilityType.MARKET),
                    ),
                ),
            ),
        )
        runBlocking {
            galaxy.start(
                Galaxy(
                    id = "galaxy",
                    title = "Galaxy",
                    startSystemId = SYSTEM_ID,
                    systems = mapOf(SYSTEM_ID to system),
                    routes = emptyList(),
                ),
            ).getOrThrow()
            if (initialFacilityId != null) {
                galaxy.land(PLANET_ID).getOrThrow()
                galaxy.enterFacility(initialFacilityId).getOrThrow()
            }
        }
        val playerEngine = PlayerEngine(
            PLAYER_ID,
            PlayerState.Active(playerId = PLAYER_ID, credits = 0, inventory = Inventory.EMPTY),
            eventBus,
        )
        val activitySlices = ActivitySlices(
            engine = ActivityEngine(activityRegistry, emptyMap()),
            registry = activityRegistry,
            playerEngine = playerEngine,
            eventBus = eventBus,
            playerId = PLAYER_ID,
            itemChecker = ItemChecker { _, _ -> true },
            statConfigs = emptyMap(),
        )
        val dialogueEngine = DialogueEngine(dialogueRegistry, eventBus)
        val interactions = InteractionSession(
            dialogues = dialogueEngine,
            activities = activitySlices,
            actionApplier = PlayerDialogueActionApplier(playerEngine),
            players = playerEngine,
            galaxy = galaxy,
            activityRegistry = activityRegistry,
            localPlayerId = PLAYER_ID,
            transitionMutex = transitionMutex,
        )
        return Fixture(galaxy, dialogueEngine, activitySlices, interactions, playerEngine, eventStore)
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

    private fun dialogue(choiceId: String) = Dialogue(
        id = DIALOGUE_ID,
        title = "Hub",
        startNodeId = "start",
        nodes = mapOf(
            "start" to DialogueNode(
                id = "start",
                text = "Start",
                choices = listOf(DialogueChoice(id = choiceId, text = choiceId)),
            ),
        ),
    )

    private data class Fixture(
        val galaxy: GalaxyEngine,
        val dialogues: DialogueEngine,
        val activities: ActivitySlices,
        val interactions: InteractionSession,
        val playerEngine: PlayerEngine,
        val eventStore: InMemoryEventStore,
    ) {
        fun close() = activities.close()
    }

    private companion object {
        const val PLAYER_ID = "player"
        const val SYSTEM_ID = "sol"
        const val PLANET_ID = "earth"
        const val HUB_FACILITY_ID = "hub"
        const val OTHER_FACILITY_ID = "other"
        const val DIALOGUE_ID = "hub-dialogue"
        const val NPC_ID = "hub-npc"
        const val ACTIVITY_ID = "quest"

        fun questActivity() = Activity(
            id = ACTIVITY_ID,
            kind = ActivityKind.WORK,
            title = "Talk",
            source = ActivitySource.STATION,
            giverFacilityId = HUB_FACILITY_ID,
            returnToGiver = true,
            reward = Reward(credits = 100),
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
        )
    }
}
