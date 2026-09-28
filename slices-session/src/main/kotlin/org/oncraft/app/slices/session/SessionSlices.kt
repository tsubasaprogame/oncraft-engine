package org.oncraft.app.slices.session

import kotlinx.coroutines.runBlocking
import org.oncraft.app.combat.ModuleWeaponResolver
import org.oncraft.app.dialogue.PlayerDialogueActionApplier
import org.oncraft.app.slices.core.AppConfig
import org.oncraft.app.slices.core.CoreSlices
import org.oncraft.app.slices.content.ContentSlices
import org.oncraft.app.slices.domain.DomainSlices
import org.oncraft.app.slices.player.PlayerSlices
import org.oncraft.app.slices.registry.RegistrySlices
import org.oncraft.app.system.SystemSession
import org.oncraft.app.system.SystemSpawner
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.ui.cli.FlightSession
import org.oncraft.world.engine.InstanceRegistry

/**
 * TD-6c: SessionSlices — runtime сессии.
 *
 * MVP:
 *  - sessionLoader — заглушка { null }. Реальная реализация — 4e-2.
 *  - AggregateTicker.NOOP, SystemRuntimeFactory.ROUND_TRIP_NOOP — заглушки.
 *
 * Правило: SessionSlices владеет runtime-инстансами, но НЕ PlayerState.
 * PlayerState — в PlayerEngine, который создан фабрикой из PlayerSlices.
 */
data class SessionSlices(
    val instanceRegistry: InstanceRegistry,
    val systemSpawner: SystemSpawner,
    val moduleWeaponResolver: ModuleWeaponResolver,
    val playerEngine: PlayerEngine,
    val dialogueActionApplier: PlayerDialogueActionApplier,
    val sessionCache: MutableMap<String, SystemSession>,
    val sessionLoader: (String) -> FlightSession?,
    val aggregateTicker: AggregateTicker,
    val runtimeFactory: SystemRuntimeFactory,
) {
    companion object {
        fun load(
            config: AppConfig,
            core: CoreSlices,
            content: ContentSlices,
            registry: RegistrySlices,
            domain: DomainSlices,
            player: PlayerSlices,
        ): SessionSlices {
            // 1. Загрузить PlayerState (suspend через runBlocking — временно)
            val loadResult = runBlocking { content.playerSource.load() }
            val initialPlayer = when (loadResult) {
                is org.oncraft.core.errors.Result.Success -> loadResult.value
                is org.oncraft.core.errors.Result.Failure ->
                    error("Failed to load player: ${loadResult.error.message}")
            }

            // 2. PlayerEngine через фабрику (НЕ хранит в PlayerSlices)
            val playerEngine = player.playerFactory("local_player", initialPlayer)

            // 3. dialogueActionApplier через фабрику
            val dialogueActionApplier = player.dialogueActionApplierFactory(
                playerEngine,
                domain.missionEngine,
            )

            // 4. Простые инстансы
            val instanceRegistry = InstanceRegistry()
            val systemSpawner = SystemSpawner(
                blueprints = registry.blueprint,
                spawner = domain.blueprintSpawner,
                instances = instanceRegistry,
            )
            val moduleWeaponResolver = ModuleWeaponResolver(registry.module)

            // 5. sessionLoader — заглушка. Реальная реализация — 4e-2.
            val sessionCache = mutableMapOf<String, SystemSession>()
            val sessionLoader: (String) -> FlightSession? = { null }

            // 6. Заглушки
            val aggregateTicker = AggregateTicker.NOOP
            val runtimeFactory = SystemRuntimeFactory.ROUND_TRIP_NOOP

            return SessionSlices(
                instanceRegistry = instanceRegistry,
                systemSpawner = systemSpawner,
                moduleWeaponResolver = moduleWeaponResolver,
                playerEngine = playerEngine,
                dialogueActionApplier = dialogueActionApplier,
                sessionCache = sessionCache,
                sessionLoader = sessionLoader,
                aggregateTicker = aggregateTicker,
                runtimeFactory = runtimeFactory,
            )
        }
    }
}
