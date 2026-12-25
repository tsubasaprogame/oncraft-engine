package org.oncraft.ironyard.demo

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Leaderboard ordering (`ranked`/`finish`) and car-root Euler heading contract. */
class IronYardRankingAndHeadingTest {
    @Test
    fun `ranked orders highest points first and breaks ties deterministically`() {
        val sim = IronYardSimulation()
        val c0 = sim.cars[0]
        val c1 = sim.cars[1]
        val c2 = sim.cars[2]
        c0.score = 100; sim.totals[0] = 100.0
        c1.score = 50; sim.totals[1] = 50.0
        c2.score = 300; sim.totals[2] = 300.0

        val order = sim.ranked(false).map { it.i }
        val pos0 = order.indexOf(c0.i)
        val pos1 = order.indexOf(c1.i)
        val pos2 = order.indexOf(c2.i)
        assertTrue(pos2 < pos0 && pos0 < pos1, "descending points: c2(300) before c0(100) before c1(50), got $order")

        // Tie on totals with live=true uses current heat score; tie on both uses higher hp then lower index.
        sim.totals[c1.i] = sim.totals[c0.i]
        assertTrue(sim.ranked(true).indexOfFirst { it.i == c0.i } < sim.ranked(true).indexOfFirst { it.i == c1.i })
        c1.hp = 70.0 // explicitly lower hp than c0 (100)
        assertTrue(sim.ranked(false).indexOfFirst { it.i == c1.i } < sim.ranked(false).indexOfFirst { it.i == c0.i } == false,
            "on equal totals and live=false hp tie-break puts higher-hp c0 above lower-hp c1")

        c1.hp = c0.hp
        assertTrue(sim.ranked(false).indexOfFirst { it.i == c0.i } < sim.ranked(false).indexOfFirst { it.i == c1.i },
            "full points+hp tie falls back to stable lower car index")
    }

    @Test
    fun `finish heat 3 crowns highest total and board totals never increase down the table`() {
        // Scenario A: player has highest accumulated total -> Champion of series.
        run {
            val sim = IronYardSimulation()
            sim.newHeat(3)
            sim.ready = 0.0
            for (c in sim.cars) {
                c.score = 0
                sim.totals[c.i] = 500.0 + c.i
            }
            sim.totals[sim.sel] = 5000.0
            sim.finish()
            assertEquals("Чемпион серии", sim.messageText)
            assertEquals(true, sim.boardRows.first().player, "champion player sits on row 1")
            val totals = sim.boardRows.map { it.total }
            assertEquals(totals.sortedDescending(), totals, "board totals descend down rows")
        }

        // Scenario B: another car leads -> player message place matches its row index.
        run {
            val sim = IronYardSimulation()
            sim.newHeat(3)
            sim.ready = 0.0
            for (c in sim.cars) {
                c.score = 0
                sim.totals[c.i] = 1000.0 + c.i * 10.0
            }
            // Put another car clearly above everyone, player clearly third overall.
            val others = sim.cars.filter { it.i != sim.sel }.map { it.i }
            sim.totals[others[0]] = 9000.0
            sim.totals[others[1]] = 8000.0
            sim.totals[sim.sel] = 3000.0
            sim.finish()
            assertEquals("Итог серии · 3 место", sim.messageText)
            val playerRow = sim.boardRows.indexOfFirst { it.player } + 1
            assertEquals(3, playerRow, "player row place equals message place")
            val totals = sim.boardRows.map { it.total }
            assertEquals(totals.sortedDescending(), totals)
        }
    }

    @Test
    fun `car root rotation keeps physics heading forward at every yaw including past 90 deg`() {
        val sim = IronYardSimulation()
        for (c in sim.cars) c.active = false
        val car = sim.cars[sim.sel]
        car.active = true
        car.pitch = 3.0
        car.roll = -2.0
        car.hop = 0.0
        car.sink = 0.0

        for (a in listOf(0.0, PI / 2, 2.4, PI, -1.8, 4.5, -4.9)) {
            car.A = a
            val root = IronYardVisuals.buildObjects(sim).first { it.index == car.sceneCar.rootObjectIndex }
            val rx = root.rotation.x
            val ry = root.rotation.y
            val rz = root.rotation.z
            assertEquals(a, ry, 1e-12, "rotation.y is exact heading c.A, never folded by asin")
            assertEquals(car.pitch / IronYardMath.DEG, rx, 1e-12)
            assertEquals(car.roll / IronYardMath.DEG, rz, 1e-12)

            // Client matrix M = Ry(ry) * Rx(rx) * Rz(rz) applied to local forward (0,0,1):
            // Rz leaves (0,0,1) invariant -> Rx -> (0, -sin rx, cos rx) -> Ry ->
            // (cos rx * sin ry, -sin rx, cos rx * cos ry). Horizontal forward must equal (sin a, cos a)!
            val fx = cos(rx) * sin(ry)
            val fz = cos(rx) * cos(ry)
            val hl = kotlin.math.hypot(fx, fz)
            assertEquals(sin(a), fx / hl, 1e-9, "rendered horizontal forward X matches physics heading at a=$a")
            assertEquals(cos(a), fz / hl, 1e-9, "rendered horizontal forward Z matches physics heading at a=$a")
        }
    }
}
