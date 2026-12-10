package org.oncraft.app.slices.session.interaction

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.jupiter.api.Test
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.activity.engine.ItemChecker
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.app.dialogue.PlayerDialogueActionApplier
import org.oncraft.app.source.FileDialogueSource
import org.oncraft.app.source.FileSystemMapSource
import org.oncraft.app.slices.session.activity.ActivitySlices
import org.oncraft.dialogue.engine.DialogueEngine
import org.oncraft.dialogue.engine.DialogueRegistry
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.galaxy.engine.GalaxyEngine
import org.oncraft.galaxy.model.Galaxy
import org.oncraft.inventory.model.Inventory
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.space.model.FacilityType
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BarHubContractTest {

    @Test
    fun `real BAR hubs use exact barkeeper IDs and earth bar starts dialogue`() = runBlocking {
        val contentRoot = Path.of(System.getProperty("oncraft.projectRoot") ?: ".").resolve("content")
        val systemsDir = contentRoot.resolve("systems")
        org.junit.jupiter.api.Assumptions.assumeTrue(
            Files.isDirectory(systemsDir),
            "private content/systems is not present",
        )
        val systemSource = FileSystemMapSource(systemsDir)
        val systems = Files.newDirectoryStream(systemsDir, "*.json").use { paths ->
            paths.map { path ->
                systemSource.load(path.fileName.toString().removeSuffix(".json")).getOrThrow()
            }
        }
        val bars = systems.flatMap { system ->
            system.planets.flatMap { planet ->
                (planet.facilities + planet.moons.flatMap { it.facilities })
                    .filter { it.type == FacilityType.BAR }
                    .map { system.id to it }
            }
        }
        assertTrue(bars.isNotEmpty(), "Real system content must contain BAR facilities")
        bars.forEach { (systemId, facility) ->
            val location = "$systemId/${facility.id}"
            assertEquals(BAR_DIALOGUE_ID, facility.hubDialogueId, "$location hubDialogueId")
            assertEquals(BAR_NPC_ID, facility.hubNpcId, "$location hubNpcId")
        }

        val activityRegistry = ActivityRegistry()
        val dialogueRegistry = DialogueRegistry()
        FileDialogueSource(contentRoot.resolve("dialogues")).load().getOrThrow()
            .forEach(dialogueRegistry::register)
        val eventBus = InMemoryEventBus()
        val galaxy = GalaxyEngine(eventBus)
        galaxy.start(
            Galaxy(
                id = "real-content",
                title = "Real content",
                startSystemId = "sol",
                systems = systems.associateBy { it.id },
                routes = emptyList(),
            ),
        ).getOrThrow()
        galaxy.land("earth").getOrThrow()
        galaxy.enterFacility("earth_bar").getOrThrow()
        val players = PlayerEngine(
            "player",
            PlayerState.Active(playerId = "player", inventory = Inventory.EMPTY),
            eventBus,
        )
        val activities = ActivitySlices(
            engine = ActivityEngine(activityRegistry, emptyMap()),
            registry = activityRegistry,
            playerEngine = players,
            eventBus = eventBus,
            playerId = "player",
            itemChecker = ItemChecker { _, _ -> true },
            statConfigs = emptyMap(),
        )
        try {
            val interactions = InteractionSession(
                dialogues = DialogueEngine(dialogueRegistry, eventBus),
                activities = activities,
                actionApplier = PlayerDialogueActionApplier(players),
                players = players,
                galaxy = galaxy,
                activityRegistry = activityRegistry,
                localPlayerId = "player",
                transitionMutex = Mutex(),
            )
            val session = interactions.startDialogue(BAR_DIALOGUE_ID, BAR_NPC_ID).getOrThrow()
            assertEquals(BAR_DIALOGUE_ID, session.dialogueId)
            assertEquals(BAR_NPC_ID, session.npcId)
        } finally {
            activities.close()
        }
    }

    private companion object {
        const val BAR_DIALOGUE_ID = "barkeeper_greeting"
        const val BAR_NPC_ID = "barkeeper"
    }
}
