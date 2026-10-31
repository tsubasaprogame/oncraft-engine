package org.oncraft.render.lwjgl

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
import kotlin.test.assertTrue

class CombatInputControllerTest {
    @Test
    fun `sparse weapons can be multi-selected and toggled off independently`() {
        val controller = CombatInputController { "cmd" }

        controller.toggleWeapon(7)
        controller.toggleWeapon(2)
        assertEquals(setOf(2, 7), controller.armedSlots)

        controller.toggleWeapon(7)
        assertEquals(setOf(2), controller.armedSlots)

        controller.clearLocal()
        assertTrue(controller.armedSlots.isEmpty())
    }

    @Test
    fun `arm all uses only the player weapons and their real slot indexes`() {
        val controller = CombatInputController { "cmd" }

        controller.armAll(snapshot())

        assertEquals(setOf(2, 5, 8), controller.armedSlots)
    }

    @Test
    fun `assign emits one combat start and a fresh command for every selected slot`() {
        var nextId = 0
        val controller = CombatInputController { "cmd-${++nextId}" }
        controller.toggleWeapon(7)
        controller.toggleWeapon(2)

        val commands = controller.assign("pirate", snapshot())

        assertEquals(
            listOf(
                RenderCommandKind.START_COMBAT,
                RenderCommandKind.SET_WEAPON_TARGET,
                RenderCommandKind.SET_WEAPON_TARGET,
            ),
            commands.map { it.kind },
        )
        assertEquals(listOf(null, 2, 7), commands.map { it.slotIndex })
        assertEquals(listOf("pirate", "pirate", "pirate"), commands.map { it.targetId })
        assertEquals(listOf("cmd-1", "cmd-2", "cmd-3"), commands.map { it.commandId })
        assertTrue(controller.armedSlots.isEmpty())
    }

    @Test
    fun `assign in existing combat emits only independent target commands`() {
        var nextId = 0
        val controller = CombatInputController { "cmd-${++nextId}" }
        controller.armAll(snapshot(combat = combat()))

        val commands = controller.assign("pirate", snapshot(combat = combat()))

        assertEquals(3, commands.size)
        assertTrue(commands.all { it.kind == RenderCommandKind.SET_WEAPON_TARGET })
        assertEquals(listOf(2, 5, 8), commands.map { it.slotIndex })
        assertEquals(listOf("cmd-1", "cmd-2", "cmd-3"), commands.map { it.commandId })
    }

    @Test
    fun `clear targets clears visible assignments and local selection without touching shared target`() {
        var nextId = 0
        val controller = CombatInputController { "clear-${++nextId}" }
        controller.armAll(snapshot())
        val assignments = listOf(RenderWeaponTarget(8, "a"), RenderWeaponTarget(2, "b"))

        val commands = controller.clearTargets(
            snapshot(combat = combat(sharedTargetId = "shared", targets = assignments)),
        )

        assertEquals(listOf(2, 8), commands.map { it.slotIndex })
        assertTrue(commands.all { it.kind == RenderCommandKind.CLEAR_WEAPON_TARGET })
        assertTrue(commands.all { it.targetId == null })
        assertEquals(listOf("clear-1", "clear-2"), commands.map { it.commandId })
        assertTrue(controller.armedSlots.isEmpty())
    }

    @Test
    fun `clear targets without combat still clears local selection and emits nothing`() {
        val controller = CombatInputController { error("No command id should be requested") }
        controller.armAll(snapshot())

        val commands = controller.clearTargets(snapshot())

        assertTrue(commands.isEmpty())
        assertTrue(controller.armedSlots.isEmpty())
    }

    @Test
    fun `armed click in empty space emits no waypoint or combat command and stays armed`() {
        val controller = CombatInputController { error("No command id should be requested") }
        controller.toggleWeapon(2)

        val commands = controller.assign(null, snapshot())

        assertTrue(commands.isEmpty())
        assertEquals(setOf(2), controller.armedSlots)
    }

    @Test
    fun `assign without armed weapons emits nothing`() {
        val controller = CombatInputController { error("No command id should be requested") }

        assertTrue(controller.assign("pirate", snapshot()).isEmpty())
    }

    private fun snapshot(combat: RenderCombat? = null) = RenderSnapshot(
        sequence = 1,
        tick = 1,
        systemId = "sol",
        worldPhase = RenderWorldPhase.PLANNING,
        ships = listOf(
            ship("player", player = true, weapons = listOf(weapon(8), weapon(2), weapon(5))),
            ship("npc", weapons = listOf(weapon(1))),
        ),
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

    private fun ship(id: String, player: Boolean = false, weapons: List<RenderWeapon>) = RenderShip(
        id = id,
        player = player,
        position = RenderPoint(0f, 0f),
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
