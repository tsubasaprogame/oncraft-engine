package org.oncraft.app

import kotlinx.coroutines.runBlocking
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
import org.oncraft.app.save.sections.GalaxySaveSection
import org.oncraft.app.save.sections.RngSaveSection
import org.oncraft.app.save.sections.InstanceSaveSection
import org.oncraft.app.save.sections.MarketSaveSection
import org.oncraft.app.slices.root.RootSlices
import org.oncraft.app.slices.root.*
import org.oncraft.app.settings.SettingsStore
import org.oncraft.audio.AudioEngine
import java.io.File
import java.io.PrintStream

/**
 * Main entry point for OnCraft CLI.
 * 
 * После удаления legacy quest/mission system — минимальный bootstrap.
 * Основной UI — :ui-desktop.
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

        val migrationMapper = ObjectMapper()
            .registerModule(KotlinModule.Builder().build())
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

        val saveMigrator = SaveMigrator(
            migrations = emptyList(),
            currentVersion = SaveFormat.CURRENT_VERSION
        )

        val saveRegistry = SaveRegistry().apply {
            register(PlayerSaveSection(root.session.playerEngine))
            register(GalaxySaveSection(root.domain.galaxyEngine) { null })
            register(RngSaveSection { root.config.gameSeed })
            register(MultiplayerSaveSection(root.domain.multiplayerEngine))
            register(InstanceSaveSection(root.session.instanceRegistry))
            register(MarketSaveSection(root.session.marketSlices))
        }

        val gameSaveService = GameSaveService(
            saveDir = root.config.saveDir,
            registry = saveRegistry,
            playerNameProvider = { "Ranger" },
            migrator = saveMigrator
        )

        println("[CLI] OnCraft CLI initialized. Use :ui-desktop for the main UI.")
        println("[CLI] Save system ready at: ${root.config.saveDir}")
    }
}
