package org.oncraft.ui.cli.handler

import org.oncraft.core.errors.Result
import org.oncraft.entity.model.Coordinates
import org.oncraft.flight.engine.ShipCommand
import org.oncraft.galaxy.model.GalaxyState
import org.oncraft.tick.model.TimeScale
import org.oncraft.ui.cli.CliContext
import org.oncraft.session.api.FlightSession
import org.oncraft.ui.cli.render.AnsiRenderer
import org.oncraft.ui.cli.render.StyledText

/**
 * Flight handlers extracted from QuestCli (TD-6a.1).
 * Uses ctx for state and top-level ensureGalaxyLoaded/showSystemState
 * to avoid circular dependency with future GalaxyHandler.
 */
class FlightHandler(
    private val ctx: CliContext,
    private val savePlayerState: suspend () -> Unit
) {

    suspend fun handleThrust(amount: Double) {
        val session = requireSession() ?: return
        val clamped = amount.coerceIn(0.0, 1.0)
        val cmd = ShipCommand(thrust = clamped, turn = 0.0)
        session.applyCommand(cmd)
        println(AnsiRenderer.render(StyledText.success(
            ctx.messages.get("cli.thrust_applied", clamped)
        )))
    }

    suspend fun handleTurn(direction: String, amount: Double) {
        val session = requireSession() ?: return
        val turnAmount = if (direction == "left") -amount else amount
        val cmd = ShipCommand(thrust = 0.0, turn = turnAmount)
        session.applyCommand(cmd)
        println(AnsiRenderer.render(StyledText.success(
            ctx.messages.get("cli.turn_applied", direction, amount)
        )))
    }

    suspend fun handleTurnDegrees(degrees: Double) {
        val session = requireSession() ?: return
        val ship = session.playerShip() ?: return

        val currentDeg = Math.toDegrees(ship.heading)
        var diff = degrees - currentDeg
        while (diff > 180.0) diff -= 360.0
        while (diff < -180.0) diff += 360.0

        val maxPerStep = 22.5
        val sign = if (diff < 0) -1.0 else 1.0
        var remaining = kotlin.math.abs(diff)
        while (remaining > 0.01) {
            val step = kotlin.math.min(remaining, maxPerStep)
            val fraction = step / maxPerStep
            session.applyCommand(ShipCommand(thrust = 0.0, turn = sign * fraction))
            remaining -= step
        }

        val newShip = session.playerShip()
        val rawDeg = newShip?.let { Math.toDegrees(it.heading) } ?: degrees
        val normalized = ((rawDeg % 360) + 360) % 360
        val degStr = String.format(java.util.Locale.US, "%.1f", normalized)
        println(AnsiRenderer.render(StyledText.success("Heading set: ${degStr} deg")))
        showSystemState(ctx, session)
    }

    suspend fun handleAutopilot(targetId: String) {
        val session = requireSession() ?: return

        val coordsFromNumbers = parseCoordinates(targetId)
        if (coordsFromNumbers != null) {
            session.setAutopilotTarget(coordsFromNumbers)
            println(AnsiRenderer.render(StyledText.success(
                ctx.messages.get("cli.autopilot_set", "(${coordsFromNumbers.x}, ${coordsFromNumbers.y})")
            )))
            return
        }

        when (session.setAutopilotTargetById(targetId)) {
            is Result.Success -> {
                println(AnsiRenderer.render(StyledText.success(
                    ctx.messages.get("cli.autopilot_set", targetId)
                )))
            }
            is Result.Failure -> {
                println(AnsiRenderer.render(StyledText.error(
                    ctx.messages.get("cli.autopilot_target_not_found", targetId)
                )))
            }
        }
    }

    suspend fun handleTick(count: Int?) {
        val session = requireSession() ?: return
        if (count != null && count == 0) {
            showSystemState(ctx, session)
            return
        }
        val n = count ?: 1
        session.tick(n)
        println(AnsiRenderer.render(StyledText.success(
            ctx.messages.get("cli.tick_advanced", n)
        )))
        showSystemState(ctx, session)
    }

    suspend fun handleSpeed(scale: Double) {
        val session = requireSession() ?: return
        val timeScale = TimeScale.of(scale)
        session.setTimeScale(timeScale)
        println(AnsiRenderer.render(StyledText.success(
            ctx.messages.get("cli.speed_set", scale)
        )))
    }

    suspend fun handleEnterSystem(systemId: String) {
        val loader = ctx.sessionLoader ?: run {
            println(AnsiRenderer.render(StyledText.error("Session loader not available")))
            return
        }
        val session = loader(systemId) ?: run {
            println(AnsiRenderer.render(StyledText.error(
                ctx.messages.get("cli.system_map_not_found", systemId)
            )))
            return
        }
        ctx.systemSession = session

        if (!ensureGalaxyLoaded(ctx)) return

        val galaxy = ctx.currentGalaxy
        val ge = ctx.galaxyEngine
        if (galaxy != null && ge != null) {
            val current = (ge.current() as? Result.Success)?.value
            val newGalaxyState = GalaxyState.Active(
                galaxyId = galaxy.id,
                currentSystemId = systemId,
                currentPlanetId = null,
                currentFacilityId = null,
                fuel = current?.fuel ?: 20,
                visitedSystemIds = (current?.visitedSystemIds ?: emptySet()) + systemId
            )
            ge.restore(galaxy, newGalaxyState)
        }

        println(AnsiRenderer.render(StyledText.success(
            ctx.messages.get("cli.entered_system", systemId)
        )))
        savePlayerState()
        showSystemState(ctx, session)
    }

    private fun requireSession(): FlightSession? {
        val s = ctx.systemSession
        if (s == null) {
            println(AnsiRenderer.render(StyledText.warning(ctx.messages.get("cli.no_system_session"))))
        }
        return s
    }

    private fun parseCoordinates(s: String): Coordinates? {
        val parts = s.trim().split("\\s+".toRegex())
        if (parts.size != 2) return null
        val x = parts[0].toIntOrNull() ?: return null
        val y = parts[1].toIntOrNull() ?: return null
        return Coordinates(x, y)
    }
}
