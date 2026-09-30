package org.oncraft.app.slices.root

import kotlinx.coroutines.runBlocking
import org.oncraft.app.slices.content.ContentSlices
import org.oncraft.app.slices.core.AppConfig
import org.oncraft.app.slices.core.CoreSlices
import org.oncraft.app.slices.domain.DomainSlices
import org.oncraft.app.slices.player.PlayerSlices
import org.oncraft.app.slices.registry.RegistrySlices
import org.oncraft.app.slices.session.SessionSlices
import org.oncraft.tick.model.TickConfig
import kotlin.random.Random

/**
 * TD-6c: RootSlices — фасад всех 6 slices.
 *
 * bootstrap(args) — единственная точка входа. Вызывается в Main.kt.
 * UI получает RootSlices и читает через facade extension'ы.
 */
data class RootSlices(
    val config: AppConfig,
    val core: CoreSlices,
    val content: ContentSlices,
    val registry: RegistrySlices,
    val domain: DomainSlices,
    val player: PlayerSlices,
    val session: SessionSlices,
) {
    companion object {
        suspend fun bootstrap(args: Array<String>): RootSlices {
            val config = AppConfig.fromArgs(args)

            val core = CoreSlices.load(
                tickConfig = TickConfig,
                rng = Random(config.gameSeed),
            )
            val content = ContentSlices.load(config, core)
            val registry = RegistrySlices.load(config, core, content)
            val domain = DomainSlices.load(
                config = config,
                core = core,
                registry = registry,
                actionRegistry = content.actionRegistry,
                formulaFacade = content.formulaFacade,
            )
            val player = PlayerSlices.load(
                config = config,
                core = core,
                playerSource = content.playerSource,
                registry = registry,
                domain = domain,
            )
            val session = SessionSlices.load(
                config, core, content, registry, domain, player,
            )

            return RootSlices(
                config = config,
                core = core,
                content = content,
                registry = registry,
                domain = domain,
                player = player,
                session = session,
            )
        }
    }
}
