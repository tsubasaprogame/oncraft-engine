package org.oncraft.app.slices.registry

import kotlinx.coroutines.runBlocking
import org.oncraft.app.slices.content.ContentSlices
import org.oncraft.app.slices.core.AppConfig
import org.oncraft.app.slices.core.CoreSlices
import org.oncraft.blueprint.engine.AssetRegistry
import org.oncraft.blueprint.model.BlueprintRegistry
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.combat.model.AiProfileRegistry
import org.oncraft.core.errors.Result
import org.oncraft.dialogue.engine.DialogueRegistry
import org.oncraft.faction.model.FactionRegistry
import org.oncraft.mission.engine.MissionRegistry
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.template.model.TemplateRegistry

/**
 * TD-6c: RegistrySlices — индексы по blueprint'ам.
 *
 * Загружаются один раз при bootstrap из ContentSlices.
 * Runtime работает через registry, не через sources.
 *
 * ПРИМЕЧАНИЕ: упрощённая версия без ContentValidator и filterDuplicates.
 * Валидация и исправление — отдельные шаги (шаг 5-6 TD-6c).
 */
data class RegistrySlices(
    val template: TemplateRegistry,
    val faction: FactionRegistry,
    val blueprint: BlueprintRegistry,
    val mission: MissionRegistry,
    val dialogue: DialogueRegistry,
    val module: ModuleRegistry,
    val aiProfile: AiProfileRegistry,
    val asset: AssetRegistry,
    val activity: ActivityRegistry,
) {
    companion object {
        fun load(
            config: AppConfig,
            core: CoreSlices,
            content: ContentSlices,
        ): RegistrySlices {
            val template = TemplateRegistry()
            val faction = FactionRegistry()
            val blueprint = BlueprintRegistry()
            val mission = MissionRegistry()
            val dialogue = DialogueRegistry()
            val module = ModuleRegistry()
            val aiProfile = AiProfileRegistry()
            val asset = AssetRegistry()
            val activity = ActivityRegistry()

            (content.templateSource.load() as? Result.Success)?.value?.forEach {
                template.register(it)
            }
            (runBlocking { content.factionSource.load() } as? Result.Success)?.value?.forEach {
                faction.register(it)
            }
            (content.blueprintSource.load() as? Result.Success)?.value?.forEach {
                blueprint.register(it)
            }
            (content.moduleSource.load() as? Result.Success)?.value?.forEach {
                module.register(it)
            }
            (content.aiProfileSource.load() as? Result.Success)?.value?.forEach {
                aiProfile.register(it)
            }
            (content.assetSource.load() as? Result.Success)?.value?.forEach { entry ->
                asset.register(entry.type, entry.asset)
            }
            (content.missionSource.load() as? Result.Success)?.value?.forEach {
                mission.register(it)
            }
            (content.dialogueSource.load() as? Result.Success)?.value?.forEach {
                dialogue.register(it)
            }
            (content.activitySource.load() as? Result.Success)?.value?.forEach {
                activity.register(it)
            }

            System.err.println("Loaded ${template.size()} templates")
            System.err.println("Loaded ${faction.size()} factions")
            System.err.println("Loaded ${blueprint.size()} blueprints")
            System.err.println("Loaded ${module.size()} modules")
            System.err.println("Loaded ${aiProfile.size()} ai profiles")
            System.err.println("Loaded ${asset.size()} asset defaults")
            System.err.println("Loaded ${mission.size()} missions")
            System.err.println("Loaded ${dialogue.size()} dialogues")
            System.err.println("Loaded ${activity.size()} activities")

            return RegistrySlices(
                template = template,
                faction = faction,
                blueprint = blueprint,
                mission = mission,
                dialogue = dialogue,
                module = module,
                aiProfile = aiProfile,
                asset = asset,
                activity = activity,
            )
        }
    }
}
