package org.oncraft.app.slices.registry

import java.nio.file.Paths
import kotlinx.coroutines.runBlocking
import org.oncraft.app.slices.content.ContentSlices
import org.oncraft.app.slices.core.AppConfig
import org.oncraft.app.slices.core.CoreSlices
import org.oncraft.blueprint.engine.AssetRegistry
import org.oncraft.blueprint.model.BlueprintRegistry
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.blueprint.model.HullRegistry
import org.oncraft.combat.model.AiProfileRegistry
import org.oncraft.core.errors.Result
import org.oncraft.dialogue.engine.DialogueRegistry
import org.oncraft.faction.model.FactionRegistry
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ImageManifest
import org.oncraft.market.model.Market
import org.oncraft.social.model.SocialConfig
import org.oncraft.stat.model.StatConfig
import org.oncraft.template.model.TemplateRegistry
import org.oncraft.validator.filterDuplicates
import org.oncraft.content.validator.ActivityReferenceValidator
import org.oncraft.content.validator.AudioIdValidator
import org.oncraft.content.validator.BlueprintValidator
import org.oncraft.content.validator.GraphValidator
import org.oncraft.content.validator.MechanicsValidator
import org.oncraft.content.validator.PlaceholderValidator
import org.oncraft.content.validator.ContentSnapshot
import org.oncraft.content.validator.Severity
import org.oncraft.galaxy.model.Galaxy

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
    val dialogue: DialogueRegistry,
    val module: ModuleRegistry,
    val hull: HullRegistry,
    val aiProfile: AiProfileRegistry,
    val asset: AssetRegistry,
    val activity: ActivityRegistry,
    val market: Map<String, Market>,
    val statConfigs: Map<String, StatConfig>,
    val socialConfigs: Map<String, SocialConfig>,
    /** ACTIVITY Фаза 4a: каталог картинок. Пустой, если манифеста нет. */
    val imageManifest: ImageManifest = ImageManifest(),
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
            val dialogue = DialogueRegistry()
            val module = ModuleRegistry()
            val hull = HullRegistry()
            val aiProfile = AiProfileRegistry()
            val asset = AssetRegistry()
            val activity = ActivityRegistry()

            try {
                (content.templateSource.load() as? Result.Success)?.value
                    ?.let { filterDuplicates(it, { t -> t.id }, "template") }
                    ?.forEach { template.register(it) }
            } catch (e: Exception) {
                System.err.println("Warning: failed to load templates: ${e.message}")
            }
            try {
                (content.itemSource.load() as? Result.Success)?.value
                    ?.let { filterDuplicates(it, { t -> t.id }, "item") }
                    ?.forEach { template.register(it) }
            } catch (e: Exception) {
                System.err.println("Warning: failed to load items: ${e.message}")
            }
            try {
                (runBlocking { content.factionSource.load() } as? Result.Success)?.value
                    ?.let { filterDuplicates(it, { f -> f.id }, "faction") }
                    ?.forEach { faction.register(it) }
            } catch (e: Exception) {
                System.err.println("Warning: failed to load factions: ${e.message}")
            }
            try {
                (content.blueprintSource.load() as? Result.Success)?.value
                    ?.let { filterDuplicates(it, { b -> b.id }, "blueprint") }
                    ?.forEach { blueprint.register(it) }
            } catch (e: Exception) {
                System.err.println("Warning: failed to load blueprints: ${e.message}")
            }
            try {
                (content.moduleSource.load() as? Result.Success)?.value
                    ?.let { filterDuplicates(it, { m -> m.id }, "module") }
                    ?.forEach { module.register(it) }
            } catch (e: Exception) {
                System.err.println("Warning: failed to load modules: ${e.message}")
            }
            try {
                (content.hullSource.load() as? Result.Success)?.value
                    ?.let { filterDuplicates(it, { h -> h.id }, "hull") }
                    ?.forEach { hull.register(it) }
            } catch (e: Exception) {
                System.err.println("Warning: failed to load hulls: ${e.message}")
            }
            try {
                (content.aiProfileSource.load() as? Result.Success)?.value
                    ?.let { filterDuplicates(it, { p -> p.id }, "aiProfile") }
                    ?.forEach { aiProfile.register(it) }
            } catch (e: Exception) {
                System.err.println("Warning: failed to load ai profiles: ${e.message}")
            }
            try {
                (content.assetSource.load() as? Result.Success)?.value
                    ?.forEach { entry -> asset.register(entry.type, entry.asset) }
            } catch (e: Exception) {
                System.err.println("Warning: failed to load asset defaults: ${e.message}")
            }
            try {
                (content.dialogueSource.load() as? Result.Success)?.value
                    ?.let { filterDuplicates(it, { d -> d.id }, "dialogue") }
                    ?.forEach { dialogue.register(it) }
            } catch (e: Exception) {
                System.err.println("Warning: failed to load dialogues: ${e.message}")
            }
            try {
                (content.activitySource.load() as? Result.Success)?.value
                    ?.let { filterDuplicates(it, { a -> a.id }, "activity") }
                    ?.forEach { activity.register(it) }
            } catch (e: Exception) {
                System.err.println("Warning: failed to load activities: ${e.message}")
            }
            val market: Map<String, Market> = try {
                (content.marketSource.load() as? Result.Success)?.value
                    ?.let { filterDuplicates(it, { m -> m.facilityId }, "market") }
                    ?.associateBy { it.facilityId }
                    ?: emptyMap()
            } catch (e: Exception) {
                System.err.println("Warning: failed to load markets: ${e.message}")
                emptyMap()
            }
            System.err.println("Loaded ${market.size} markets")

            val statConfigs: Map<String, StatConfig> = try {
                (content.statConfigSource.load() as? Result.Success)?.value
                    ?: emptyMap()
            } catch (e: Exception) {
                System.err.println("Warning: failed to load stat configs: ${e.message}")
                emptyMap()
            }
            System.err.println("Loaded ${statConfigs.size} stat configs")

            val socialConfigs: Map<String, SocialConfig> = try {
                (content.socialConfigSource.load() as? Result.Success)?.value
                    ?: emptyMap()
            } catch (e: Exception) {
                System.err.println("Warning: failed to load social configs: ${e.message}")
                emptyMap()
            }
            System.err.println("Loaded ${socialConfigs.size} social configs")

            System.err.println("Loaded ${template.size()} templates")
            System.err.println("Loaded ${faction.size()} factions")
            System.err.println("Loaded ${blueprint.size()} blueprints")
            System.err.println("Loaded ${module.size()} modules")
            System.err.println("Loaded ${hull.size()} hulls")
            System.err.println("Loaded ${aiProfile.size()} ai profiles")
            System.err.println("Loaded ${asset.size()} asset defaults")
            System.err.println("Loaded ${dialogue.size()} dialogues")
            System.err.println("Loaded ${activity.size()} activities")

            // ACTIVITY Фаза 4a: каталог картинок.
            // Отсутствие манифеста — норма (квест работает без картинок).
            // Битый манифест или пропавшие файлы — предупреждение в stderr,
            // а не молчание: без этого ссылки на картинки мертвы без следов.
            //
            // Манифест загружается ДО валидации: ActivityReferenceValidator
            // сверяет Step.imageId с уже загруженными id, а не читает файлы сам.
            val imageManifest: ImageManifest = try {
                when (val r = content.imageManifestSource.load()) {
                    is Result.Success -> {
                        val problems = content.imageManifestSource.verify(r.value)
                        problems.forEach {
                            System.err.println("Warning: image manifest: $it")
                        }
                        if (r.value.images.isNotEmpty()) {
                            System.err.println(
                                "Loaded ${r.value.images.size} image entries" +
                                    if (problems.isEmpty()) "" else " (${problems.size} problems)"
                            )
                        }
                        r.value
                    }
                    is Result.Failure -> {
                        System.err.println(
                            "Warning: image manifest failed: ${r.error.message}"
                        )
                        ImageManifest()
                    }
                }
            } catch (e: Exception) {
                System.err.println("Warning: failed to load image manifest: ${e.message}")
                ImageManifest()
            }

            // TD-6c: buildContentSnapshot + валидация контента.
            // Skip битого, warning в stderr (ERROR-only + top warnings).
            try {
                val snapshot = buildContentSnapshot(content, core, faction,
                    blueprint, dialogue)
                val assetsRoot = Paths.get(System.getProperty("oncraft.assets.dir") ?: "content/assets")
                    .toAbsolutePath().normalize()
                val contentRoot = System.getProperty("oncraft.content.dir")?.let(Paths::get)
                    ?: assetsRoot.parent
                runValidators(
                    blueprint,
                    snapshot,
                    activity,
                    contentRoot,
                    assetsRoot,
                    imageManifest.ids(),
                )
            } catch (e: Exception) {
                System.err.println("Warning: content validation failed: ${e.message}")
            }

            return RegistrySlices(
                template = template,
                faction = faction,
                blueprint = blueprint,
                dialogue = dialogue,
                module = module,
                hull = hull,
                aiProfile = aiProfile,
                asset = asset,
                activity = activity,
                market = market,
                statConfigs = statConfigs,
                socialConfigs = socialConfigs,
                imageManifest = imageManifest,
            )
        }

        /**
         * TD-6c: собрать ContentSnapshot из реальных данных.
         *
         * systemIds/planetIds/facilityIds — из galaxy (runBlocking, т.к. suspend).
         * Если galaxy не загрузилась — EMPTY (валидаторы spatial пропустят).
         */
        private fun buildContentSnapshot(
            content: ContentSlices,
            core: CoreSlices,
            faction: FactionRegistry,
            blueprint: BlueprintRegistry,
            dialogue: DialogueRegistry,
        ): ContentSnapshot {
            var systemIds: Set<String> = emptySet()
            var planetIds: Set<String> = emptySet()
            var facilityIds: Set<String> = emptySet()
            var stationIds: Set<String> = emptySet()

            try {
                val galaxyResult = kotlinx.coroutines.runBlocking {
                    content.galaxySource.load()
                }
                if (galaxyResult is Result.Success) {
                    val galaxy = galaxyResult.value
                    systemIds = galaxy.systems.keys
                    planetIds = galaxy.systems.values
                        .flatMap { it.planets }
                        .map { it.id }
                        .toSet()
                    facilityIds = galaxy.systems.values
                        .flatMap { it.planets }
                        .flatMap { it.facilities }
                        .map { it.id }
                        .toSet()
                    stationIds = galaxy.systems.values
                        .flatMap { it.stations }
                        .map { it.stationId }
                        .toSet()
                }
            } catch (e: Exception) {
                System.err.println("Warning: galaxy load for snapshot failed: ${e.message}")
            }

            return ContentSnapshot(
                systemIds = systemIds,
                planetIds = planetIds,
                facilityIds = facilityIds,
                factionIds = faction.ids(),
                blueprintIds = blueprint.all().map { it.id }.toSet(),
                dialogueIds = dialogue.all().map { it.id }.toSet(),
                stationIds = stationIds,
            )
        }

        /**
         * TD-6c: валидация контента. ERROR-only в stderr (по правилу
         * «не спамить, но не крашить»). WARNING — top-20 суммарно.
         */
        private fun runValidators(
            blueprint: BlueprintRegistry,
            snapshot: ContentSnapshot,
            activity: ActivityRegistry,
            contentRoot: java.nio.file.Path,
            assetsRoot: java.nio.file.Path,
            imageIds: Set<String>,
        ) {
            val allIssues = mutableListOf<org.oncraft.content.validator.ValidationIssue>()

            // Аудио остаётся необязательным: без каталога ресурсов — WARNING,
            // а конкретная отсутствующая ссылка в контенте — ERROR.
            try {
                allIssues += AudioIdValidator.validateContent(contentRoot, assetsRoot)
            } catch (e: Exception) {
                System.err.println("Warning: AudioIdValidator failed: ${e.message}")
            }

            try {
                val bpReport = BlueprintValidator().validate(blueprint.all(), snapshot)
                allIssues += bpReport.issues
            } catch (e: Exception) {
                System.err.println("Warning: BlueprintValidator failed: ${e.message}")
            }

            // ACTIVITY Фаза 6: проверка плейсхолдеров в текстах квестов.
            // Без неё опечатка вроде {credits_total} доходит до игрока:
            // он видит фигурные скобки и решает, что игра сломана.
            try {
                activity.all().forEach { act ->
                    allIssues += PlaceholderValidator.validate(act)
                }
            } catch (e: Exception) {
                System.err.println("Warning: PlaceholderValidator failed: ${e.message}")
            }

            // ACTIVITY Фаза 6: связность графа (битые nextStepId).
            // Инцидент 2026-10-27: правка подписи попала в nextStepId,
            // JSON остался валидным, и ловилось это только прогоном тестов.
            try {
                val knownIds = activity.all().map { it.id }.toSet()
                activity.all().forEach { act ->
                    allIssues += GraphValidator.validate(act, knownIds)
                }
            } catch (e: Exception) {
                System.err.println("Warning: GraphValidator failed: ${e.message}")
            }

            // ACTIVITY Фаза 5: согласованность mechanics с содержимым.
            // Действие с выключенной механикой молча ничего не делает —
            // автор ищет причину в движке вместо своего JSON.
            try {
                activity.all().forEach { act ->
                    allIssues += MechanicsValidator.validate(act)
                }
            } catch (e: Exception) {
                System.err.println("Warning: MechanicsValidator failed: ${e.message}")
            }

            // ACTIVITY: ссылки шагов на каталог картинок и на системы/facility.
            // До этого Step.imageId проверялся только документацией, а опечатка
            // доходила до игрока как placeholder «Нет в каталоге».
            try {
                allIssues += ActivityReferenceValidator.validate(
                    activities = activity.all(),
                    knownImageIds = imageIds,
                    knownSystemIds = snapshot.systemIds,
                    knownFacilityIds = snapshot.facilityIds,
                    knownStationIds = snapshot.stationIds,
                )
            } catch (e: Exception) {
                System.err.println("Warning: ActivityReferenceValidator failed: ${e.message}")
            }

            val errors = allIssues.filter { it.severity == Severity.ERROR }
            val warnings = allIssues.filter { it.severity == Severity.WARNING }

            errors.forEach { issue ->
                System.err.println("[ContentValidator] ERROR ${issue.source}: ${issue.message}")
            }
            if (errors.isNotEmpty()) {
                System.err.println("[ContentValidator] ${errors.size} ERROR(s) found")
            }

            val limit = 20
            warnings.take(limit).forEach { issue ->
                System.err.println("[ContentValidator] WARNING ${issue.source}: ${issue.message}")
            }
            if (warnings.size > limit) {
                System.err.println(
                    "[ContentValidator] ... and ${warnings.size - limit} more warnings"
                )
            }
        }
    }
}
