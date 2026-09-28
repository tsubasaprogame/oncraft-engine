package org.oncraft.app.slices.content

import org.oncraft.app.source.FileBlueprintSource
import org.oncraft.app.source.FileFactionSource
import org.oncraft.app.source.FileModuleSource
import org.oncraft.app.source.FileTemplateSource
import org.oncraft.app.slices.core.AppConfig
import org.oncraft.app.slices.core.CoreSlices
import java.nio.file.Path
import java.nio.file.Paths

/**
 * TD-6c: ContentSlices — источники контента.
 *
 * Правило: Content — только на bootstrap и lazy-load.
 * Domain/Player/Session runtime работают через registry.
 *
 * Шаг 2a: 4 базовых источника. Остальные — шаг 2b.
 */
data class ContentSlices(
    val templateSource: FileTemplateSource,
    val factionSource: FileFactionSource,
    val blueprintSource: FileBlueprintSource,
    val moduleSource: FileModuleSource,
) {
    companion object {
        fun load(config: AppConfig, core: CoreSlices): ContentSlices {
            val templatesDir = Paths.get(
                System.getProperty("oncraft.templates.dir")
                    ?: "app/src/main/resources/templates"
            )
            val factionsDir = Paths.get(
                System.getProperty("oncraft.factions.dir")
                    ?: "content/factions"
            )
            val blueprintsDir = Paths.get(
                System.getProperty("oncraft.blueprints.dir")
                    ?: "content/blueprints"
            )
            val modulesDir = Paths.get(
                System.getProperty("oncraft.modules.dir")
                    ?: "content/modules"
            )
            return ContentSlices(
                templateSource = FileTemplateSource(templatesDir),
                factionSource = FileFactionSource(factionsDir),
                blueprintSource = FileBlueprintSource(blueprintsDir),
                moduleSource = FileModuleSource(modulesDir),
            )
        }
    }
}
