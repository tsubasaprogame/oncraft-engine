package org.oncraft.app.save.activity

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.activity.engine.ItemChecker
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.app.save.sections.PlayerSaveSection
import org.oncraft.app.slices.session.activity.ActivitySlices
import org.oncraft.app.slices.session.quest.QuestSessionImpl
import org.oncraft.core.errors.Result
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.inventory.model.Inventory
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.save.model.GameSaveService
import org.oncraft.save.model.SaveFormat
import org.oncraft.save.model.SaveMigrator
import org.oncraft.save.model.SaveRegistry
import org.oncraft.session.api.quest.QuestCommand
import org.oncraft.session.api.quest.QuestOutcome
import org.oncraft.session.api.quest.QuestSession
import org.oncraft.stat.model.StatConfig
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CorelibSaveRoundTripTest {

    @TempDir
    lateinit var tempDir: Path

    @org.junit.jupiter.api.BeforeEach
    fun requireContent() {
        org.junit.jupiter.api.Assumptions.assumeTrue(
            java.io.File(System.getProperty("oncraft.projectRoot") ?: ".", "content/activities/corelib.json").isFile,
            "private corelib content is not present",
        )
    }

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    @Test
    fun `corelib v1 save round-trip preserves active quest state`() = runBlocking {
        val activity = loadActivity()
        val statConfig = loadStatConfig()
        val fixture = fixture(activity, statConfig)

        try {
            val initial = fixture.quests.snapshot(activity.id)
            val accepted = dispatch(
                fixture.quests,
                QuestCommand.Accept(
                    commandId = "corelib-accept",
                    activityId = activity.id,
                    expectedRevision = initial.revision,
                ),
            )
            val chosen = dispatch(
                fixture.quests,
                QuestCommand.Choose(
                    commandId = "corelib-d0-silent",
                    activityId = activity.id,
                    expectedRevision = accepted.revision,
                    choiceId = "d0_silent",
                ),
            )
            val beforeSnapshot = fixture.quests.snapshot(activity.id)
            assertEquals(chosen.revision, beforeSnapshot.revision)
            assertEquals("d1_morning", beforeSnapshot.currentStepId)
            assertTrue(beforeSnapshot.questStats.isNotEmpty(), "questStats пусты")
            val before = activePlayer(fixture.playerEngine)

            val saveRegistry = SaveRegistry().apply {
                register(PlayerSaveSection(fixture.playerEngine))
            }
            val saves = GameSaveService(
                saveDir = tempDir,
                registry = saveRegistry,
                playerNameProvider = { "Ranger" },
                migrator = SaveMigrator(
                    migrations = emptyList(),
                    currentVersion = SaveFormat.CURRENT_VERSION,
                ),
            )

            val saved = saves.save(SLOT)
            assertTrue(saved is Result.Success, "сохранение не создано: $saved")
            val loadedResult = saves.load(SLOT)
            assertTrue(loadedResult is Result.Success, "сохранение не загружено: $loadedResult")

            val loaded = (loadedResult as Result.Success).value
            assertEquals(1, SaveFormat.CURRENT_VERSION)
            assertEquals(1, loaded.formatVersion)
            val playerNode = assertNotNull(loaded.sections["player"], "нет секции player")
            val restoredState = mapper.treeToValue(playerNode, PlayerState::class.java)
            val restoredEngine = PlayerEngine(
                PLAYER_ID,
                emptyPlayer(),
                InMemoryEventBus(),
            )
            val restored = restoredEngine.restore(restoredState)
            assertTrue(restored is Result.Success, "player restore failed: $restored")

            val after = activePlayer(restoredEngine)
            assertEquals(before.credits, after.credits)
            assertEquals(before.flags, after.flags)
            assertEquals(before.activities, after.activities)
            assertEquals(before.version, after.version)
            assertEquals(beforeSnapshot.revision, after.version)
            assertEquals(beforeSnapshot.flags, after.flags)
            assertEquals(beforeSnapshot.credits, after.credits)

            val restoredActivity = assertNotNull(after.activities.findActive(activity.id))
            assertEquals("d1_morning", restoredActivity.currentStepId)
            assertEquals(beforeSnapshot.questStats, restoredActivity.questStats)
            assertEquals(beforeSnapshot.stringStats, restoredActivity.stringStats)
        } finally {
            fixture.slices.close()
        }
    }

    private suspend fun dispatch(quests: QuestSession, command: QuestCommand): QuestOutcome {
        val outcome = quests.dispatch(command)
        assertTrue(outcome.accepted, "команда отклонена: $outcome")
        return outcome
    }

    private fun fixture(activity: Activity, statConfig: StatConfig): Fixture {
        val registry = ActivityRegistry().also { it.register(activity) }
        val statConfigs = mapOf(activity.statConfigId!! to statConfig)
        val eventBus = InMemoryEventBus()
        val playerEngine = PlayerEngine(PLAYER_ID, emptyPlayer(), eventBus)
        val itemChecker = ItemChecker { _, _ -> true }
        val engine = ActivityEngine(registry, statConfigs)
        val slices = ActivitySlices(
            engine = engine,
            registry = registry,
            playerEngine = playerEngine,
            eventBus = eventBus,
            playerId = PLAYER_ID,
            itemChecker = itemChecker,
            statConfigs = statConfigs,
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

    private fun emptyPlayer(): PlayerState.Active =
        PlayerState.Active(playerId = PLAYER_ID, credits = 0L, inventory = Inventory.EMPTY)

    private suspend fun activePlayer(engine: PlayerEngine): PlayerState.Active =
        (engine.current() as Result.Success).value as PlayerState.Active

    private fun projectRoot(): Path {
        var dir = Path.of("").toAbsolutePath()
        while (!Files.exists(dir.resolve("settings.gradle.kts"))) {
            dir = dir.parent ?: error("project root not found")
        }
        return dir
    }

    private fun loadActivity(): Activity = mapper.readValue(
        Files.readString(
            projectRoot().resolve("content/activities/corelib.json"),
            Charsets.UTF_8,
        ),
        Activity::class.java,
    )

    private fun loadStatConfig(): StatConfig = mapper.readValue(
        Files.readString(
            projectRoot().resolve("content/stats/corelib.json"),
            Charsets.UTF_8,
        ),
        StatConfig::class.java,
    )

    private data class Fixture(
        val slices: ActivitySlices,
        val quests: QuestSession,
        val playerEngine: PlayerEngine,
    )

    private companion object {
        const val PLAYER_ID = "player"
        const val SLOT = "corelib_v1"
    }
}
