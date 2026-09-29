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
import org.oncraft.app.dialogue.PlayerDialogueActionApplier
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

        val ctx = createAppContext(args)

        val dialogueActionApplier = PlayerDialogueActionApplier(
            playerEngine = ctx.playerEngine,
            missionEngine = ctx.missionEngine
        )

        val cli = QuestCli(
            engine = ctx.questEngine,
            questSource = ctx.questSource,
            galaxyEngine = ctx.galaxyEngine,
            galaxySource = ctx.galaxySource,
            playerEngine = ctx.playerEngine,
            multiplayerEngine = ctx.multiplayerEngine,
            templateRegistry = ctx.templateRegistry,
            itemResolver = ctx.itemResolver,
            eventBusHolder = ctx.eventBusHolder,
            blueprintRegistry = ctx.blueprintRegistry,
            blueprintSpawner = ctx.blueprintSpawner,
            missionEngine = ctx.missionEngine,
            missionRegistry = ctx.missionRegistry,
            dialogueEngine = ctx.dialogueEngine,
            dialogueRegistry = ctx.dialogueRegistry,
            dialogueActionApplier = dialogueActionApplier,
            playerSource = ctx.playerSource,
            factionRegistry = ctx.factionRegistry,
            sessionLoader = ctx.sessionLoader
        )

        val migrationMapper = ObjectMapper()
            .registerModule(KotlinModule.Builder().build())
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

        val saveMigrator = SaveMigrator(
            migrations = emptyList(),
            currentVersion = SaveFormat.CURRENT_VERSION
        )

        val saveRegistry = SaveRegistry().apply {
            register(PlayerSaveSection(ctx.playerEngine))
            register(QuestSaveSection(ctx.questEngine) { cli.currentQuestFile })
            register(GalaxySaveSection(ctx.galaxyEngine) { cli.currentGalaxyFile })
            register(RngSaveSection { ctx.gameSeed })
            register(MultiplayerSaveSection(ctx.multiplayerEngine))
        }

        val gameSaveService = GameSaveService(
            saveDir = ctx.saveDir,
            registry = saveRegistry,
            playerNameProvider = { "Ranger" },
            migrator = saveMigrator
        )

        cli.attachSaveService(gameSaveService)
        cli.run()
    }
}

