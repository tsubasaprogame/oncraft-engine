package org.oncraft.render.bridge

import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderSnapshot
import kotlin.math.ceil
import kotlin.math.sqrt

/** Synthetic snapshot-only load for local render benchmarks; never mutates the domain session. */
object BenchmarkScene {
    private const val SPACING = 60f

    fun parseShipCount(raw: String?): Int {
        val count = raw?.toInt() ?: 0
        require(count >= 0) { "oncraft.render.shipCount must be non-negative" }
        return count
    }

    fun withShipCount(snapshot: RenderSnapshot, shipCount: Int): RenderSnapshot {
        if (shipCount <= snapshot.ships.size) return snapshot
        val template = snapshot.ships.firstOrNull() ?: return snapshot
        val columns = ceil(sqrt(shipCount.toDouble())).toInt()
        val additional = (snapshot.ships.size until shipCount).map { index ->
            template.copy(
                id = "benchmark-$index",
                player = false,
                position = RenderPoint(
                    x = (index % columns) * SPACING,
                    y = (index / columns) * SPACING,
                ),
                modules = emptyList(),
                weapons = emptyList(),
            )
        }
        return snapshot.copy(ships = snapshot.ships + additional)
    }
}
