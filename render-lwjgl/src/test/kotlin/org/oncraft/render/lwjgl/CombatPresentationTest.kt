package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import org.oncraft.render.api.RenderCombat
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderShot
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWeapon
import org.oncraft.render.api.RenderWeaponTarget
import org.oncraft.render.api.RenderWorldPhase
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CombatPresentationTest {
    @Test
    fun `hp fractions are clamped and zero maximum hp is safe`() {
        val model = CombatPresentation(
            snapshot(
                ships = listOf(
                    ship("below", hullHp = -5, maxHullHp = 100),
                    ship("above", hullHp = 150, maxHullHp = 100),
                    ship("half", hullHp = 50, maxHullHp = 100),
                    ship("zero", hullHp = 10, maxHullHp = 0),
                ),
            ),
        )

        val fractions = model.ships.associate { it.shipId to it.hpFraction }
        assertEquals(0f, fractions.getValue("below"))
        assertEquals(1f, fractions.getValue("above"))
        assertEquals(0.5f, fractions.getValue("half"))
        assertEquals(0f, fractions.getValue("zero"))
    }

    @Test
    fun `hud exposes exact hull values for player and selected target only`() {
        val player = ship("player", player = true, hullHp = 73, maxHullHp = 200, shieldHp = 999)
        val npc = ship("npc", hullHp = 40, maxHullHp = 100, shieldReductionPercent = 35)
        val model = CombatPresentation(
            snapshot(listOf(player, npc), combat(sharedTargetId = "npc")),
        )

        assertEquals("73 / 200", model.hud.player?.text)
        assertEquals("40 / 100", model.hud.target?.text)
        assertEquals("ХОД 1", model.hud.turnText)
        assertEquals("РАЗРЕШЕНИЕ", model.hud.phaseText)
        assertEquals(90, model.hud.remainingTicks)
    }

    @Test
    fun `hud hides missing panels and clamps countdown`() {
        val noPlayer = CombatPresentation(snapshot(listOf(ship("npc"))))
        val resolving = CombatPresentation(
            snapshot(
                listOf(ship("player", player = true)),
                combat().copy(tickRemaining = -4),
            ),
        )

        assertNull(noPlayer.hud.player)
        assertNull(noPlayer.hud.target)
        assertNull(noPlayer.hud.turnText)
        assertNull(noPlayer.hud.phaseText)
        assertNull(noPlayer.hud.remainingTicks)
        assertEquals(0, resolving.hud.remainingTicks)
    }

    @Test
    fun `hud uses first assigned weapon target when shared target is missing`() {
        val player = ship(
            "player",
            player = true,
            weapons = listOf(weapon(8), weapon(2)),
        )
        val model = CombatPresentation(
            snapshot(
                listOf(player, ship("first"), ship("second")),
                combat(
                    targets = listOf(
                        RenderWeaponTarget(8, "second"),
                        RenderWeaponTarget(2, "first"),
                    ),
                ),
            ),
        )

        assertEquals("first", model.hud.target?.shipId)
    }

    @Test
    fun `no combat leaves weapons untargeted while preserving ordered slot presentation`() {
        val player = ship("player", player = true, weapons = listOf(weapon(8), weapon(2)))

        val model = CombatPresentation(snapshot(ships = listOf(player)), armedSlots = setOf(8))

        assertFalse(model.inCombat)
        assertEquals(listOf(2, 8), model.slots.map { it.slotIndex })
        assertEquals(listOf(false, true), model.slots.map { it.armed })
        assertTrue(model.slots.all { it.targetId == null })
        assertTrue(model.slots.all { !it.inRange })
    }

    @Test
    fun `per-slot target overrides shared fallback and range is measured in game coordinates`() {
        val player = ship(
            "player",
            player = true,
            weapons = listOf(weapon(7, range = 100), weapon(2, range = 100)),
        )
        val near = ship("near", x = 30f, y = 40f)
        val far = ship("far", x = 200f)
        val combat = combat(
            sharedTargetId = "near",
            targets = listOf(RenderWeaponTarget(7, "far")),
        )

        val model = CombatPresentation(snapshot(listOf(player, near, far), combat))
        val shared = model.slots.first { it.slotIndex == 2 }
        val override = model.slots.first { it.slotIndex == 7 }

        assertEquals("near", shared.targetId)
        assertEquals(50.0, shared.distance!!, 0.0001)
        assertTrue(shared.inRange)
        assertEquals("far", override.targetId)
        assertEquals(200.0, override.distance!!, 0.0001)
        assertFalse(override.inRange)
    }

    @Test
    fun `target exactly at weapon range is in range`() {
        val player = ship("player", player = true, weapons = listOf(weapon(2, range = 50)))
        val boundary = ship("boundary", x = 30f, y = 40f)

        val model = CombatPresentation(
            snapshot(listOf(player, boundary), combat(sharedTargetId = "boundary")),
        )

        assertEquals(50.0, model.slots.single().distance!!, 0.0001)
        assertTrue(model.slots.single().inRange)
    }

    @Test
    fun `missing target and missing player do not invent range data`() {
        val player = ship("player", player = true, weapons = listOf(weapon(2)))
        val missing = CombatPresentation(
            snapshot(listOf(player), combat(sharedTargetId = "missing")),
        )
        val noPlayer = CombatPresentation(snapshot(listOf(ship("npc")), combat()))

        assertEquals("missing", missing.slots.single().targetId)
        assertNull(missing.slots.single().distance)
        assertFalse(missing.slots.single().inRange)
        assertTrue(noPlayer.slots.isEmpty())
    }

    @Test
    fun `slot pips follow weapon order and expose armed and range colors`() {
        val player = ship(
            "player",
            player = true,
            weapons = listOf(weapon(7, range = 20), weapon(2, range = 100)),
        )
        val npc = ship("npc", x = 30f, y = 40f)

        val model = CombatPresentation(
            snapshot(listOf(player, npc), combat(sharedTargetId = "npc")),
            armedSlots = setOf(7),
        )

        assertEquals(listOf(2, 7), model.slotPips.map { it.slotIndex })
        assertEquals(listOf(0, 1), model.slotPips.map { it.ordinal })
        assertEquals(CombatPresentationColor.OUT_OF_RANGE.rgba, model.slotPips[0].color)
        assertEquals(CombatPresentationColor.ARMED.rgba, model.slotPips[1].color)
        assertEquals(CombatPresentationColor.IN_RANGE.rgba, model.slotPips[0].targetColor)
        assertEquals(CombatPresentationColor.OUT_OF_RANGE.rgba, model.slotPips[1].targetColor)
    }

    @Test
    fun `target marker uses selected color and actual sparse slot digits`() {
        val player = ship(
            "player",
            player = true,
            weapons = listOf(weapon(8, range = 20), weapon(2, range = 100)),
        )
        val npc = ship("npc", x = 30f, y = 40f)

        val model = CombatPresentation(
            snapshot(listOf(player, npc), combat(sharedTargetId = "npc")),
        )

        val marker = model.targetMarkers.single()
        assertEquals("npc", marker.shipId)
        assertEquals(CombatPresentationColor.SELECTED.rgba, marker.color)
        assertEquals(listOf(2, 8), marker.digits.map { it.slotIndex })
        assertEquals(
            listOf(CombatPresentationColor.IN_RANGE.rgba, CombatPresentationColor.OUT_OF_RANGE.rgba),
            marker.digits.map { it.color },
        )
    }

    @Test
    fun `range rings are emitted only for armed weapons`() {
        val player = ship(
            "player",
            player = true,
            x = 10f,
            y = 20f,
            weapons = listOf(weapon(7, range = 20), weapon(2, range = 100)),
        )

        val model = CombatPresentation(
            snapshot(listOf(player, ship("npc")), combat()),
            armedSlots = setOf(7),
        )

        val ring = model.rangeRings.single()
        assertEquals(7, ring.slotIndex)
        assertEquals(RenderPoint(10f, 20f), ring.center)
        assertEquals(20f, ring.radius)
        assertEquals(CombatPresentationColor.ARMED.rgba, ring.color)
    }

    @Test
    fun `beams contain active timeline shots only`() {
        val active = ActiveVolleyShot(shot(volleyIndex = 1, targetId = "near"), ageTicks = 0f)
        val expired = ActiveVolleyShot(shot(volleyIndex = 2, targetId = "old"), ageTicks = 99f)

        val model = CombatPresentation(
            snapshot(listOf(ship("player", player = true), ship("near")), combat()),
            activeShots = listOf(active, expired),
        )

        val beam = model.beams.single()
        assertEquals(1, beam.volleyIndex)
        assertEquals("near", beam.targetId)
        assertEquals(RenderPoint(0f, 0f), beam.from)
        assertEquals(RenderPoint(10f, 0f), beam.to)
        assertEquals(1f, beam.color.alpha)
    }

    @Test
    fun `destruction effects are exposed without reinterpreting snapshots`() {
        val destruction = ActiveDestruction("npc", RenderPoint(30f, 40f), 0.25f)

        val model = CombatPresentation(
            snapshot(listOf(ship("npc", hullHp = 0))),
            destructions = listOf(destruction),
        )

        assertEquals(listOf(destruction), model.destructions)
    }

    @Test
    fun `presents only the player autopilot route`() {
        val player = ship(
            "player",
            player = true,
            x = 10f,
            y = 20f,
            autopilotTarget = RenderPoint(120f, 240f),
        )
        val npc = ship("npc", autopilotTarget = RenderPoint(500f, 600f))

        val model = CombatPresentation(snapshot(listOf(player, npc)))

        assertEquals(RenderPoint(10f, 20f), model.autopilot?.from)
        assertEquals(RenderPoint(120f, 240f), model.autopilot?.target)
        assertEquals("АВТОПИЛОТ  120 : 240", model.hud.autopilotText)
        assertNull(CombatPresentation(snapshot(listOf(npc))).autopilot)
    }

    @Test
    fun `presents basic flight controls outside combat`() {
        val model = CombatPresentation(snapshot(listOf(ship("player", player = true))))

        assertEquals(
            "ЛКМ: маршрут   ПКМ: камера   Колесо: масштаб   L: посадка",
            model.hud.controlsText,
        )
    }

    private fun shot(volleyIndex: Int, targetId: String) = RenderShot(
        shooterId = "player",
        targetId = targetId,
        from = RenderPoint(0f, 0f),
        to = RenderPoint(10f, 0f),
        damage = 10,
        moduleId = "laser_mk1",
        slotIndex = 2,
        damageType = "LASER",
        volleyIndex = volleyIndex,
        delayTicks = 0,
    )

    private fun snapshot(
        ships: List<RenderShip>,
        combat: RenderCombat? = null,
    ) = RenderSnapshot(
        sequence = 1,
        tick = 1,
        systemId = "sol",
        worldPhase = if (combat == null) RenderWorldPhase.PLANNING else RenderWorldPhase.RESOLVING,
        ships = ships,
        bodies = emptyList(),
        combat = combat,
    )

    private fun combat(
        sharedTargetId: String? = null,
        targets: List<RenderWeaponTarget> = emptyList(),
    ) = RenderCombat(
        turnNumber = 1,
        resolutionTicksTotal = 90,
        tickRemaining = 90,
        sharedTargetId = sharedTargetId,
        weaponTargets = targets,
    )

    private fun ship(
        id: String,
        player: Boolean = false,
        hullHp: Int = 100,
        maxHullHp: Int = 100,
        shieldHp: Int = 0,
        shieldReductionPercent: Int = 0,
        x: Float = 0f,
        y: Float = 0f,
        weapons: List<RenderWeapon> = emptyList(),
        autopilotTarget: RenderPoint? = null,
    ) = RenderShip(
        id = id,
        player = player,
        position = RenderPoint(x, y),
        heading = 0.0,
        speed = 0.0,
        hullHp = hullHp,
        maxHullHp = maxHullHp,
        shieldHp = shieldHp,
        maxShieldHp = 0,
        modelId = "scout",
        modules = emptyList(),
        weapons = weapons,
        shieldReductionPercent = shieldReductionPercent,
        autopilotTarget = autopilotTarget,
    )

    private fun weapon(slotIndex: Int, range: Int = 100) = RenderWeapon(
        slotIndex = slotIndex,
        moduleId = "laser_$slotIndex",
        damage = 10,
        range = range,
        initiative = 1,
        damageType = "LASER",
    )
}
