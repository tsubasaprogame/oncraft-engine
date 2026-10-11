package org.oncraft.app

import kotlinx.coroutines.runBlocking
import org.oncraft.app.ai.StubQuestGenerator
import org.oncraft.quest.model.QuestGenerator
import org.oncraft.template.model.TemplateRegistry
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.save.model.GameSaveService
import org.oncraft.save.model.SaveFormat
import org.oncraft.save.model.SaveMigrator
import org.oncraft.save.model.SaveRegistry
import org.oncraft.app.save.sections.PlayerSaveSection
import org.oncraft.app.save.sections.MultiplayerSaveSection
import org.oncraft.app.save.sections.QuestSaveSection
import org.oncraft.app.save.sections.GalaxySaveSection
import org.oncraft.app.save.sections.RngSaveSection
import org.oncraft.app.save.sections.InstanceSaveSection
import org.oncraft.app.slices.root.RootSlices
import org.oncraft.app.slices.root.*
import org.oncraft.ui.cli.QuestCli
import org.oncraft.app.settings.SettingsStore
import org.oncraft.core.settings.AppSettings
import org.oncraft.audio.AudioEngine
import java.io.File
import java.io.PrintStream

/**
 * Main entry point for OnCraft Quest Manager.
 *
 * Assembles the dependency graph:
 *   QuestActionRegistry -> QuestEngine -> QuestCli
 *   FileQuestSource -> QuestSource (via LoadableQuestSource adapter)
 *   SaveRegistry + GameSaveService -> save system
 *   StubQuestGenerator -> QuestGenerator (TODO: replace with real AI)
 */

fun main(args: Array<String>) {
    // Force UTF-8 for Windows console to avoid mojibake in PowerShell
    System.setOut(PrintStream(System.out, true, "UTF-8"))
    System.setErr(PrintStream(System.err, true, "UTF-8"))

    runBlocking {
        // c.8.1: загрузить settings до инициализации UI.
        val savesDir = File(System.getProperty("oncraft.saves.dir") ?: "saves")
        val settingsStore = SettingsStore(savesDir)
        val initialSettings = settingsStore.load()
        org.oncraft.audio.AudioEngine.masterVolume = initialSettings.masterVolume
        org.oncraft.audio.AudioEngine.musicSpaceVolume = initialSettings.musicSpaceVolume
        org.oncraft.audio.AudioEngine.musicPlanetVolume = initialSettings.musicPlanetVolume
        org.oncraft.audio.AudioEngine.uiVolume = initialSettings.uiVolume
        org.oncraft.audio.AudioEngine.combatVolume = initialSettings.combatVolume

        val root = RootSlices.bootstrap(args)

        val cli = QuestCli(
            engine = root.domain.questEngine,
            questSource = root.content.questSource,
            galaxyEngine = root.domain.galaxyEngine,
            galaxySource = root.content.galaxySource,
            playerEngine = root.session.playerEngine,
            multiplayerEngine = root.domain.multiplayerEngine,
            templateRegistry = root.registry.template,
            itemResolver = root.domain.itemResolver,
            eventBusHolder = root.core.eventBusHolder,
            blueprintRegistry = root.registry.blueprint,
            blueprintSpawner = root.domain.blueprintSpawner,
            missionEngine = root.domain.missionEngine,
            missionRegistry = root.registry.mission,
            dialogueEngine = root.domain.dialogueEngine,
            dialogueRegistry = root.registry.dialogue,
            dialogueActionApplier = root.session.dialogueActionApplier,
            playerSource = root.content.playerSource,
            factionRegistry = root.registry.faction,
            sessionLoader = root.session.sessionLoader,
            instanceRestoreHook = { instances ->
                root.session.instanceRegistry.load(instances)
                root.session.sessionCache.clear()
            }
        )

        val migrationMapper = ObjectMapper()
            .registerModule(KotlinModule.Builder().build())
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

        val saveMigrator = SaveMigrator(
            migrations = emptyList(),
            currentVersion = SaveFormat.CURRENT_VERSION
        )

        val saveRegistry = SaveRegistry().apply {
            register(PlayerSaveSection(root.session.playerEngine))
            register(QuestSaveSection(root.domain.questEngine) { cli.currentQuestFile })
            register(GalaxySaveSection(root.domain.galaxyEngine) { cli.currentGalaxyFile })
            register(RngSaveSection { root.config.gameSeed })
            register(MultiplayerSaveSection(root.domain.multiplayerEngine))
            register(InstanceSaveSection(root.session.instanceRegistry))
        }

        val gameSaveService = GameSaveService(
            saveDir = root.config.saveDir,
            registry = saveRegistry,
            playerNameProvider = { "Ranger" },
            migrator = saveMigrator
        )

        cli.attachSaveService(gameSaveService)
        cli.run()
}
}