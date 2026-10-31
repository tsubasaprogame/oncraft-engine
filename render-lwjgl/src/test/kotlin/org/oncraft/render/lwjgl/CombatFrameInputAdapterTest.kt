package org.oncraft.render.lwjgl

import org.joml.Vector3f
import org.junit.jupiter.api.Test
import org.oncraft.render.api.RenderCombat
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWeapon
import org.oncraft.render.api.RenderWeaponTarget
import org.oncraft.render.api.RenderWorldPhase
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CombatFrameInputAdapterTest {
    @Test
    fun `all nine number keys toggle sorted real weapon slots in planning`() {
        val adapter = adapter()
        val weapons = (1..9).map { weapon(it * 2) }.reversed()
        adapter.dispatchInput(snapshot(weapons = weapons)) {}

        CombatInputKey.entries.filter { it.weaponOrdinal != null }.forEach { key ->
            assertTrue(adapter.onKey(key).isEmpty())
        }

        assertEquals((2..18 step 2).toSet(), adapter.armedSlots)
    }

    @Test
    fun `arm all selects every available weapon in planning`() {
        val adapter = adapter()
        adapter.dispatchInput(snapshot(weapons = listOf(weapon(8), weapon(2), weapon(5)))) {}

        assertTrue(adapter.onKey(CombatInputKey.ARM_ALL).isEmpty())

        assertEquals(setOf(2, 5, 8), adapter.armedSlots)
    }

    @Test
    fun `clear targets emits visible clear commands in planning`() {
        val adapter = adapter()
        val targets = listOf(RenderWeaponTarget(8, "a"), RenderWeaponTarget(2, "b"))
        adapter.dispatchInput(snapshot(targets = targets)) {}

        val commands = adapter.onKey(CombatInputKey.CLEAR_TARGETS)

        assertEquals(listOf(2, 8), commands.map { it.slotIndex })
        assertTrue(commands.all { it.kind == RenderCommandKind.CLEAR_WEAPON_TARGET })
    }

    @Test
    fun `clear local drops armed selection in planning`() {
        val adapter = adapter()
        adapter.dispatchInput(snapshot()) {}
        adapter.onKey(CombatInputKey.WEAPON_1)

        assertTrue(adapter.onKey(CombatInputKey.CLEAR_LOCAL).isEmpty())

        assertTrue(adapter.armedSlots.isEmpty())
    }

    @Test
    fun `start turn emits a fresh command in planning`() {
        val adapter = adapter()
        adapter.dispatchInput(snapshot()) {}

        val commands = adapter.onKey(CombatInputKey.START_TURN)

        assertEquals(listOf(RenderCommandKind.START_TURN), commands.map { it.kind })
        assertEquals(listOf("cmd-1"), commands.map { it.commandId })
    }

    @Test
    fun `resolving rejects every combat key without commands or local changes`() {
        val adapter = adapter()
        adapter.dispatchInput(snapshot()) {}
        adapter.onKey(CombatInputKey.WEAPON_1)
        val before = adapter.armedSlots
        adapter.dispatchInput(
            snapshot(
                phase = RenderWorldPhase.RESOLVING,
                targets = listOf(RenderWeaponTarget(2, "npc")),
            ),
        ) {}

        CombatInputKey.entries.forEach { key ->
            assertTrue(adapter.onKey(key).isEmpty(), key.name)
            assertEquals(before, adapter.armedSlots, key.name)
        }
    }

    @Test
    fun `frame snapshot and target are updated before input dispatch`() {
        val adapter = adapter()
        adapter.dispatchInput(snapshot(weapons = listOf(weapon(2)))) {}
        val current = snapshot(weapons = listOf(weapon(8)), x = 50f, y = -20f)
        var callbackSnapshot: RenderSnapshot? = null

        adapter.dispatchInput(current) {
            callbackSnapshot = adapter.snapshot
            assertEquals(Vector3f(5f, 0f, 2f), adapter.target)
            adapter.onKey(CombatInputKey.WEAPON_1)
        }

        assertSame(current, callbackSnapshot)
        assertEquals(setOf(8), adapter.armedSlots)
    }

    @Test
    fun `resolving mouse assignment without combat is a no-op and stays armed`() {
        val adapter = adapter()
        adapter.dispatchInput(snapshot(combat = null)) {}
        adapter.onKey(CombatInputKey.WEAPON_1)
        val before = adapter.armedSlots
        adapter.dispatchInput(snapshot(phase = RenderWorldPhase.RESOLVING, combat = null)) {}

        val commands = adapter.assign("npc")

        assertTrue(commands.isEmpty())
        assertEquals(before, adapter.armedSlots)
    }

    private fun adapter(): CombatFrameInputAdapter {
        var nextId = 0
        return CombatFrameInputAdapter { "cmd-${++nextId}" }
    }

    private fun snapshot(
        phase: RenderWorldPhase = RenderWorldPhase.PLANNING,
        weapons: List<RenderWeapon> = listOf(weapon(2)),
        targets: List<RenderWeaponTarget> = emptyList(),
        x: Float = 0f,
        y: Float = 0f,
        combat: RenderCombat? = RenderCombat(
            turnNumber = 1,
            resolutionTicksTotal = 90,
            tickRemaining = 90,
            sharedTargetId = null,
            weaponTargets = targets,
        ),
    ) = RenderSnapshot(
        sequence = 1,
        tick = 1,
        systemId = "sol",
        worldPhase = phase,
        ships = listOf(
            ship("player", player = true, weapons = weapons, x = x, y = y),
            ship("npc"),
        ),
        bodies = emptyList(),
        combat = combat,
    )

    private fun ship(
        id: String,
        player: Boolean = false,
        weapons: List<RenderWeapon> = emptyList(),
        x: Float = 0f,
        y: Float = 0f,
    ) = RenderShip(
        id = id,
        player = player,
        position = RenderPoint(x, y),
        heading = 0.0,
        speed = 0.0,
        hullHp = 100,
        maxHullHp = 100,
        shieldHp = 0,
        maxShieldHp = 0,
        modelId = "scout",
        modules = emptyList(),
        weapons = weapons,
    )

    private fun weapon(slotIndex: Int) = RenderWeapon(
        slotIndex = slotIndex,
        moduleId = "laser_$slotIndex",
        damage = 10,
        range = 100,
        initiative = 1,
        damageType = "LASER",
    )
}
