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
import org.oncraft.core.errors.Result
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.inventory.model.Inventory
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.save.model.GameSaveService
import org.oncraft.save.model.SaveFormat
import org.oncraft.save.model.SaveMigrator
import org.oncraft.save.model.SaveRegistry
import org.oncraft.stat.model.StatConfig
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CorelibSaveRoundTripTest {

    @TempDir
    lateinit var tempDir: Path

    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    @Test
    fun `corelib v1 save round-trip preserves active quest state`() = runBlocking {
        val activity = loadActivity()
        val statConfig = loadStatConfig()
        val fixture = fixture(activity, statConfig)

        try {
            assertTrue(fixture.slices.accept(activity.id), "corelib не принялся")
            assertTrue(
                fixture.slices.chooseStep(activity.id, "d0_silent"),
                "d0_silent не применился",
            )
            val before = activePlayer(fixture.playerEngine)
            assertEquals(
                "d1_morning",
                before.activities.findActive(activity.id)?.currentStepId,
            )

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
            assertEquals(SaveFormat.CURRENT_VERSION, loaded.formatVersion)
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

            val restoredActivity = assertNotNull(after.activities.findActive(activity.id))
            assertEquals("d1_morning", restoredActivity.currentStepId)
            assertTrue(restoredActivity.questStats.isNotEmpty(), "questStats потеряны")
        } finally {
            fixture.slices.close()
        }
    }

    private fun fixture(activity: Activity, statConfig: StatConfig): Fixture {
        val registry = ActivityRegistry().also { it.register(activity) }
        val statConfigs = mapOf(activity.statConfigId!! to statConfig)
        val eventBus = InMemoryEventBus()
        val playerEngine = PlayerEngine(PLAYER_ID, emptyPlayer(), eventBus)
        val slices = ActivitySlices(
            engine = ActivityEngine(registry, statConfigs),
            registry = registry,
            playerEngine = playerEngine,
            eventBus = eventBus,
            playerId = PLAYER_ID,
            itemChecker = ItemChecker { _, _ -> true },
            statConfigs = statConfigs,
        )
        return Fixture(slices, playerEngine)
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
        val playerEngine: PlayerEngine,
    )

    private companion object {
        const val PLAYER_ID = "player"
        const val SLOT = "corelib_v1"
    }
}
