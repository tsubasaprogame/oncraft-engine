package org.oncraft.app.slices.content

import org.oncraft.app.slices.core.AppConfig
import org.oncraft.app.slices.core.CoreSlices
import org.oncraft.app.source.FileAiProfileSource
import org.oncraft.app.source.FileAssetDefaultsSource
import org.oncraft.app.source.FileBlueprintSource
import org.oncraft.app.source.FileDialogueSource
import org.oncraft.app.source.FileFactionSource
import org.oncraft.app.source.FileGalaxySource
import org.oncraft.app.source.FileModuleSource
import org.oncraft.app.source.FilePlayerSource
import org.oncraft.app.source.FileTemplateSource
import org.oncraft.app.source.FileItemSource
import org.oncraft.app.source.FileMarketSource
import org.oncraft.app.source.FileActivitySource
import org.oncraft.app.source.FileHullSource
import org.oncraft.app.source.FileImageManifestSource
import org.oncraft.app.source.FileSocialConfigSource
import org.oncraft.app.source.FileStatConfigSource
import java.nio.file.Paths

/**
 * TD-6c: ContentSlices — источники контента.
 *
 * Правило: Content — только на bootstrap и lazy-load систем.
 * 
 * Удалено: questSource, questIndexSource, actionRegistry, formulaFacade
 * (переход на Activity system).
 */
data class ContentSlices(
    val templateSource: FileTemplateSource,
    val itemSource: FileItemSource,
    val marketSource: FileMarketSource,
    val factionSource: FileFactionSource,
    val blueprintSource: FileBlueprintSource,
    val moduleSource: FileModuleSource,
    val hullSource: FileHullSource,
    val aiProfileSource: FileAiProfileSource,
    val assetSource: FileAssetDefaultsSource,
    val dialogueSource: FileDialogueSource,
    val playerSource: FilePlayerSource,
    val galaxySource: FileGalaxySource,
    val activitySource: FileActivitySource,
    val statConfigSource: FileStatConfigSource,
    val socialConfigSource: FileSocialConfigSource,
    val imageManifestSource: FileImageManifestSource,
) {
    companion object {
        fun load(config: AppConfig, core: CoreSlices): ContentSlices {
            val templatesDir = Paths.get(
                System.getProperty("oncraft.templates.dir")
                    ?: "../content/templates"
            )
            val itemsDir = Paths.get(
                System.getProperty("oncraft.items.dir") ?: "content/items"
            )
            val marketsDir = Paths.get(
                System.getProperty("oncraft.markets.dir") ?: "content/markets"
            )
            val factionsDir = Paths.get(
                System.getProperty("oncraft.factions.dir") ?: "content/factions"
            )
            val blueprintsDir = Paths.get(
                System.getProperty("oncraft.blueprints.dir") ?: "content/blueprints"
            )
            val modulesDir = Paths.get(
                System.getProperty("oncraft.modules.dir") ?: "content/modules"
            )
            val hullsDir = Paths.get(
                System.getProperty("oncraft.hulls.dir") ?: "content/hulls"
            )
            val aiProfilesDir = Paths.get(
                System.getProperty("oncraft.aiProfiles.dir") ?: "content/ai_profiles"
            )
            val assetDefaultsDir = Paths.get(
                System.getProperty("oncraft.assetDefaults.dir")
                    ?: "content/blueprints/defaults"
            )
            val missionsDir = Paths.get(
                System.getProperty("oncraft.missions.dir") ?: "content/missions"
            )
            val dialoguesDir = Paths.get(
                System.getProperty("oncraft.dialogues.dir") ?: "content/dialogues"
            )
            val galaxyDir = Paths.get(
                System.getProperty("oncraft.galaxy.dir") ?: "content/galaxy"
            )
            val systemsDir = Paths.get(
                System.getProperty("oncraft.systems.dir") ?: "content/systems"
            )
            val activitiesDir = Paths.get(
                System.getProperty("oncraft.activities.dir") ?: "content/activities"
            )
            val statsDir = Paths.get(
                System.getProperty("oncraft.stats.dir") ?: "content/stats"
            )
            val socialDir = Paths.get(
                System.getProperty("oncraft.social.dir") ?: "content/social"
            )
            val imagesDir = Paths.get(
                System.getProperty("oncraft.images.dir") ?: "content/images"
            )

            return ContentSlices(
                templateSource = FileTemplateSource(templatesDir),
                itemSource = FileItemSource(itemsDir),
                marketSource = FileMarketSource(marketsDir),
                factionSource = FileFactionSource(factionsDir),
                blueprintSource = FileBlueprintSource(blueprintsDir),
                moduleSource = FileModuleSource(modulesDir),
                hullSource = FileHullSource(hullsDir),
                aiProfileSource = FileAiProfileSource(aiProfilesDir),
                assetSource = FileAssetDefaultsSource(assetDefaultsDir),
                dialogueSource = FileDialogueSource(dialoguesDir),
                playerSource = FilePlayerSource(config.saveDir),
                galaxySource = FileGalaxySource(galaxyDir, systemsDir),
                activitySource = FileActivitySource(activitiesDir),
                statConfigSource = FileStatConfigSource(statsDir),
                socialConfigSource = FileSocialConfigSource(socialDir),
                imageManifestSource = FileImageManifestSource(imagesDir),
            )
        }
    }
}
