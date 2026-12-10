package org.oncraft.app.slices.session

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivitySource
import org.oncraft.activity.model.Choice
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.Reward
import org.oncraft.activity.model.Step
import org.oncraft.app.source.FileActivitySource
import org.oncraft.app.source.FileAiProfileSource
import org.oncraft.app.source.FileAssetDefaultsSource
import org.oncraft.app.source.FileBlueprintSource
import org.oncraft.app.source.FileDialogueSource
import org.oncraft.app.source.FileFactionSource
import org.oncraft.app.source.FileGalaxySource
import org.oncraft.app.source.FileHullSource
import org.oncraft.app.source.FileImageManifestSource
import org.oncraft.app.source.FileItemSource
import org.oncraft.app.source.FileMarketSource
import org.oncraft.app.source.FileModuleSource
import org.oncraft.app.source.FilePlayerSource
import org.oncraft.app.source.FileSocialConfigSource
import org.oncraft.app.source.FileStatConfigSource
import org.oncraft.app.source.FileTemplateSource
import org.oncraft.app.slices.content.ContentSlices
import org.oncraft.app.slices.core.AppConfig
import org.oncraft.app.slices.core.CoreSlices
import org.oncraft.app.slices.domain.DomainSlices
import org.oncraft.app.slices.player.PlayerSlices
import org.oncraft.app.slices.registry.RegistrySlices
import org.oncraft.app.system.SystemSession
import org.oncraft.core.errors.Result
import org.oncraft.dialogue.model.Dialogue
import org.oncraft.dialogue.model.DialogueAction
import org.oncraft.dialogue.model.DialogueChoice
import org.oncraft.dialogue.model.DialogueNode
import org.oncraft.event.model.ActivityCompletedEvent
import org.oncraft.event.model.ActivityStartedEvent
import org.oncraft.event.model.DialogueCompletedEvent
import org.oncraft.event.model.PlanetLandedEvent
import org.oncraft.player.model.PlayerState
import org.oncraft.tick.model.TickConfig
import java.nio.file.Path
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocationInteractionE2ETest {

    @org.junit.jupiter.api.BeforeEach
    fun requireContent() {
        org.junit.jupiter.api.Assumptions.assumeTrue(
            java.io.File(System.getProperty("oncraft.projectRoot") ?: ".", "content").isDirectory,
            "private content is not present",
        )
    }

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `land hub accept choice turn in and takeoff form one location aware quest loop`() = runBlocking {
        val f = fixture()
        try {
            val flight = f.session.sessionLoader(SYSTEM_ID) as SystemSession
            flight.teleportPlayerTo(PLANET_ID).getOrThrow()
            val initialCredits = f.player().credits
            val initialSeconds = flight.gameTime.totalSeconds

            f.session.locationTransitions.plan(PLANET_ID).getOrThrow()
            f.session.locationTransitions.completeLanding(PLANET_ID).getOrThrow()
            f.session.locationTransitions.enterFacility(HUB_FACILITY_ID).getOrThrow()
            val dialogue = f.session.interactions.startDialogue(DIALOGUE_ID, NPC_ID).getOrThrow()
            f.session.interactions.chooseDialogue(dialogue.sessionId, "accept").getOrThrow()
            f.session.interactions.dialogueChoices(dialogue.sessionId).getOrThrow()

            assertEquals("decision", f.player().activities.active.getValue(ACTIVITY_ID).currentStepId)
            f.session.interactions.chooseActivity(ACTIVITY_ID, "finish").getOrThrow()
            assertTrue(f.player().activities.active.getValue(ACTIVITY_ID).readyToTurnIn)

            f.session.interactions.turnInActivity(ACTIVITY_ID).getOrThrow()
            assertEquals(initialCredits + 100, f.player().credits)
            assertTrue(f.player().activities.isCompleted(ACTIVITY_ID))
            assertIs<Result.Failure>(f.session.interactions.turnInActivity(ACTIVITY_ID))
            assertEquals(initialCredits + 100, f.player().credits)

            f.session.locationTransitions.leaveFacility().getOrThrow()
            f.session.locationTransitions.takeoff().getOrThrow()

            assertNull(f.domain.galaxyEngine.current().getOrThrow().currentPlanetId)
            assertEquals(initialSeconds + 7_200, flight.gameTime.totalSeconds)
            assertEquals(1, f.core.eventBusHolder.store.all().filterIsInstance<PlanetLandedEvent>().size)
            assertEquals(1, f.core.eventBusHolder.store.all().filterIsInstance<ActivityStartedEvent>()
                .count { it.activityId == ACTIVITY_ID })
            assertEquals(1, f.core.eventBusHolder.store.all().filterIsInstance<ActivityCompletedEvent>()
                .count { it.activityId == ACTIVITY_ID })
        } finally {
            f.session.activitySlices.close()
            f.session.close()
        }
    }

    @Test
    fun `session close stops activity event processing`() = runBlocking {
        val f = fixture()
        try {
            f.session.interactions.acceptActivity(TALK_ACTIVITY_ID).getOrThrow()
            f.session.close()

            f.session.activitySlices.enqueue(
                DialogueCompletedEvent(
                    eventId = "after-session-close",
                    timestampMs = 2,
                    playerId = "local_player",
                    npcId = NPC_ID,
                    dialogueId = DIALOGUE_ID,
                ),
            )
            withTimeout(1_000) { f.session.activitySlices.awaitIdle() }

            assertFalse(f.player().activities.findActive(TALK_ACTIVITY_ID)?.readyToTurnIn == true)
        } finally {
            f.session.activitySlices.close()
            f.session.close()
        }
    }

    private fun fixture(): Fixture {
        val projectRoot = Path.of(System.getProperty("oncraft.projectRoot") ?: ".")
        val contentRoot = projectRoot.resolve("content")
        val config = AppConfig(
            baseDir = projectRoot,
            saveDir = tempDir,
            gameSeed = 7,
            systemsDir = contentRoot.resolve("systems"),
            npcPerHangar = 0,
        )
        val core = CoreSlices.load(TickConfig)
        val content = ContentSlices(
            templateSource = FileTemplateSource(contentRoot.resolve("templates")),
            itemSource = FileItemSource(contentRoot.resolve("items")),
            marketSource = FileMarketSource(contentRoot.resolve("markets")),
            factionSource = FileFactionSource(contentRoot.resolve("factions")),
            blueprintSource = FileBlueprintSource(contentRoot.resolve("blueprints")),
            moduleSource = FileModuleSource(contentRoot.resolve("modules")),
            hullSource = FileHullSource(contentRoot.resolve("hulls")),
            aiProfileSource = FileAiProfileSource(contentRoot.resolve("ai_profiles")),
            assetSource = FileAssetDefaultsSource(contentRoot.resolve("blueprints/defaults")),
            dialogueSource = FileDialogueSource(contentRoot.resolve("dialogues")),
            playerSource = FilePlayerSource(tempDir),
            galaxySource = FileGalaxySource(contentRoot.resolve("galaxy"), contentRoot.resolve("systems")),
            activitySource = FileActivitySource(contentRoot.resolve("activities")),
            statConfigSource = FileStatConfigSource(contentRoot.resolve("stats")),
            socialConfigSource = FileSocialConfigSource(contentRoot.resolve("social")),
            imageManifestSource = FileImageManifestSource(contentRoot.resolve("images")),
        )
        val registry = RegistrySlices.load(config, core, content)
        registry.activity.register(quest())
        registry.activity.register(talkQuest())
        registry.dialogue.register(hubDialogue())
        val domain = DomainSlices.load(config, core, registry = registry)
        val player = PlayerSlices.load(config, core, content.playerSource, registry)
        val session = SessionSlices.load(config, core, content, registry, domain, player)
        runBlocking {
            val galaxy = (content.galaxySource.load() as Result.Success).value
            domain.galaxyEngine.start(galaxy).getOrThrow()
        }
        return Fixture(core, domain, session)
    }

    private suspend fun Fixture.player(): PlayerState.Active =
        (session.playerEngine.current() as Result.Success).value as PlayerState.Active

    private fun quest() = Activity(
        id = ACTIVITY_ID,
        kind = ActivityKind.WORK,
        title = "Location check",
        source = ActivitySource.STATION,
        giverFacilityId = HUB_FACILITY_ID,
        returnToGiver = true,
        reward = Reward(credits = 100),
        steps = listOf(
            Step(
                id = "at_hub",
                condition = Condition(
                    type = ConditionType.CHECK_LOCATION,
                    locationId = "facility:$HUB_FACILITY_ID",
                ),
                nextStepId = "decision",
            ),
            Step(
                id = "decision",
                condition = Condition(type = ConditionType.CHOICE),
                choices = listOf(Choice(id = "finish", text = "Finish")),
            ),
        ),
    )

    private fun talkQuest() = Activity(
        id = TALK_ACTIVITY_ID,
        kind = ActivityKind.WORK,
        title = "Talk after close",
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
    )

    private fun hubDialogue() = Dialogue(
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
                        nextNodeId = "accepted",
                    ),
                ),
            ),
            "accepted" to DialogueNode(id = "accepted", text = "Accepted"),
        ),
    )

    private data class Fixture(
        val core: CoreSlices,
        val domain: DomainSlices,
        val session: SessionSlices,
    )

    private companion object {
        const val SYSTEM_ID = "sol"
        const val PLANET_ID = "earth"
        const val HUB_FACILITY_ID = "earth_spaceport"
        const val DIALOGUE_ID = "earth_spaceport_hub"
        const val NPC_ID = "dispatcher"
        const val ACTIVITY_ID = "test_location_interaction"
        const val TALK_ACTIVITY_ID = "test_talk_after_close"
    }
}
