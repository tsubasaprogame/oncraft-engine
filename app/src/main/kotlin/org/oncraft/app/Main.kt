package org.oncraft.app

import kotlinx.coroutines.runBlocking
import org.oncraft.app.ai.StubQuestGenerator
import org.oncraft.quest.model.QuestGenerator
import org.oncraft.template.model.TemplateRegistry
import org.oncraft.ship.model.ShipInstance
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.save.model.GameSaveService
import org.oncraft.save.model.SaveFormat
import org.oncraft.save.model.SaveMigrator
import org.oncraft.save.model.SaveRegistry
import org.oncraft.save.model.migrations.V1ToV2Migration
import org.oncraft.save.model.migrations.V2ToV3Migration
import org.oncraft.save.model.migrations.V3ToV4Migration
import org.oncraft.app.save.sections.PlayerSaveSection
import org.oncraft.app.save.sections.MultiplayerSaveSection
import org.oncraft.app.save.sections.QuestSaveSection
import org.oncraft.app.save.sections.GalaxySaveSection
import org.oncraft.app.save.sections.RngSaveSection
import org.oncraft.app.dialogue.PlayerDialogueActionApplier
import org.oncraft.ui.cli.QuestCli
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

internal fun createStarterShip(
    templateRegistry: TemplateRegistry
): ShipInstance {
    val template = templateRegistry.get("starter_ship")
        as? org.oncraft.template.model.ShipTemplate
    return if (template != null) {
        org.oncraft.ship.model.ShipFactory.create(
            template, customName = "Scout Mk I"
        )
    } else {
        ShipInstance(
            id = org.oncraft.ship.model.ShipFactory.newId(),
            templateId = "starter_ship",
            name = "Scout Mk I",
            hullHp = 100, maxHullHp = 100,
            shieldHp = 50, maxShieldHp = 50,
            fuel = 20.0, maxFuel = 20.0,
            cargoCapacity = 10, speed = 5,
            stats = emptyMap()
        )
    }
}

fun main(args: Array<String>) {
    // Force UTF-8 for Windows console to avoid mojibake in PowerShell
    System.setOut(PrintStream(System.out, true, "UTF-8"))
    System.setErr(PrintStream(System.err, true, "UTF-8"))

    runBlocking {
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
            migrations = listOf(
                V1ToV2Migration(migrationMapper),
                V2ToV3Migration(migrationMapper),
                V3ToV4Migration(migrationMapper)
            ),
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

