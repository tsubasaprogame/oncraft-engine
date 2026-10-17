package org.oncraft.app.slices.content

import org.oncraft.app.slices.core.AppConfig
import org.oncraft.app.slices.core.CoreSlices
import org.oncraft.app.source.FileAiProfileSource
import org.oncraft.app.source.FileAssetDefaultsSource
import org.oncraft.app.source.FileBlueprintSource
import org.oncraft.app.source.FileDialogueSource
import org.oncraft.app.source.FileFactionSource
import org.oncraft.app.source.FileGalaxySource
import org.oncraft.app.source.FileMissionSource
import org.oncraft.app.source.FileModuleSource
import org.oncraft.app.source.FilePlayerSource
import org.oncraft.app.source.FileQuestIndexSource
import org.oncraft.app.source.FileQuestSource
import org.oncraft.app.source.FileTemplateSource
import org.oncraft.app.source.FileItemSource
import org.oncraft.app.source.FileMarketSource
import org.oncraft.app.source.FileActivitySource
import org.oncraft.app.source.FileHullSource
import org.oncraft.app.source.FileSocialConfigSource
import org.oncraft.app.source.FileStatConfigSource
import org.oncraft.engine.action.QuestActionRegistry
import org.oncraft.formula.FormulaContext
import org.oncraft.formula.Value
import org.oncraft.quest.model.validation.QuestValidator
import java.nio.file.Paths

/**
 * TD-6c: ContentSlices — источники контента.
 *
 * Правило: Content — только на bootstrap и lazy-load систем.
 *
 * ВАЖНО: FileXxxSource физически живут в :app (пока). Здесь — только
 * ссылки. Перенос в :slices-content — шаг 2c, когда AppContext будет
 * удалён. Сейчас временная зависимость :slices-content → :app.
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
    val missionSource: FileMissionSource,
    val dialogueSource: FileDialogueSource,
    val playerSource: FilePlayerSource,
    val questSource: FileQuestSource,
    val questIndexSource: FileQuestIndexSource,
    val galaxySource: FileGalaxySource,
    val activitySource: FileActivitySource,
    val statConfigSource: FileStatConfigSource,
    val socialConfigSource: FileSocialConfigSource,
    val actionRegistry: QuestActionRegistry,
    val formulaFacade: (String, FormulaContext) -> Value,
) {
    companion object {
        fun load(config: AppConfig, core: CoreSlices): ContentSlices {
            val templatesDir = Paths.get(
                System.getProperty("oncraft.templates.dir")
                    ?: "app/src/main/resources/templates"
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
                System.getProperty("oncraft.galaxy.dir") ?: "app/src/main/resources/galaxy"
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

            val formulaFacade = QuestActions.buildFormulaFacade(config.gameSeed)
            val actionRegistry = QuestActions.buildRegistry(formulaFacade)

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
                missionSource = FileMissionSource(missionsDir),
                dialogueSource = FileDialogueSource(dialoguesDir),
                playerSource = FilePlayerSource(config.saveDir),
                questSource = FileQuestSource(
                    baseDir = config.baseDir,
                    language = "en",
                    validator = QuestValidator(),
                    registeredActionIds = actionRegistry.allIds(),
                ),
                questIndexSource = FileQuestIndexSource(config.baseDir),
                galaxySource = FileGalaxySource(galaxyDir, systemsDir),
                activitySource = FileActivitySource(activitiesDir),
                statConfigSource = FileStatConfigSource(statsDir),
                socialConfigSource = FileSocialConfigSource(socialDir),
                actionRegistry = actionRegistry,
                formulaFacade = formulaFacade,
            )
        }
    }
}
