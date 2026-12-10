package org.oncraft.render.lwjgl

import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderSnapshot

class CombatInputController(private val commandIds: () -> String) {
    private val selectedSlots = sortedSetOf<Int>()

    val armedSlots: Set<Int>
        get() = selectedSlots.toSet()

    fun toggleWeapon(slotIndex: Int) {
        if (!selectedSlots.add(slotIndex)) selectedSlots.remove(slotIndex)
    }

    fun armAll(snapshot: RenderSnapshot) {
        selectedSlots.clear()
        snapshot.ships.firstOrNull { it.player }
            ?.weapons
            .orEmpty()
            .forEach { selectedSlots.add(it.slotIndex) }
    }

    fun clearLocal() {
        selectedSlots.clear()
    }

    fun assign(targetId: String?, snapshot: RenderSnapshot): List<RenderCommand> {
        if (targetId.isNullOrBlank() || selectedSlots.isEmpty()) return emptyList()
        val commands = mutableListOf<RenderCommand>()
        if (snapshot.combat == null) {
            commands += RenderCommand(
                commandId = commandIds(),
                kind = RenderCommandKind.START_COMBAT,
                targetId = targetId,
            )
        }
        selectedSlots.forEach { slotIndex ->
            commands += RenderCommand(
                commandId = commandIds(),
                kind = RenderCommandKind.SET_WEAPON_TARGET,
                slotIndex = slotIndex,
                targetId = targetId,
            )
        }
        clearLocal()
        return commands
    }

    fun clearTargets(snapshot: RenderSnapshot): List<RenderCommand> {
        val commands = snapshot.combat?.weaponTargets.orEmpty()
            .sortedBy { it.slotIndex }
            .map { target ->
                RenderCommand(
                    commandId = commandIds(),
                    kind = RenderCommandKind.CLEAR_WEAPON_TARGET,
                    slotIndex = target.slotIndex,
                )
            }
        clearLocal()
        return commands
    }
}
