package org.oncraft.ui.cli.handler

import org.oncraft.space.model.GridNavigator
import org.oncraft.ui.cli.CliContext
import org.oncraft.session.api.FlightSession
import org.oncraft.ui.cli.render.AnsiRenderer
import org.oncraft.ui.cli.render.Style
import org.oncraft.ui.cli.render.StyledText
import org.oncraft.ui.cli.render.SystemMapRenderer

fun showSystemState(ctx: CliContext, session: FlightSession) {
    val messages = ctx.messages
    val state = session.state
    val map = session.map
    val player = session.playerShip() ?: return

    println(AnsiRenderer.render(StyledText.header(
        messages.get("cli.space_title", map.id)
    )))
    println()

    val mapRendered = SystemMapRenderer.render(session)
    if (mapRendered.isNotEmpty()) {
        println(mapRendered)
        println()
    }

    println(AnsiRenderer.render(StyledText.of(
        messages.get("cli.space_ship", player.ship.name), Style.PARAM
    )))
    println("  Position: (${player.coordinates.x}, ${player.coordinates.y})")
    val vxStr = String.format(java.util.Locale.US, "%.1f", player.velocity.vx)
    val vyStr = String.format(java.util.Locale.US, "%.1f", player.velocity.vy)
    val spdStr = String.format(java.util.Locale.US, "%.1f", player.speed)
    println("  Velocity: ($vxStr, $vyStr)  speed $spdStr")
    val headingDegrees = ((Math.toDegrees(player.heading) % 360) + 360) % 360
    val headingDeg = String.format(java.util.Locale.US, "%.0f", headingDegrees)
    println("  Heading: ${headingDeg} deg")
    val hullStr = "${player.ship.hullHp}/${player.ship.maxHullHp}"
    val shieldStr = "${player.ship.shieldHp}/${player.ship.maxShieldHp}"
    val fuelStr = String.format(java.util.Locale.US, "%.1f", player.ship.fuel)
    val maxFuelStr = String.format(java.util.Locale.US, "%.1f", player.ship.maxFuel)
    println("  Hull: $hullStr  Shield: $shieldStr  Fuel: $fuelStr/$maxFuelStr")
    println()

    val navTick = session.state.tick

    println(AnsiRenderer.render(StyledText.subheader("  Navigation:")))
    map.planets.forEach { p ->
        val planetPos = p.positionAt(navTick)
        val dist = GridNavigator.distance(player.coordinates, planetPos)
        val distStr = String.format(java.util.Locale.US, "%.0f", dist)
        println("    Planet ${p.id.padEnd(20)} (${planetPos.x}, ${planetPos.y})  dist $distStr")
    }
    map.stations.forEach { s ->
        val stationPos = s.positionAt(navTick)
        val dist = GridNavigator.distance(player.coordinates, stationPos)
        val distStr = String.format(java.util.Locale.US, "%.0f", dist)
        println("    Station ${s.stationId.padEnd(20)} (${stationPos.x}, ${stationPos.y})  dist $distStr")
    }
    map.jumpPoints.forEach { j ->
        val dist = GridNavigator.distance(player.coordinates, j.coordinates)
        val distStr = String.format(java.util.Locale.US, "%.0f", dist)
        println("    Jump ${j.targetSystemId.padEnd(20)} (${j.coordinates.x}, ${j.coordinates.y})  dist $distStr")
    }
    println()

    val npcs = state.ships.values.filter { it.shipId != player.shipId }
    if (npcs.isNotEmpty()) {
        println(AnsiRenderer.render(StyledText.subheader("  Contacts:")))
        npcs.forEach { npc ->
            val dist = GridNavigator.distance(player.coordinates, npc.coordinates)
            val distStr = String.format(java.util.Locale.US, "%.0f", dist)
            val faction = npc.faction?.padEnd(12) ?: "-".padEnd(12)
            val shipName = npc.ship.name.padEnd(20)
            println("    $faction $shipName  id=${npc.shipId}  (${npc.coordinates.x}, ${npc.coordinates.y})  dist $distStr")
        }
        println()
    }

    val targetCoords = player.targetCoordinates
    if (targetCoords != null) {
        println(AnsiRenderer.render(StyledText.of(
            "  Autopilot: -> (${targetCoords.x}, ${targetCoords.y})",
            Style.SUCCESS
        )))
    }
    println()
    val timeScaleVal = session.gameTime.timeScale.value
    println("  Tick ${state.tick}  Scale ${timeScaleVal}x  Commands: thrust, turn, autopilot, tick, speed, land, combat, help")
}
