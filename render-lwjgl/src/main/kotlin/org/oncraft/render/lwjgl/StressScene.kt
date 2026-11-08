package org.oncraft.render.lwjgl

import org.oncraft.render.api.RenderBody
import org.oncraft.render.api.RenderBodyKind
import org.oncraft.render.api.RenderLocation
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object StressScene {
    fun snapshot(totalObjects: Int, tick: Long = 30L): RenderSnapshot {
        require(totalObjects > 0) { "stress count must be positive" }
        val ships = mutableListOf<RenderShip>()
        val bodies = mutableListOf<RenderBody>()
        var index = 0
        while (ships.size + bodies.size < totalObjects) {
            val angle = index * 2.399963229728653
            val distance = 30.0 + 12.0 * sqrt(index.toDouble())
            ships += RenderShip(
                id = "stress-ship-$index",
                player = index == 0,
                position = RenderPoint((cos(angle) * distance).toFloat(), (sin(angle) * distance).toFloat()),
                heading = (index * 37.0) % 360.0,
                speed = 0.0,
                hullHp = 100,
                maxHullHp = 100,
                shieldHp = 0,
                maxShieldHp = 0,
                modelId = "",
            )
            ++index
            if (ships.size + bodies.size >= totalObjects) break
            bodies += RenderBody(
                id = "stress-body-$index",
                kind = if (index % 5 == 0) RenderBodyKind.MOON else RenderBodyKind.PLANET,
                position = RenderPoint((cos(-angle) * distance).toFloat(), (sin(-angle) * distance).toFloat()),
                radius = (3 + index % 7).toFloat(),
                modelId = "",
            )
            ++index
        }
        return RenderSnapshot(
            sequence = 1,
            tick = tick,
            systemId = "stress",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = ships,
            bodies = bodies,
            location = RenderLocation(systemId = "stress"),
        )
    }
}
