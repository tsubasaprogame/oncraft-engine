package org.oncraft.ui.cli.handler

import org.oncraft.core.errors.Result
import org.oncraft.ui.cli.CliContext
import org.oncraft.ui.cli.render.AnsiRenderer
import org.oncraft.ui.cli.render.StyledText

/**
 * Ensures galaxy is loaded into ctx.currentGalaxy and started in engine.
 * Idempotent. Extracted from QuestCli (TD-6a) as top-level to break
 * circular dependency between FlightHandler and GalaxyHandler.
 */
suspend fun ensureGalaxyLoaded(ctx: CliContext): Boolean {
    if (ctx.currentGalaxy != null) return true

    val ge = ctx.galaxyEngine ?: run {
        println(AnsiRenderer.render(StyledText.error(
            "[ensureGalaxy] GalaxyEngine not available"
        )))
        return false
    }
    val gs = ctx.galaxySource ?: run {
        println(AnsiRenderer.render(StyledText.error(
            "[ensureGalaxy] GalaxySource not available"
        )))
        return false
    }

    when (val loaded = gs.load()) {
        is Result.Success -> {
            val galaxy = loaded.value
            ctx.currentGalaxy = galaxy
            ctx.currentGalaxyFile = "milky_way.json"
            ge.start(galaxy)
            return true
        }
        is Result.Failure -> {
            println(AnsiRenderer.render(StyledText.error(loaded.error.message ?: "load failed")))
            return false
        }
    }
}
