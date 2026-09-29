package org.oncraft.ui.cli.render

import org.oncraft.entity.model.Coordinates
import org.oncraft.session.api.FlightSession

object SystemMapRenderer {

    private data class P(
        val c: Coordinates,
        val sym: Char,
        val prio: Int
    )

    fun render(session: FlightSession, width: Int = 50, height: Int = 20): String {
        val map = session.map
        val player = session.playerShip() ?: return ""
        val state = session.state
        val tick = state.tick

        val points = mutableListOf<P>()

        // star
        val starPos = Coordinates(map.width / 2, map.height / 2)
        points += P(starPos, '*', 1)

        // planets + moons
        map.planets.forEach { p ->
            val planetPos = p.positionAt(tick)
            points += P(planetPos, 'o', 3)
            p.moons.forEach { m ->
                points += P(p.positionOfMoon(m, tick), 'm', 4)
            }
        }

        // stations
        map.stations.forEach { s ->
            points += P(s.positionAt(tick), '#', 4)
        }

        // jumps
        map.jumpPoints.forEach { j ->
            points += P(j.coordinates, '^', 2)
        }

        // NPC
        state.ships.values.filter { it.shipId != player.shipId }
            .forEach { npc ->
                points += P(npc.coordinates, 'n', 10)
            }

        // player
        points += P(player.coordinates, '@', 100)

        if (points.isEmpty()) return ""

        val minX = points.minOf { it.c.x }
        val maxX = points.maxOf { it.c.x }
        val minY = points.minOf { it.c.y }
        val maxY = points.maxOf { it.c.y }

        val rangeX = maxX - minX
        val rangeY = maxY - minY
        if (rangeX == 0 && rangeY == 0) return ""

        val padX = (rangeX / 10).coerceAtLeast(1)
        val padY = (rangeY / 10).coerceAtLeast(1)

        val bMinX = minX - padX
        val bMaxX = maxX + padX
        val bMinY = minY - padY
        val bMaxY = maxY + padY

        val bRangeX = (bMaxX - bMinX).coerceAtLeast(1)
        val bRangeY = (bMaxY - bMinY).coerceAtLeast(1)

        val grid = Array(height) { CharArray(width) { '.' } }
        val prioGrid = Array(height) { IntArray(width) { -1 } }

        points.sortedBy { it.prio }.forEach { p ->
            val sx = ((p.c.x - bMinX) * (width - 1) / bRangeX).toInt().coerceIn(0, width - 1)
            val rawSy = ((p.c.y - bMinY) * (height - 1) / bRangeY).toInt().coerceIn(0, height - 1)
            val sy = height - 1 - rawSy
            if (p.prio > prioGrid[sy][sx]) {
                grid[sy][sx] = p.sym
                prioGrid[sy][sx] = p.prio
            }
        }

        val sb = StringBuilder()
        sb.append("+").append("-".repeat(width)).append("+").append('\n')
        grid.forEach { row ->
            sb.append("|").append(String(row)).append("|").append('\n')
        }
        sb.append("+").append("-".repeat(width)).append("+").append('\n')
        sb.append("  Legend: @ you  * star  o planet  m moon  # station  ^ jump  n NPC")
        return sb.toString()
    }
}
