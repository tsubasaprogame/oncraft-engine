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
    val factionSource: FileFactionSource,
    val blueprintSource: FileBlueprintSource,
    val moduleSource: FileModuleSource,
    val aiProfileSource: FileAiProfileSource,
    val assetSource: FileAssetDefaultsSource,
    val missionSource: FileMissionSource,
    val dialogueSource: FileDialogueSource,
    val playerSource: FilePlayerSource,
    val questSource: FileQuestSource,
    val questIndexSource: FileQuestIndexSource,
    val galaxySource: FileGalaxySource,
) {
    companion object {
        fun load(config: AppConfig, core: CoreSlices): ContentSlices {
            val templatesDir = Paths.get(
                System.getProperty("oncraft.templates.dir")
                    ?: "app/src/main/resources/templates"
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

            return ContentSlices(
                templateSource = FileTemplateSource(templatesDir),
                factionSource = FileFactionSource(factionsDir),
                blueprintSource = FileBlueprintSource(blueprintsDir),
                moduleSource = FileModuleSource(modulesDir),
                aiProfileSource = FileAiProfileSource(aiProfilesDir),
                assetSource = FileAssetDefaultsSource(assetDefaultsDir),
                missionSource = FileMissionSource(missionsDir),
                dialogueSource = FileDialogueSource(dialoguesDir),
                playerSource = FilePlayerSource(config.saveDir),
                questSource = FileQuestSource(config.baseDir),
                questIndexSource = FileQuestIndexSource(config.baseDir),
                galaxySource = FileGalaxySource(galaxyDir, systemsDir),
            )
        }
    }
}
